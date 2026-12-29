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
 * Routes alerts to configured owner destinations and retains alerts until every configured
 * destination confirms acceptance. Queue flushing is synchronous on the caller's worker thread.
 */
class TelegramPermanentFailureException(message: String) : Exception(message)

object AlertDispatcher {

    private val executor = Executors.newSingleThreadExecutor()

    fun dispatch(context: Context, title: String, detail: String, actor: String = "التليفون") {
        val appContext = context.applicationContext
        val log = EventLog(appContext)
        // Persist before attempting network delivery. A process death must not lose an alert
        // merely because the asynchronous sender had not started yet.
        runCatching {
            log.tryAdd(LogEntry(System.currentTimeMillis(), title, detail, actor))
        }

        val queued = runCatching {
            PendingAlerts(appContext).add(title, detail)
            true
        }.getOrElse {
            runCatching {
                log.tryAdd(
                    LogEntry(
                        System.currentTimeMillis(),
                        "تعذر حفظ التنبيه المعلق",
                        "لم يتمكن Vigil من حفظ التنبيه محليًا؛ تحقق من مساحة التخزين وسلامة قائمة التنبيهات.",
                        actor,
                    )
                )
            }
            false
        }
        if (!queued || !isOnline(appContext)) return

        // The queue remains authoritative; a failed or interrupted flush leaves the item pending.
        runCatching {
            executor.execute { runCatching { flushQueue(appContext) } }
        }
    }

    fun isOnline(context: Context): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val network = manager.activeNetwork ?: return false
        val caps = manager.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /**
     * Retries a small batch synchronously. Items are removed only after every currently
     * configured destination accepts them. If one destination fails, already successful
     * destinations may receive a duplicate on retry, but no configured recipient is silently
     * skipped. A process death before removal can also cause a duplicate.
     */
    @Synchronized
    fun flushQueue(context: Context): Boolean {
        val appContext = context.applicationContext
        val pending = PendingAlerts(appContext)
        if (!isOnline(appContext)) return pending.list().isEmpty()
        val now = System.currentTimeMillis()
        pending.list()
            .filter { it.nextAttemptAt <= now }
            .take(MAX_FLUSH_BATCH)
            .forEach { item ->
            val delivered = runCatching {
                sendToConfiguredDestinations(appContext, item)
            }.getOrDefault(false)
            if (delivered) {
                runCatching { pending.remove(item) }
            } else {
                runCatching { pending.markAttemptFailed(item) }
            }
            // A failing alert must not block newer ones behind it; it stays queued and
            // is retried on the next flush while the rest of the batch proceeds.
        }
        // More than one batch may be queued; the caller must retry until the durable queue drains.
        return pending.list().isEmpty()
    }

    @Synchronized
    private fun sendToConfiguredDestinations(context: Context, item: PendingAlert): Boolean {
        val title = item.title
        val detail = item.detail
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

        var hasConfiguredDestination = false
        var allDestinationsDelivered = true
        val log = EventLog(context)

        if (emailRecipients.isNotEmpty() && smtpUser.isNotBlank() && smtpPassword.isNotBlank()) {
            hasConfiguredDestination = true
            if (!item.emailPermanentlyFailed) {
                runCatching {
                    EmailSender.send(smtpUser, smtpPassword, emailRecipients, title, detail)
                }.onFailure { error ->
                    if (error is EmailPermanentFailureException) {
                        // Permanent rejection (e.g. 535 bad app password): retrying unchanged
                        // credentials only spams the log. Keep the alert for other destinations
                        // and retry email only after the owner saves new credentials.
                        runCatching { PendingAlerts(context).markEmailPermanentlyFailed(item) }
                    } else {
                        allDestinationsDelivered = false
                    }
                    log.tryAdd(
                        LogEntry(
                            System.currentTimeMillis(),
                            "الإيميل مابعتش",
                            error.message.orEmpty(),
                            smtpUser,
                        )
                    )
                }
            }
        }

        if (token.isNotBlank() && telegramTargets.isNotEmpty()) {
            hasConfiguredDestination = true
            if (!item.telegramDelivered) {
                val text = "$title\n$detail"
                var telegramOk = true
                telegramTargets.forEach { chatId ->
                    runCatching { sendTelegram(token, chatId, text) }
                        .onFailure { error ->
                            if (error is TelegramPermanentFailureException) {
                                // Bad token/chat will never succeed unchanged; stop retrying
                                // this alert on Telegram instead of spamming the log forever.
                                runCatching { PendingAlerts(context).markTelegramDelivered(item) }
                            } else {
                                telegramOk = false
                                allDestinationsDelivered = false
                            }
                            log.tryAdd(
                                LogEntry(
                                    System.currentTimeMillis(),
                                    "التنبيه مابعتش",
                                    error.message.orEmpty(),
                                    chatId,
                                )
                            )
                        }
                }
                if (telegramOk) {
                    // Record acceptance so a retry for another destination (e.g. failing
                    // email) never spams Telegram with the same alert again.
                    runCatching { PendingAlerts(context).markTelegramDelivered(item) }
                }
            }
        }

        return hasConfiguredDestination && allDestinationsDelivered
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
                if (code == 400 || code == 401 || code == 403 || code == 404) {
                    throw TelegramPermanentFailureException("Telegram permanently rejected alert (HTTP $code)")
                }
                error("Telegram rejected alert (HTTP $code)")
            }
        } finally {
            connection.disconnect()
        }
    }

    private const val MAX_FLUSH_BATCH = 3
}
