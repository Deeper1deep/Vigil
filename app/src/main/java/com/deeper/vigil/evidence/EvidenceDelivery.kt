package com.deeper.vigil.evidence

import android.content.Context
import com.deeper.vigil.data.VigilSettings
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/**
 * Uploads owner-selected evidence files to the owner's private Telegram chat.
 * Call from a worker/background thread. No media is captured by this class.
 */
object EvidenceDelivery {

    fun deliverPending(context: Context): EvidenceDeliverySummary {
        val appContext = context.applicationContext
        val settings = VigilSettings(appContext)
        val token = settings.telegramBotToken
        val chatId = settings.ownerChatId.ifEmpty { return EvidenceDeliverySummary(0, 0, "Owner Telegram chat is not paired") }
        if (token.isBlank()) return EvidenceDeliverySummary(0, 0, "Telegram bot token is missing")

        val store = EvidenceStore(appContext)
        var delivered = 0
        var failed = 0
        store.pending().forEach { record ->
            try {
                val file = store.fileFor(record) ?: throw IOException("Evidence file is missing or changed")
                sendDocument(token, chatId, file, record)
                if (store.markDelivered(record.id)) delivered++
            } catch (error: Exception) {
                store.markFailed(record.id, error.message ?: "Upload failed")
                failed++
            }
        }
        return EvidenceDeliverySummary(delivered, failed, null)
    }

    private fun sendDocument(token: String, chatId: String, file: File, record: EvidenceRecord) {
        val boundary = "Vigil-${UUID.randomUUID()}"
        val connection = (URL("https://api.telegram.org/bot$token/sendDocument")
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
                field(
                    "caption",
                    "Vigil evidence\nEvent: ${record.eventId}\nType: ${record.mediaType.mimeType}\nCaptured/imported: ${record.createdAt}",
                )
                output.write("--$boundary\r\n".toByteArray())
                output.write(
                    "Content-Disposition: form-data; name=\"document\"; filename=\"${record.fileName}\"\r\n".toByteArray()
                )
                output.write("Content-Type: ${record.mediaType.mimeType}\r\n\r\n".toByteArray())
                file.inputStream().buffered().use { input -> input.copyTo(output) }
                output.write("\r\n--$boundary--\r\n".toByteArray())
                output.flush()
            }

            val code = connection.responseCode
            val response = (if (code in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader()
                ?.use { it.readText() }
                .orEmpty()
            val ok = runCatching { JSONObject(response).optBoolean("ok", false) }.getOrDefault(false)
            if (code !in 200..299 || !ok) {
                throw IOException("Telegram upload failed (HTTP $code)")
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
