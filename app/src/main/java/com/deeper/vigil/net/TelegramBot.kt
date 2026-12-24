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
        val settings = VigilSettings(context)
        var offset = settings.telegramOffset

        while (running) {
            val updates = try {
                getUpdates(offset)
            } catch (error: Exception) {
                Thread.sleep(5_000)
                continue
            }
            process(updates, settings, contacts, log)
            offset = settings.telegramOffset
            if (updates.isEmpty()) Thread.sleep(2_000)
        }
    }

    /** One pass, used when the protection runs on periodic wake-ups instead of a live service. */
    fun pollOnce() {
        val settings = VigilSettings(context)
        val contacts = TrustedContacts(context)
        val log = EventLog(context)
        val updates = runCatching { getUpdates(settings.telegramOffset) }.getOrDefault(emptyList())
        process(updates, settings, contacts, log)
    }

    private fun process(
        updates: List<Update>,
        settings: VigilSettings,
        contacts: TrustedContacts,
        log: EventLog,
    ) {
        var offset = settings.telegramOffset
        run {
            for (update in updates) {
                offset = maxOf(offset, update.updateId + 1)
                // Persist the offset first: a restart must not replay /lock, /dead or /wipe.
                settings.telegramOffset = offset
                // The first private message is what tells the app who the owner is. This has to
                // happen before the command check, and it must not depend on the message being a
                // command: a plain "hi" or "/start" is enough, and the bot token itself is the
                // secret that keeps strangers out.
                if (update.isPrivateChat && update.senderId.isNotEmpty() && contacts.ownerTelegramId.isEmpty()) {
                    contacts.ownerTelegramId = update.senderId
                    settings.ownerChatId = update.chatId
                    log.add(
                        LogEntry(
                            System.currentTimeMillis(),
                            "اتعرف على صاحب التليفون",
                            "الشات الخاص ${update.senderId} بقى صاحب الأوامر والتنبيهات.",
                            update.senderId,
                        )
                    )
                }

                val text = update.text
                if (text.isNullOrBlank() || !text.startsWith("/")) continue

                if (!update.isPrivateChat) {
                    log.add(LogEntry(System.currentTimeMillis(), "أمر من شات مش خاص", text, update.chatId))
                    continue
                }
                if (!contacts.canCommand(update.senderId)) {
                    log.add(LogEntry(System.currentTimeMillis(), "أمر من رقم مش موثوق", text, update.senderId))
                    continue
                }
                if (update.senderId == contacts.ownerTelegramId) settings.ownerChatId = update.chatId
                else if (contacts.ownerTelegramId.isEmpty() && update.isPrivateChat) {
                    // The first private message to the bot from the owner becomes the alert target.
                    contacts.ownerTelegramId = update.senderId
                    settings.ownerChatId = update.chatId
                }

                val reply = runCatching { CommandHandler.handle(context, text, "تليجرام ${update.senderId}") }
                    .getOrElse { "حصل خطأ: ${it.message}" }
                val delivered = runCatching { sendMessage(update.chatId, reply) }.getOrDefault(false)
                if (!delivered) {
                    log.add(LogEntry(System.currentTimeMillis(), "الرد مابعتش", text, update.chatId))
                }
            }
        }
    }

    private data class Update(
        val updateId: Long,
        val senderId: String,
        val chatId: String,
        val text: String?,
        val isPrivateChat: Boolean,
    )

    private fun getUpdates(offset: Long): List<Update> {
        val body = get("https://api.telegram.org/bot$token/getUpdates?timeout=25&offset=$offset")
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
