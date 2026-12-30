package com.deeper.vigil.evidence

import android.content.Context
import com.deeper.vigil.data.EventLog
import com.deeper.vigil.data.LogEntry
import com.deeper.vigil.data.VigilSettings
import com.deeper.vigil.notify.EmailAttachment
import com.deeper.vigil.notify.EmailInlineImage
import com.deeper.vigil.notify.EmailSender
import com.deeper.vigil.notify.EmailPermanentFailureException
import com.deeper.vigil.notify.EmailTemplate
import com.deeper.vigil.notify.EvidenceEmailCard
import com.deeper.vigil.notify.EvidenceEmailItem
import com.deeper.vigil.notify.EvidencePreview
import com.deeper.vigil.notify.EvidencePreviewImage
import com.deeper.vigil.notify.EvidenceSequenceStep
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

/** Short hash identifying a credential in delivery metadata; never the secret itself. */
private fun secretFingerprint(secret: String): String =
    MessageDigest.getInstance("SHA-256")
        .digest(secret.toByteArray(Charsets.UTF_8))
        .take(8)
        .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }

object EvidenceDelivery {

    /** One pending record plus its decrypted delivery copy and outcome state. */
    private class PendingItem(val record: EvidenceRecord, val file: File) {
        var hadFailure = false
        var lastError = "Evidence delivery is incomplete"
    }

    /** A record prepared for the grouped email: preview built, name assigned. */
    private class EmailItem(
        val item: PendingItem,
        val fileName: String,
        var preview: EvidencePreviewImage?,
    ) {
        val record: EvidenceRecord get() = item.record
        val totalBytes: Long
            get() = item.file.length() + (preview?.bytes?.size?.toLong() ?: 0L)
    }

