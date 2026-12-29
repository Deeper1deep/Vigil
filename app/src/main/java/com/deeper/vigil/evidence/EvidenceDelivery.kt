package com.deeper.vigil.evidence

import android.content.Context
import com.deeper.vigil.data.EventLog
import com.deeper.vigil.data.LogEntry
import com.deeper.vigil.data.TrustedContacts
import com.deeper.vigil.data.VigilSettings
import com.deeper.vigil.notify.EmailAttachment
import com.deeper.vigil.notify.EmailSender
import com.deeper.vigil.notify.EmailPermanentFailureException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.UUID

/**
 * Uploads owner-selected evidence files to configured owner destinations.
 * Call from a worker/background thread. No media is captured by this class.
 */
internal class TelegramPermanentFailureException(message: String) : IOException(message)

internal fun isPermanentTelegramResponse(code: Int): Boolean =
    code in 400..499 && code !in setOf(408, 409, 425, 429)

internal data class TelegramUploadRoute(val method: String, val fieldName: String)

private const val MAX_TELEGRAM_PHOTO_BYTES = 10L * 1024L * 1024L
private const val MAX_TELEGRAM_VIDEO_BYTES = 50L * 1024L * 1024L

internal fun telegramUploadRoute(
    mediaType: EvidenceMediaType,
    sizeBytes: Long,
): TelegramUploadRoute {
    require(sizeBytes >= 0L) { "Evidence size cannot be negative" }
    return when (mediaType) {
        EvidenceMediaType.IMAGE_JPEG, EvidenceMediaType.IMAGE_PNG, EvidenceMediaType.IMAGE_WEBP ->
            if (sizeBytes <= MAX_TELEGRAM_PHOTO_BYTES) TelegramUploadRoute("sendPhoto", "photo")
            else TelegramUploadRoute("sendDocument", "document")
        EvidenceMediaType.VIDEO_MP4 -> {
            if (sizeBytes > MAX_TELEGRAM_VIDEO_BYTES) {
                throw TelegramPermanentFailureException("Telegram video exceeds the 50 MiB upload limit")
            }
            TelegramUploadRoute("sendVideo", "video")
        }
        else -> TelegramUploadRoute("sendDocument", "document")
    }
}

object EvidenceDelivery {

    @Synchronized
    fun deliverPending(context: Context): EvidenceDeliverySummary {
        val appContext = context.applicationContext
        val store = EvidenceStore(appContext)
        // This method is synchronized, so another in-process delivery cannot be using a copy.
        store.cleanupStaleDeliveryFiles()
        val settings = VigilSettings(appContext)
        val contacts = TrustedContacts(appContext)
        val token = settings.telegramBotToken
        val chatId = settings.ownerChatId
        val tokenFingerprint = if (token.isNotBlank()) {
            MessageDigest.getInstance("SHA-256")
                .digest(token.toByteArray(Charsets.UTF_8))
                .take(8)
                .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
        } else {
            ""
        }
        // Keep only a short hash in delivery metadata; never persist the bot token itself.
        val telegramTarget = if (token.isNotBlank() && chatId.isNotBlank()) {
            "telegram:$chatId:$tokenFingerprint"
        } else {
            null
        }
        val emailRecipients = if (settings.emailConfigured) {
            buildList {
                if (settings.alertEmail.isNotBlank()) add(settings.alertEmail)
                addAll(contacts.emails())
            }.distinct()
        } else {
            emptyList()
        }
        val emailTarget = emailRecipients.takeIf { it.isNotEmpty() }
            ?.let { "email:${it.sorted().joinToString(",")}" }
        val targets = listOfNotNull(telegramTarget, emailTarget)
        if (targets.isEmpty()) {
            return EvidenceDeliverySummary(0, 0, "No owner Telegram chat or email destination is configured")
        }

        var delivered = 0
        var failed = 0
        var permanentlyFailed = 0
        store.pending(targets.toSet()).forEach { record ->
            var hadFailure = false
            var lastError = "Evidence delivery is incomplete"
            val file = try {
                store.fileFor(record) ?: throw IOException("Evidence file is missing or changed")
            } catch (error: Exception) {
                store.markFailed(record.id, error.message ?: "Evidence file unavailable")
                failed++
                return@forEach
            }

            try {
                if (telegramTarget != null && telegramTarget !in record.deliveredTargets && telegramTarget !in record.permanentlyFailedTargets) {
                    try {
                        sendMedia(token, chatId, file, record)
                        store.markTargetDelivered(record.id, telegramTarget)
                    } catch (error: TelegramPermanentFailureException) {
                        lastError = error.message ?: "Telegram permanently rejected this evidence"
                        store.markTargetPermanentlyFailed(record.id, telegramTarget, lastError)
                    } catch (error: Exception) {
                        lastError = error.message ?: "Telegram upload failed"
                        hadFailure = true
                    }
                }

                if (emailTarget != null && emailTarget !in record.deliveredTargets && emailTarget !in record.permanentlyFailedTargets) {
                    try {
                        EmailSender.sendWithAttachment(
                            from = settings.smtpUser,
                            appPassword = settings.smtpPassword,
                            recipients = emailRecipients,
                            title = "VIGIL - SECURITY EVIDENCE ALERT",
                            detail = "Security evidence event: ${record.eventId}\nCaptured: ${record.createdAt}\nCamera/media source: ${record.source}\nMedia type: ${record.mediaType.mimeType}\nDevice: ${android.os.Build.MODEL ?: "Unknown"}\nAvailable location: ${record.location.ifBlank { "Unavailable" }}",
                            attachment = EmailAttachment(
                                file = file,
                                mimeType = record.mediaType.mimeType,
                                fileName = "${record.id}.${record.mediaType.extension}",
                            ),
                            atMillis = record.createdAt,
                        )
                        store.markTargetDelivered(record.id, emailTarget)
                    } catch (error: EmailPermanentFailureException) {
                        lastError = error.message ?: "Email destination permanently rejected this evidence"
                        store.markTargetPermanentlyFailed(record.id, emailTarget, lastError)
                    } catch (error: IllegalArgumentException) {
                        lastError = error.message ?: "Email configuration is invalid"
                        store.markTargetPermanentlyFailed(record.id, emailTarget, lastError)
                    } catch (error: Exception) {
                        lastError = error.message ?: "Email upload failed"
                        hadFailure = true
                    }
                }

                val updated = store.list().firstOrNull { it.id == record.id }
                val allTargetsResolved = updated != null && targets.all {
                    it in updated.deliveredTargets || it in updated.permanentlyFailedTargets
                }
                if (allTargetsResolved) {
                    if (targets.any { it in updated.permanentlyFailedTargets }) {
                        val permanentError = updated.lastError.ifBlank {
                            "One or more destinations permanently rejected this evidence file"
                        }
                        store.markPermanentlyFailed(record.id, permanentError)
                        EventLog(appContext).tryAdd(
                            LogEntry(
                                at = System.currentTimeMillis(),
                                title = "تعذر تسليم دليل بشكل نهائي",
                                detail = "الحدث ${record.eventId}: $permanentError. الملف محفوظ داخل التطبيق ويمكن إرساله عبر وجهة أخرى.",
                                actor = "تسليم الأدلة",
                            )
                        )
                        permanentlyFailed++
                    } else {
                        store.markDelivered(record.id)
                        delivered++
                    }
                } else if (hadFailure) {
                    store.markFailed(record.id, lastError)
                    failed++
                } else {
                    store.markFailed(record.id, "One or more destinations are not configured")
                    failed++
                }
            } finally {
                store.deleteDeliveryFile(file)
            }
        }
        return EvidenceDeliverySummary(
            delivered,
            failed,
            if (permanentlyFailed > 0) "$permanentlyFailed evidence item(s) have a permanent destination failure" else null,
        )
    }

