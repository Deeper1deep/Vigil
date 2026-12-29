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
        val now = System.currentTimeMillis()
        val log = EventLog(context)
        val settings = VigilSettings(context)

        // Two gates in front of every outgoing alert, because one event must never become a burst:
        // the owner's mute, and a cooldown per identical alert. Either way the event still goes
        // into the on-device log, so nothing is lost - it just does not ring his phone again.
        val muted = settings.mutedUntil > now
        val cooling = AlertGate.coolingDown(context, title, detail, now)
        if (muted || cooling) {
            log.add(LogEntry(now, title, if (muted) "$detail (التنبيهات مكتومة)" else "$detail (اتكرر، مابعتش)", actor))
            return
        }

        log.add(LogEntry(now, title, detail, actor))

        if (!isOnline(context)) {
            // Nothing can leave the phone right now; keep it and send when the radio is back.
            PendingAlerts(context).add(title, detail)
            return
        }

        AlertGate.markSent(context, title, detail, now)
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
        connection.outputStream.use { it.write(body) }
        val code = connection.responseCode
        connection.disconnect()
        if (code !in 200..299) error("telegram http $code")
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
}