    /**
     * Delivers pending evidence to the configured owner destinations.
     *
     * With [telegramOnly] the email channel is skipped entirely: the capture
     * flow uses this right after the front photo is saved so the owner sees
     * it immediately on Telegram, while the grouped email still goes out
     * once at the end of the sequence. Per-target bookkeeping prevents
     * duplicates either way, and a telegram-only run never marks a record
     * DELIVERED while its email target is still unresolved.
     */
    @Synchronized
    fun deliverPending(context: Context, telegramOnly: Boolean = false): EvidenceDeliverySummary {
        val appContext = context.applicationContext
        val store = EvidenceStore(appContext)
        // This method is synchronized, so another in-process delivery cannot be using a copy.
        store.cleanupStaleDeliveryFiles()
        val settings = VigilSettings(appContext)
        val token = settings.telegramBotToken
        val chatId = settings.ownerChatId
        // Keep only a short hash in delivery metadata; never persist secrets themselves.
        val telegramTarget = if (token.isNotBlank() && chatId.isNotBlank()) {
            "telegram:$chatId:${secretFingerprint(token)}"
        } else {
            null
        }
        // Evidence email is owner-only: trusted contacts still receive plain
        // alerts via AlertDispatcher, but never evidence attachments. With
        // no owner alert email (or no SMTP credentials) there is no email
        // target at all and Telegram delivery is unaffected.
        val alertEmail = settings.alertEmail.trim()
        val smtpUser = settings.smtpUser.trim()
        val emailRecipients = if (
            alertEmail.isNotBlank() && smtpUser.isNotBlank() && settings.smtpPassword.isNotBlank()
        ) {
            listOf(alertEmail)
        } else {
            emptyList()
        }
        // The SMTP user and a password fingerprint are part of the target key
        // so a credential change produces a new key; stale permanent failures
        // against the old key are then cleared below instead of blocking
        // delivery forever.
        val emailTarget = emailRecipients.takeIf { it.isNotEmpty() }?.let {
            "email:${smtpUser.lowercase()}:${alertEmail.lowercase()}:" +
                secretFingerprint(settings.smtpPassword)
        }
        // Full configured set drives stale-failure clearing and final state;
        // a telegram-only run attempts only Telegram but must not treat the
        // skipped email target as stale or resolved.
        val targets = listOfNotNull(telegramTarget, emailTarget)
        if (targets.isEmpty()) {
            return EvidenceDeliverySummary(0, 0, "No owner Telegram chat or email destination is configured")
        }
        store.clearStalePermanentlyFailedTargets(targets.toSet())
        val attemptedTargets = if (telegramOnly) listOfNotNull(telegramTarget) else targets
        if (attemptedTargets.isEmpty()) {
            return EvidenceDeliverySummary(0, 0, "No owner Telegram chat is configured")
        }

        var delivered = 0
        var failed = 0
        var permanentlyFailed = 0
        // Decrypt every pending record up front: the grouped email needs all
        // files of an event together, and each copy is deleted in finally.
        val pending = mutableListOf<PendingItem>()
        try {
            store.pending(attemptedTargets.toSet()).forEach { record ->
                val file = try {
                    // A missing stored file will not reappear on retry.
                    store.fileFor(record)
                        ?: throw EvidenceCorruptException("Evidence file is missing or changed")
                } catch (error: EvidenceCorruptException) {
                    // H7 quarantine: damaged/altered bytes are never retried
                    // and never block the remaining records; the owner sees
                    // the count in the log screen / diagnostics and can delete.
                    val reason = error.message ?: "Evidence file is damaged or altered"
                    store.markQuarantined(record.id, reason)
                    EventLog(appContext).tryAdd(
                        LogEntry(
                            at = System.currentTimeMillis(),
                            title = "دليل تالف اتحط في الحجر",
                            detail = "الحدث ${record.eventId}: الملف المحفوظ فشل فك تشفيره " +
                                "($reason)، فمش هيتعاد إرساله ومش هيعطّل باقي الأدلة. " +
                                "تقدر تمسحه من شاشة السجل.",
                            actor = "تسليم الأدلة",
                        )
                    )
                    failed++
                    return@forEach
                } catch (error: Exception) {
                    store.markFailed(record.id, error.message ?: "Evidence file unavailable")
                    failed++
                    return@forEach
                }
                pending.add(PendingItem(record, file))
            }

            // Telegram stays per-file: it renders each photo/video natively.
            if (telegramTarget != null) {
                pending.forEach { item ->
                    val record = item.record
                    if (telegramTarget in record.deliveredTargets ||
                        telegramTarget in record.permanentlyFailedTargets
                    ) {
                        return@forEach
                    }
                    try {
                        sendMedia(token, chatId, item.file, record)
                        store.markTargetDelivered(record.id, telegramTarget)
                    } catch (error: TelegramPermanentFailureException) {
                        item.lastError = error.message ?: "Telegram permanently rejected this evidence"
                        store.markTargetPermanentlyFailed(record.id, telegramTarget, item.lastError)
                    } catch (error: Exception) {
                        item.lastError = error.message ?: "Telegram upload failed"
                        item.hadFailure = true
                    }
                }
            }

            // Email is grouped: one card per capture event with inline
            // previews, instead of one email per file. A telegram-only run
            // leaves every email target untouched for the grouped send.
            if (!telegramOnly && emailTarget != null) {
                deliverGroupedEmail(
                    store = store,
                    settings = settings,
                    recipients = emailRecipients,
                    emailTarget = emailTarget,
                    pending = pending.filter {
                        emailTarget !in it.record.deliveredTargets &&
                            emailTarget !in it.record.permanentlyFailedTargets
                    },
                )
            }

            pending.forEach { item ->
                val record = item.record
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
                } else if (item.hadFailure) {
                    store.markFailed(record.id, item.lastError)
                    failed++
                } else if (telegramOnly) {
                    // Telegram is resolved but the grouped email is still
                    // owed: leave the record pending (markTargetDelivered /
                    // markTargetPermanentlyFailed already set PENDING) so
                    // the sequence-end run sends the email exactly once.
                } else {
                    store.markFailed(record.id, "One or more destinations are not configured")
                    failed++
                }
            }
        } finally {
            pending.forEach { store.deleteDeliveryFile(it.file) }
        }
        return EvidenceDeliverySummary(
            delivered,
            failed,
            if (permanentlyFailed > 0) "$permanentlyFailed evidence item(s) have a permanent destination failure" else null,
        )
    }

    /**
     * Sends one grouped email per event (split into size chunks only when the
     * event exceeds the Gmail-safe ceiling). Bookkeeping stays per record:
     * a chunk's records are marked only after that chunk's email is accepted.
     */
    private fun deliverGroupedEmail(
        store: EvidenceStore,
        settings: VigilSettings,
        recipients: List<String>,
        emailTarget: String,
        pending: List<PendingItem>,
    ) {
        if (pending.isEmpty()) return
        val device = android.os.Build.MODEL ?: "جهازك"
        // Sequence strip reflects the whole event, including records already
        // delivered to email in an earlier run.
        val allRecords = runCatching { store.list() }.getOrDefault(emptyList())
        pending.groupBy { it.record.eventId }.values.forEach { eventItems ->
            val sorted = eventItems.sortedWith(
                compareBy({ evidenceOrderIndex(it.record.source) }, { it.record.createdAt })
            )
            val names = uniqueFileNames(sorted.map {
                evidenceFileName(it.record.source, it.record.mediaType, it.record.createdAt)
            })
            val prepared = sorted.mapIndexed { index, item ->
                EmailItem(
                    item = item,
                    fileName = names[index],
                    // Preview failure returns null and never blocks delivery.
                    // Oversized files skip preview work: they cannot be emailed.
                    preview = if (item.file.length() <= EmailSender.MAX_ATTACHMENT_BYTES) {
                        EvidencePreview.forMedia(item.file, item.record.mediaType)
                    } else {
                        null
                    },
                )
            }
            // A file that fits alone but not with its preview loses the
            // preview, not the delivery.
            prepared.forEach { emailItem ->
                if (emailItem.item.file.length() <= EmailSender.MAX_ATTACHMENT_BYTES &&
                    emailItem.totalBytes > EmailSender.MAX_ATTACHMENT_BYTES
                ) {
                    emailItem.preview = null
                }
            }
            val chunking = chunkBySize(prepared, EmailSender.MAX_ATTACHMENT_BYTES) { it.totalBytes }
            // A single file over the cap fails permanently for email only;
            // the rest of the event still goes out.
            chunking.oversized.forEach { emailItem ->
                val error = "Email attachments must be 17 MiB or smaller; use Telegram for larger evidence files"
                emailItem.item.lastError = error
                store.markTargetPermanentlyFailed(emailItem.record.id, emailTarget, error)
            }

            val eventSources = allRecords
                .filter { it.eventId == sorted.first().record.eventId }
                .map { it.source }
                .ifEmpty { sorted.map { it.record.source } }
            val intruder = isIntruderEvent(eventSources)
            val title = if (intruder) "أدلة محاولة فتح" else "ملفات أدلة"
            val sequence = if (intruder) {
                CAPTURE_SOURCES.map { source ->
                    EvidenceSequenceStep(
                        label = evidenceShortLabel(source),
                        present = eventSources.any {
                            evidenceOrderIndex(it) == evidenceOrderIndex(source) &&
                                isCaptureSource(it)
                        },
                    )
                }
            } else {
                emptyList()
            }
            val mapsUrl = sorted.firstNotNullOfOrNull { mapsUrlFrom(it.record.location) }
            val atMillis = sorted.minOf { it.record.createdAt }

            chunking.chunks.forEachIndexed { chunkIndex, chunk ->
                val inlineImages = mutableListOf<EmailInlineImage>()
                val cardItems = chunk.mapIndexed { index, emailItem ->
                    val record = emailItem.record
                    val preview = emailItem.preview
                    val cid = preview?.let { "vigil-preview-${chunkIndex + 1}-${index + 1}" }
                    if (preview != null && cid != null) {
                        inlineImages.add(
                            EmailInlineImage(
                                cid = cid,
                                mimeType = preview.mimeType,
                                bytes = preview.bytes,
                                fileName = "preview-${index + 1}.${preview.extension}",
                            )
                        )
                    }
                    val isAudio = record.mediaType == EvidenceMediaType.AUDIO_MP4 ||
                        record.mediaType == EvidenceMediaType.AUDIO_3GPP
                    EvidenceEmailItem(
                        label = evidenceLabel(record.source, record.mediaType),
                        fileName = emailItem.fileName,
                        sizeLabel = humanSize(emailItem.item.file.length()),
                        previewCid = cid,
                        previewAnimated = preview?.animated == true,
                        isAudio = isAudio,
                        note = if (isAudio) {
                            EvidencePreview.durationSeconds(emailItem.item.file)
                                ?.let { "تسجيل صوتي — $it ثواني، الملف في المرفق تحت" }
                        } else {
                            null
                        },
                    )
                }
                val card = EvidenceEmailCard(
                    badge = if (intruder) "محاولتين فتح غلط" else "تنبيه أمني",
                    intruder = intruder,
                    title = title,
                    items = cardItems,
                    sequence = sequence,
                    atMillis = atMillis,
                    device = device,
                    mapsUrl = mapsUrl,
                )
                try {
                    EmailSender.sendEvidence(
                        from = settings.smtpUser,
                        appPassword = settings.smtpPassword,
                        recipients = recipients,
                        subject = EmailTemplate.evidenceSubject(
                            title = title,
                            fileCount = prepared.size - chunking.oversized.size,
                            part = chunkIndex + 1,
                            parts = chunking.chunks.size,
                        ),
                        plainText = EmailTemplate.evidencePlainText(card),
                        html = EmailTemplate.evidenceHtml(card),
                        inlineImages = inlineImages,
                        attachments = chunk.map { emailItem ->
                            EmailAttachment(
                                file = emailItem.item.file,
                                mimeType = emailItem.record.mediaType.mimeType,
                                fileName = emailItem.fileName,
                            )
                        },
                    )
                    chunk.forEach { store.markTargetDelivered(it.record.id, emailTarget) }
                } catch (error: EmailPermanentFailureException) {
                    chunk.forEach { emailItem ->
                        emailItem.item.lastError =
                            error.message ?: "Email destination permanently rejected this evidence"
                        store.markTargetPermanentlyFailed(
                            emailItem.record.id, emailTarget, emailItem.item.lastError,
                        )
                    }
                } catch (error: IllegalArgumentException) {
                    chunk.forEach { emailItem ->
                        emailItem.item.lastError = error.message ?: "Email configuration is invalid"
                        store.markTargetPermanentlyFailed(
                            emailItem.record.id, emailTarget, emailItem.item.lastError,
                        )
                    }
                } catch (error: Exception) {
                    // Transient: leave the chunk pending for the retry queue.
                    chunk.forEach { emailItem ->
                        emailItem.item.lastError = error.message ?: "Email upload failed"
                        emailItem.item.hadFailure = true
                    }
                }
            }
        }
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
                field("caption", telegramCaption(record))
                output.write("--$boundary\r\n".toByteArray())
                val uploadFileName = evidenceFileName(record.source, record.mediaType, record.createdAt)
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

/** Owner-readable Telegram caption: Arabic label + formatted time only. */
internal fun telegramCaption(record: EvidenceRecord): String = buildString {
    append("تنبيه Vigil — ").append(evidenceLabel(record.source, record.mediaType)).append("\n")
    append("الوقت: ").append(EmailTemplate.formatTime(record.createdAt)).append("\n")
    append("الجهاز: ").append(android.os.Build.MODEL ?: "جهازك")
    mapsUrlFrom(record.location)?.let { append("\nالموقع: ").append(it) }
}

data class EvidenceDeliverySummary(
    val delivered: Int,
    val failed: Int,
    val message: String?,
)
