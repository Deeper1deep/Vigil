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
 * Routes alerts to configured owner destinations and retains alerts until at least one
 * destination confirms acceptance. Queue flushing is synchronous on the caller's worker thread.
 */
object AlertDispatcher {

    private val executor = Executors.newSingleThreadExecutor()

    fun dispatch(context: Context, title: String, detail: String, actor: String = "التليفون") {
        val appContext = context.applicationContext
        val log = EventLog(appContext)
        log.add(LogEntry(System.currentTimeMillis(), title, detail, actor))

        if (!isOnline(appContext)) {
            runCatching { PendingAlerts(appContext).add(title, detail) }
                .onFailure {
                    log.add(
                        LogEntry(
                            System.currentTimeMillis(),
                            "تعذر حفظ التنبيه المعلق",
                            "لم يتمكن Vigil من حفظ التنبيه محليًا؛ تحقق من مساحة التخزين.",
                            actor,
                        )
                    )
                }
            return
        }

        executor.execute {
            val delivered = runCatching {
                sendToConfiguredDestinations(appContext, title, detail)
            }.getOrDefault(false)
            if (!delivered) {
                runCatching { PendingAlerts(appContext).add(title, detail) }
                    .onFailure {
                        log.add(
                            LogEntry(
                                System.currentTimeMillis(),
                                "تعذر حفظ التنبيه المعلق",
                                "فشل حفظ التنبيه بعد تعذر إرساله؛ تحقق من مساحة التخزين وسلامة قائمة التنبيهات.",
                                actor,
                            )
                        )
                    }
            }
        }
    }

    fun isOnline(context: Context): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val network = manager.activeNetwork ?: return false
        val caps = manager.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /**
     * Retries a small batch synchronously. Items are removed only after at least one configured
     * destination accepts them; if the process dies before removal, a duplicate is possible but
     * the alert is not silently discarded.
     */
    fun flushQueue(context: Context): Boolean {
        val appContext = context.applicationContext
        val pending = PendingAlerts(appContext)
        if (!isOnline(appContext)) return pending.list().isEmpty()
        pending.list().take(MAX_FLUSH_BATCH).forEach { item ->
            val delivered = runCatching {
                sendToConfiguredDestinations(appContext, item.title, item.detail)
            }.getOrDefault(false)
            if (delivered) {
                runCatching { pending.remove(item) }
            } else {
                return false
            }
        }
        // More than one batch may be queued; the caller must retry until the durable queue drains.
        return pending.list().isEmpty()
    }

    @Synchronized
    private fun sendToConfiguredDestinations(context: Context, title: String, detail: String): Boolean {
        val settings = VigilSettings(context)
        val contacts = TrustedContacts(context)
        val emailRecipients = if (settings.emailConfigured) {
            buildList {
                if (settings.alertEmail.isNotBlank()) add(settings.alertEmail)
                addAll(contacts.emails())
            }.distinct()
        } else {
            emptyList()
        }
        val smtpUser = settings.smtpUser
        val smtpPassword = settings.smtpPassword
        val token = settings.telegramBotToken
        val telegramTargets = buildList {
            if (token.isNotBlank()) {
                if (contacts.ownerTelegramId.isNotBlank()) add(contacts.ownerTelegramId)
                addAll(contacts.telegramIds())
            }
        }.distinct()

        var deliveredAny = false
        val log = EventLog(context)

        if (emailRecipients.isNotEmpty() && smtpUser.isNotBlank() && smtpPassword.isNotBlank()) {
            runCatching {
                EmailSender.send(smtpUser, smtpPassword, emailRecipients, title, detail)
            }.onSuccess {
                deliveredAny = true
            }.onFailure {
                log.add(
                    LogEntry(
                        System.currentTimeMillis(),
                        "الإيميل مابعتش",
                        it.message.orEmpty(),
                        smtpUser,
                    )
                )
            }
        }

        if (token.isNotBlank()) {
            val text = "$title\n$detail"
            telegramTargets.forEach { chatId ->
                runCatching { sendTelegram(token, chatId, text) }
                    .onSuccess { deliveredAny = true }
                    .onFailure {
                        log.add(
                            LogEntry(
                                System.currentTimeMillis(),
                                "التنبيه مابعتش",
                                it.message.orEmpty(),
                                chatId,
                            )
                        )
                    }
            }
        }

        return deliveredAny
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

    private const val MAX_FLUSH_BATCH = 3
}
