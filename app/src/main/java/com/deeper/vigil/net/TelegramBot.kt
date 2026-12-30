package com.deeper.vigil.net

import android.content.Context
import com.deeper.vigil.data.EventLog
import com.deeper.vigil.data.LogEntry
import com.deeper.vigil.data.TrustedContacts
import com.deeper.vigil.data.VigilSettings
import com.deeper.vigil.security.CommandHandler
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Long polling against the Telegram Bot API.
 *
 * Commands are accepted from the owner and from controllers he added with the hidden
 * /add command, in a private chat — or inside a group he added, where the sender is
 * still checked the same way (group membership alone grants nothing). Anyone else is
 * logged and ignored. The one exception is /id, which anyone may send anywhere: it
 * only echoes back the chat id and the sender's own id, which is how the owner finds
 * a group's id to add it.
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
        runCatching { publishCommands() }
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

        // Inline-button taps arrive as callback queries; they run the same owner
        // commands, through the same private-chat + owner checks below.
        val text = update.text ?: update.callbackData?.let { "/$it" }
        if (text.isNullOrBlank() || !text.startsWith("/")) return
        val commandName = text.trim().substringBefore(" ").take(32)

        // /id is a utility, hidden from menu/help like /add and wipe: anyone, any chat.
        if (commandName.removePrefix("/").substringBefore("@").lowercase() == "id" &&
            update.callbackData == null
        ) {
            val reply = "🆔 المعرفات:\n" +
                "ID الشات: ${update.chatId}\n" +
                "ID حسابك: ${update.senderId}"
            runCatching { sendMessage(update.chatId, reply) }
            return
        }

        when (com.deeper.vigil.security.TelegramAuthPolicy.decide(
            contacts.ownerTelegramId, update.senderId, update.isPrivateChat,
            controllerIds = contacts.controllerTelegramIds(),
            chatId = update.chatId,
            trustedGroupIds = contacts.trustedGroupIds(),
        )) {
            com.deeper.vigil.security.TelegramAuthPolicy.Decision.REJECT_GROUP_CHAT -> {
                log.add(LogEntry(System.currentTimeMillis(), "أمر من شات مش خاص", "تم رفض الأمر /$commandName من شات غير خاص.", update.chatId))
                return
            }
            com.deeper.vigil.security.TelegramAuthPolicy.Decision.REJECT_NO_OWNER -> {
                log.add(LogEntry(System.currentTimeMillis(), "البوت مستني ربط المالك", "لازم تدخل Telegram ID من إعدادات Vigil قبل استقبال الأوامر.", update.senderId))
                return
            }
            com.deeper.vigil.security.TelegramAuthPolicy.Decision.REJECT_NON_OWNER -> {
                log.add(LogEntry(System.currentTimeMillis(), "أمر من رقم مش موثوق", "تم رفض الأمر /$commandName من حساب غير موثوق.", update.senderId))
                return
            }
            com.deeper.vigil.security.TelegramAuthPolicy.Decision.ALLOW -> Unit
        }
        val reply = runCatching {
            CommandHandler.handle(
                context, text, "تليجرام ${update.senderId}",
                isOwner = contacts.isOwner(update.senderId),
                isPrivateChat = update.isPrivateChat,
            )
        }
            .getOrElse { "حصل خطأ: ${it.message}" }
        update.callbackId?.let { runCatching { answerCallback(it) } }
        val showButtons = commandName.removePrefix("/") in setOf("help", "start", "commands", "اوامر", "أوامر")
        // Every reply wears the same style; the command list already has its own layout.
        val styled = if (showButtons) reply else {
            val (emoji, title) = BotStyle.forCommand(commandName)
            BotStyle.wrap(emoji, title, reply)
        }
        val delivered = runCatching { sendMessage(update.chatId, styled, buttons = showButtons) }.getOrDefault(false)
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
        val callbackId: String? = null,
        val callbackData: String? = null,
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
            val callback = item.optJSONObject("callback_query")
            if (callback != null) {
                val cbFrom = callback.optJSONObject("from")
                val cbChat = callback.optJSONObject("message")?.optJSONObject("chat")
                out += Update(
                    updateId = item.optLong("update_id"),
                    senderId = cbFrom?.optString("id") ?: "",
                    chatId = cbChat?.optString("id") ?: "",
                    text = null,
                    isPrivateChat = cbChat?.optString("type") == "private",
                    callbackId = callback.optString("id").takeIf { it.isNotEmpty() },
                    callbackData = callback.optString("data").takeIf { it.isNotEmpty() },
                )
                continue
            }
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

    private fun sendMessage(chatId: String, text: String, buttons: Boolean = false): Boolean {
        val body = JSONObject().put("chat_id", chatId).put("text", text)
        if (buttons) body.put("reply_markup", mainKeyboard())
        val payload = body.toString().toByteArray()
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

    /** Quick-action buttons under the command list. Wipe, /add and /id are never buttons. */
    private fun mainKeyboard(): JSONObject {
        fun button(label: String, command: String) =
            JSONObject().put("text", label).put("callback_data", command)
        val rows = JSONArray()
            .put(JSONArray().put(button("📊 الحالة", "status")).put(button("📍 الموقع", "loc")))
            .put(JSONArray().put(button("📸 صورة", "photo")).put(button("🎥 فيديو", "video")).put(button("🎙️ صوت", "audio")))
            .put(JSONArray().put(button("🔔 رنة", "ring")).put(button("🔒 قفل", "lock")))
            .put(JSONArray().put(button("🚨 وضع الضياع", "lost")).put(button("🗺️ سجل الموقع", "history")))
        return JSONObject().put("inline_keyboard", rows)
    }

    private fun answerCallback(callbackId: String) {
        val payload = JSONObject().put("callback_query_id", callbackId).toString().toByteArray()
        val connection = (URL("https://api.telegram.org/bot$token/answerCallbackQuery").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 10_000
            readTimeout = 10_000
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }
        try {
            connection.outputStream.use { it.write(payload) }
            connection.responseCode
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Publishes the bot command menu shown in Telegram. Wipe, /add and /id are
     * deliberately NOT listed: the menu is visible to anyone who opens the bot, and
     * they stay hidden (typed manually only; wipe/add owner-only, /id for anyone).
     */
    private fun publishCommands() {
        val commands = JSONArray()
        for ((command, description) in MENU_COMMANDS) {
            commands.put(JSONObject().put("command", command).put("description", description))
        }
        val payload = JSONObject().put("commands", commands).toString().toByteArray()
        val connection = (URL("https://api.telegram.org/bot$token/setMyCommands").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 10_000
            readTimeout = 10_000
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }
        try {
            connection.outputStream.use { it.write(payload) }
            connection.responseCode
        } finally {
            connection.disconnect()
        }
        // Menu button next to the message box opens the command list.
        val menuPayload = JSONObject()
            .put("menu_button", JSONObject().put("type", "commands"))
            .toString().toByteArray()
        val menu = (URL("https://api.telegram.org/bot$token/setChatMenuButton").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 10_000
            readTimeout = 10_000
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }
        try {
            menu.outputStream.use { it.write(menuPayload) }
            menu.responseCode
        } finally {
            menu.disconnect()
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

    companion object {
        // Telegram menu commands (Latin names only). Wipe, /add and /id are absent.
        // Typing /اوامر in chat shows the same list in Arabic.
        val MENU_COMMANDS: List<Pair<String, String>> = listOf(
            "commands" to "قائمة الأوامر",
            "status" to "حالة التليفون والحماية",
            "loc" to "الموقع + موقع مباشر 15 دقيقة",
            "history" to "آخر نقاط موقع متسجلة",
            "photo" to "صورة أمامية وخلفية دلوقتي",
            "video" to "فيديو أمامي وخلفي 10 ثواني",
            "audio" to "تسجيل صوت 10 ثواني",
            "lost" to "وضع الضياع: قفل + رنة + موقع + صورة",
            "msg" to "رسالة على شاشة القفل",
            "ring" to "رنة بأعلى صوت",
            "lock" to "قفل التليفون دلوقتي",
            "dead" to "الشاشة السودة",
            "normal" to "الرجوع من الشاشة السودة",
            "stop" to "إيقاف الرنة وكتم التنبيهات",
            "resume" to "رجوع التنبيهات",
            "net" to "أزرار الطيران وبيانات الموبايل",
            "diag" to "تشخيص كامل",
            "version" to "إصدار التطبيق",
            "update" to "فحص وجود تحديث",
            "help" to "قائمة الأوامر",
        )
    }
}