    private fun sendMedia(token: String, chatId: String, file: File, record: EvidenceRecord) {
        // Telegram uses dedicated photo/video methods. Large photos fall back to documents.
        val route = telegramUploadRoute(record.mediaType, file.length())
        val method = route.method
        val fieldName = route.fieldName
        val boundary = "Vigil-${UUID.randomUUID()}"
        val connection = (URL("https://api.telegram.org/bot$token/$method")
            .openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 20_000
            readTimeout = 90_000
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        }
        try {
            connection.outputStream.buffered().use { output ->
                fun field(name: String, value: String) {
                    output.write("--$boundary\r\n".toByteArray())
                    output.write("Content-Disposition: form-data; name=\"$name\"\r\n\r\n".toByteArray())
                    output.write(value.toByteArray(Charsets.UTF_8))
                    output.write("\r\n".toByteArray())
                }
                field("chat_id", chatId)
                field("caption", "VIGIL SECURITY ALERT\nEvent: ${record.eventId}\nCaptured: ${record.createdAt}\nSource: ${record.source}\nMedia: ${record.mediaType.mimeType}\nDevice: ${android.os.Build.MODEL ?: "Unknown"}\nLocation: ${record.location.ifBlank { "Unavailable" }}")
                output.write("--$boundary\r\n".toByteArray())
                val uploadFileName = "${record.id}.${record.mediaType.extension}"
                output.write("Content-Disposition: form-data; name=\"$fieldName\"; filename=\"$uploadFileName\"\r\n".toByteArray())
                output.write("Content-Type: ${record.mediaType.mimeType}\r\n\r\n".toByteArray())
                file.inputStream().buffered().use { input -> input.copyTo(output) }
                output.write("\r\n--$boundary--\r\n".toByteArray())
                output.flush()
            }
            val code = connection.responseCode
            val response = (if (code in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            val payload = runCatching { JSONObject(response) }.getOrNull()
            val ok = payload?.optBoolean("ok", false) == true
            val apiCode = payload?.optInt("error_code", code) ?: code
            if (code !in 200..299 || !ok) {
                if (isPermanentTelegramResponse(apiCode)) {
                    throw TelegramPermanentFailureException("Telegram permanently rejected the upload (HTTP/API $apiCode)")
                }
                throw IOException("Telegram upload failed temporarily (HTTP/API $apiCode)")
            }
        } finally {
            connection.disconnect()
        }
    }

}

data class EvidenceDeliverySummary(
    val delivered: Int,
    val failed: Int,
    val message: String?,
)
