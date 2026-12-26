package com.deeper.vigil.net

import android.content.Context
import com.deeper.vigil.data.EventLog
import com.deeper.vigil.data.LogEntry
import com.deeper.vigil.data.TrustedContacts
import com.deeper.vigil.data.VigilSettings
import com.deeper.vigil.security.CommandHandler
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Long polling against the Telegram Bot API.
 *
 * Commands are accepted only from the owner, and only in a private one-to-one chat. A group or a
 * channel is refused outright, because a reply there would show the phone's location and status
 * to everyone in it. Anyone else is logged and ignored.
 */
class TelegramBot(private val context: Context, private val token: String) {

    @Volatile
    private var running = true

    private var worker: Thread? = null

    @Synchronized
    fun start() {
        if (worker?.isAlive == true) return
        running = true
        worker = Thread({ poll() }, "vigil-telegram").apply {
            isDaemon = true
            start()
        }
    }

    @Synchronized
    fun stop() {
        running = false
        worker?.interrupt()
        worker = null
    }

    private fun poll() {
        val contacts = TrustedContacts(context)
        val log = EventLog(context)
        val settings = VigilSettings(context)
        var offset = settings.telegramOffset

        while (running) {
            val updates = try {
                getUpdates(offset)
            } catch (error: Exception) {
                if (!running || Thread.currentThread().isInterrupted) break
                runCatching { Thread.sleep(5_000) }
                continue
            }
            runCatching { process(updates, settings, contacts, log) }
                .onFailure {
                    log.add(
                        LogEntry(
                            System.currentTimeMillis(),
                            "تعذر معالجة تحديث من تليجرام",
                            "حصل خطأ داخلي أثناء معالجة تحديث؛ لم يتم تسجيل محتوى الرسالة.",
                            "تليجرام",
                        )
                    )
                }
            offset = settings.telegramOffset
            if (updates.isEmpty()) runCatching { Thread.sleep(2_000) }
        }
    }

    /** One pass, used when the protection runs on periodic wake-ups instead of a live service. */
    fun pollOnce() {
        val settings = VigilSettings(context)
        val contacts = TrustedContacts(context)
        val log = EventLog(context)
        // A broadcast receiver must not hold the main thread in a 25-second long poll.
        val updates = runCatching { getUpdates(settings.telegramOffset, timeoutSeconds = 0) }.getOrDefault(emptyList())
        process(updates, settings, contacts, log)
    }

    private fun process(
        updates: List<Update>,
        settings: VigilSettings,
        contacts: TrustedContacts,
        log: EventLog,
    ) {
        var offset = settings.telegramOffset
        for (update in updates) {
            // Handle the update before acknowledging it. If handling fails or the process dies,
            // Telegram will return it again instead of silently losing a security command.
            processUpdate(update, settings, contacts, log)
            offset = maxOf(offset, update.updateId + 1)
            check(settings.commitTelegramOffset(offset)) {
                "Could not persist Telegram update offset"
            }
        }
    }

    private fun processUpdate(
        update: Update,
        settings: VigilSettings,
        contacts: TrustedContacts,
        log: EventLog,
    ) {
        // The owner identity must be configured locally before the bot accepts commands.
        // Never let the first person who discovers the bot claim ownership.
        if (contacts.ownerTelegramId.isNotBlank() &&
            update.isPrivateChat &&
            update.senderId == contacts.ownerTelegramId
        ) {
            settings.ownerChatId = update.chatId
        }

        val text = update.text
        if (text.isNullOrBlank() || !text.startsWith("/")) return
        val commandName = text.trim().substringBefore(" ").take(32)

        if (!update.isPrivateChat) {
            log.add(LogEntry(System.currentTimeMillis(), "أمر من شات مش خاص", "تم رفض الأمر /$commandName من شات غير خاص.", update.chatId))
            return
        }
        if (contacts.ownerTelegramId.isBlank()) {
            log.add(LogEntry(System.currentTimeMillis(), "البوت مستني ربط المالك", "لازم تدخل Telegram ID من إعدادات Vigil قبل استقبال الأوامر.", update.senderId))
            return
        }
        if (!contacts.canCommand(update.senderId)) {
            log.add(LogEntry(System.currentTimeMillis(), "أمر من رقم مش موثوق", "تم رفض الأمر /$commandName من حساب غير موثوق.", update.senderId))
            return
        }
        val reply = runCatching { CommandHandler.handle(context, text, "تليجرام ${update.senderId}") }
            .getOrElse { "حصل خطأ: ${it.message}" }
        val delivered = runCatching { sendMessage(update.chatId, reply) }.getOrDefault(false)
        if (!delivered) {
            log.add(LogEntry(System.currentTimeMillis(), "الرد مابعتش", "فشل إرسال رد الأمر /$commandName؛ تم حذف الوسائط السرية من السجل.", update.chatId))
        }
    }

    private data class Update(
        val updateId: Long,
        val senderId: String,
        val chatId: String,
        val text: String?,
        val isPrivateChat: Boolean,
    )

    private fun getUpdates(offset: Long, timeoutSeconds: Int = 25): List<Update> {
        val body = get(
            "https://api.telegram.org/bot$token/getUpdates?timeout=$timeoutSeconds&offset=$offset",
            connectTimeoutMs = if (timeoutSeconds == 0) 5_000 else 10_000,
            readTimeoutMs = if (timeoutSeconds == 0) 5_000 else 35_000,
        )
        val root = JSONObject(body)
        if (!root.optBoolean("ok")) error("telegram not ok")
        val result = root.optJSONArray("result") ?: return emptyList()
        val out = mutableListOf<Update>()
        for (i in 0 until result.length()) {
            val item = result.getJSONObject(i)
            // An update with no message (a channel post, an edit) still has an id, and the offset
            // has to move past it or it would pin the offset and block every later command.
            val message = item.optJSONObject("message")
            val from = message?.optJSONObject("from")
            val chat = message?.optJSONObject("chat")
            if (message == null || from == null || chat == null) {
                out += Update(item.optLong("update_id"), "", "", null, false)
                continue
            }
            out += Update(
                updateId = item.optLong("update_id"),
                senderId = from.optString("id"),
                chatId = chat.optString("id"),
                text = message.optString("text").takeIf { it.isNotEmpty() },
                isPrivateChat = chat.optString("type") == "private",
            )
        }
        return out
    }

    private fun sendMessage(chatId: String, text: String): Boolean {
        val payload = JSONObject().put("chat_id", chatId).put("text", text).toString().toByteArray()
        val connection = (URL("https://api.telegram.org/bot$token/sendMessage").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 20_000
            readTimeout = 20_000
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }
        return try {
            connection.outputStream.use { it.write(payload) }
            val body = if (connection.responseCode == 200) {
                connection.inputStream.bufferedReader().use { it.readText() }
            } else {
                ""
            }
            JSONObject(body.ifEmpty { "{}" }).optBoolean("ok", false)
        } catch (error: Exception) {
            false
        } finally {
            connection.disconnect()
        }
    }

    private fun get(
        url: String,
        connectTimeoutMs: Int = 10_000,
        readTimeoutMs: Int = 35_000,
    ): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
        }
        return try {
            connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }
}
