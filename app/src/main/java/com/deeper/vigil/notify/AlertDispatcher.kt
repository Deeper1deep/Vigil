package com.deeper.vigil.notify

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.deeper.vigil.data.EventLog
import com.deeper.vigil.data.LogEntry
import com.deeper.vigil.data.TrustedContacts
import com.deeper.vigil.data.VigilSettings
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * One place that decides where an alert goes: the on-device log, then Telegram to the owner
 * and every Telegram contact, then email to the owner and every email contact.
 *
 * Sends are fire-and-forget on a small executor; a failure is written to the log rather than lost.
 */
object AlertDispatcher {

    private val executor = Executors.newSingleThreadExecutor()

    fun dispatch(context: Context, title: String, detail: String, actor: String = "التليفون") {
        val log = EventLog(context)
        log.add(LogEntry(System.currentTimeMillis(), title, detail, actor))

        if (!isOnline(context)) {
            // Nothing can leave the phone right now; keep it and send when the radio is back.
            PendingAlerts(context).add(title, detail)
            return
        }

        val settings = VigilSettings(context)
        val contacts = TrustedContacts(context)

        val emailRecipients = buildList {
            if (settings.emailConfigured) {
                if (settings.alertEmail.isNotEmpty()) add(settings.alertEmail)
                addAll(contacts.emails())
            }
        }
        val smtpUser = settings.smtpUser
        val smtpPassword = settings.smtpPassword
        val emailSubject = title
        val emailBody = detail

        val targets = buildList {
            if (settings.telegramBotToken.isNotEmpty()) {
                if (contacts.ownerTelegramId.isNotEmpty()) add(contacts.ownerTelegramId)
                addAll(contacts.telegramIds())
            }
        }
        if (emailRecipients.isNotEmpty() && smtpUser.isNotEmpty()) {
            executor.execute {
                runCatching {
                    EmailSender.send(smtpUser, smtpPassword, emailRecipients, emailSubject, emailBody)
                }.onFailure {
                    log.add(LogEntry(System.currentTimeMillis(), "الإيميل مابعتش", it.message.orEmpty(), smtpUser))
                }
            }
        }

        if (targets.isEmpty() || settings.telegramBotToken.isEmpty()) return

        val token = settings.telegramBotToken
        val text = "$title\n$detail"
        executor.execute {
            targets.distinct().forEach { chatId ->
                runCatching { sendTelegram(token, chatId, text) }
                    .onFailure { log.add(LogEntry(System.currentTimeMillis(), "التنبيه مابعتش", it.message.orEmpty(), chatId)) }
            }
        }
    }

    fun isOnline(context: Context): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val network = manager.activeNetwork ?: return false
        val caps = manager.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /** Sends whatever was queued while the phone had no connection. */
    fun flushQueue(context: Context) {
        if (!isOnline(context)) return
        val pending = PendingAlerts(context)
        val items = pending.list()
        if (items.isEmpty()) return
        pending.clear()
        items.forEach { item -> dispatch(context, item.title, item.detail, "التليفون (متأخر)") }
    }

    private fun sendTelegram(token: String, chatId: String, text: String) {
        val url = URL("https://api.telegram.org/bot$token/sendMessage")
        val body = JSONObject()
            .put("chat_id", chatId)
            .put("text", text)
            .toString()
            .toByteArray()

        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 15_000
            readTimeout = 15_000
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }
        try {
            connection.outputStream.use { it.write(body) }
            val code = connection.responseCode
            val response = (if (code in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader()
                ?.use { it.readText() }
                .orEmpty()
            val accepted = runCatching { JSONObject(response).optBoolean("ok", false) }.getOrDefault(false)
            if (code !in 200..299 || !accepted) {
                error("Telegram rejected alert (HTTP $code)")
            }
        } finally {
            connection.disconnect()
        }
    }
}
