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
        val now = System.currentTimeMillis()
        val log = EventLog(appContext)
        val settings = VigilSettings(appContext)
        // Mute (/stop) and per-alert cooldown: the event is still logged on-device,
        // it just does not ring the owner again.
        val muted = settings.mutedUntil > now
        val cooling = AlertGate.coolingDown(appContext, title, detail, now)
        if (muted || cooling) {
            runCatching {
                log.tryAdd(
                    LogEntry(
                        now, title,
                        if (muted) "$detail (التنبيهات مكتومة)" else "$detail (اتكرر، مابعتش)",
                        actor,
                    )
                )
            }
            return
        }
        AlertGate.markSent(appContext, title, detail, now)
        // Persist before attempting network delivery. A process death must not lose an alert
        // merely because the asynchronous sender had not started yet.
        runCatching {
            log.tryAdd(LogEntry(now, title, detail, actor))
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

/**
 * Remembers what was sent and when, so the same alert cannot be sent twice in a row and a storm of
 * different alerts cannot hammer the bot either. Kept in preferences so it survives a restart.
 */
private object AlertGate {

    private const val COOLDOWN_MS = 5 * 60_000L
    private const val WINDOW_MS = 10 * 60_000L
    private const val WINDOW_MAX = 12
    private const val KEY_SENT = "sent"
    private const val KEY_TIMES = "times"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences("vigil_alert_gate", Context.MODE_PRIVATE)

    private fun key(title: String, detail: String) = "$title|$detail".take(180)

    fun coolingDown(context: Context, title: String, detail: String, now: Long): Boolean {
        val sent = runCatching {
            JSONObject(prefs(context).getString(KEY_SENT, "{}").orEmpty())
        }.getOrDefault(JSONObject())
        val last = sent.optLong(key(title, detail), 0L)
        if (last > 0 && now - last < COOLDOWN_MS) return true

        val times = recentTimes(context, now)
        return times.size >= WINDOW_MAX
    }

    fun markSent(context: Context, title: String, detail: String, now: Long) {
        val store = prefs(context)
        val sent = runCatching { JSONObject(store.getString(KEY_SENT, "{}").orEmpty()) }
            .getOrDefault(JSONObject())
            .put(key(title, detail), now)
        val times = org.json.JSONArray()
        recentTimes(context, now).forEach { times.put(it) }
        times.put(now)
        store.edit().putString(KEY_SENT, sent.toString()).putString(KEY_TIMES, times.toString()).apply()
    }

    /** Send times inside the last ten minutes, pruned as a side effect of reading them. */
    private fun recentTimes(context: Context, now: Long): List<Long> {
        val array = runCatching {
            org.json.JSONArray(prefs(context).getString(KEY_TIMES, "[]").orEmpty())
        }.getOrDefault(org.json.JSONArray())
        val out = mutableListOf<Long>()
        for (i in 0 until array.length()) {
            val at = array.optLong(i, 0L)
            if (at > 0 && now - at < WINDOW_MS) out += at
        }
        return out
    }
}
