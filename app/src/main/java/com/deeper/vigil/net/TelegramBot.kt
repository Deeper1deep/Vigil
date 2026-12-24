package com.deeper.vigil.net

import android.content.Context
import com.deeper.vigil.data.EventLog
import com.deeper.vigil.data.LogEntry
import com.deeper.vigil.data.TrustedContacts
import com.deeper.vigil.security.CommandHandler
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Long polling against the Telegram Bot API.
 * Only the owner and the trusted Telegram contacts get a reply; anyone else is ignored.
 */
class TelegramBot(private val context: Context, private val token: String) {

    @Volatile
    private var running = true

    private var worker: Thread? = null

    fun start() {
        if (worker != null) return
        worker = Thread({ poll() }, "vigil-telegram").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        running = false
        worker = null
    }

    private fun poll() {
        val contacts = TrustedContacts(context)
        val log = EventLog(context)
        var offset = 0L

        while (running) {
            val updates = try {
                getUpdates(offset)
            } catch (error: Exception) {
                Thread.sleep(5_000)
                continue
            }
            for (update in updates) {
                offset = maxOf(offset, update.updateId + 1)
                val text = update.text
                if (text.isNullOrBlank() || !text.startsWith("/")) continue

                if (!contacts.canCommand(update.senderId)) {
                    log.add(LogEntry(System.currentTimeMillis(), "أمر من رقم مش موثوق", text, update.senderId))
                    continue
                }

                val reply = runCatching { CommandHandler.handle(context, text, "تليجرام ${update.senderId}") }
                    .getOrElse { "حصل خطأ: ${it.message}" }
                runCatching { sendMessage(update.chatId, reply) }
            }
            if (updates.isEmpty()) Thread.sleep(2_000)
        }
    }

    private data class Update(
        val updateId: Long,
        val senderId: String,
        val chatId: String,
        val text: String?,
    )

    private fun getUpdates(offset: Long): List<Update> {
        val body = get("https://api.telegram.org/bot$token/getUpdates?timeout=25&offset=$offset")
        val root = JSONObject(body)
        if (!root.optBoolean("ok")) error("telegram not ok")
        val result = root.optJSONArray("result") ?: return emptyList()
        val out = mutableListOf<Update>()
        for (i in 0 until result.length()) {
            val item = result.getJSONObject(i)
            val message = item.optJSONObject("message") ?: continue
            val from = message.optJSONObject("from") ?: continue
            val chat = message.optJSONObject("chat") ?: continue
            out += Update(
                updateId = item.optLong("update_id"),
                senderId = from.optString("id"),
                chatId = chat.optString("id"),
                text = message.optString("text").takeIf { it.isNotEmpty() },
            )
        }
        return out
    }

    private fun sendMessage(chatId: String, text: String) {
        val payload = JSONObject().put("chat_id", chatId).put("text", text).toString().toByteArray()
        val connection = (URL("https://api.telegram.org/bot$token/sendMessage").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 20_000
            readTimeout = 20_000
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }
        connection.outputStream.use { it.write(payload) }
        connection.responseCode
        connection.disconnect()
    }

    private fun get(url: String): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 30_000
            readTimeout = 35_000
        }
        return try {
            connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }
}
