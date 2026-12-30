package com.deeper.vigil.notify

import android.content.Context
import android.net.ConnectivityManager
import android.Manifest
import android.content.pm.PackageManager
import android.net.NetworkCapabilities
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import com.deeper.vigil.data.EventLog
import com.deeper.vigil.data.LogEntry
import com.deeper.vigil.data.TrustedContacts
import com.deeper.vigil.data.VigilSettings
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors

/**
 * Routes alerts to configured owner destinations and retains alerts until every configured
 * destination confirms acceptance. Queue flushing is synchronous on the caller's worker thread.
 */
class TelegramPermanentFailureException(message: String) : Exception(message)

object AlertDispatcher {

    private val executor = Executors.newSingleThreadExecutor()

    fun dispatch(context: Context, title: String, detail: String, actor: String = "التليفون") {
        // Preview is a zero-permission UI trial: no alerts leave (or queue on) it.
        if (context.packageName.endsWith(".preview")) return
        val appContext = context.applicationContext
        val now = System.currentTimeMillis()
        val log = EventLog(appContext)
        val settings = VigilSettings(appContext)
        // Mute (/stop) and per-alert cooldown: the event is still logged on-device,
        // it just does not ring the owner again. Critical security alerts and live-location
        // updates are exempt from the duplicate cooldown and the 12-per-10-minutes budget:
        // a break-in must never be the alert the budget silently eats. They also do not
        // consume budget, so they cannot starve ordinary alerts either.
        val muted = settings.mutedUntil > now
        val critical = AlertGatePolicy.isCritical(title)
        val decision = AlertGatePolicy.decide(
            critical = critical,
            muted = muted,
            duplicateRecent = !critical && AlertGate.isDuplicate(appContext, title, detail, now),
            windowFull = !critical && AlertGate.windowFull(appContext, now),
        )
        if (decision != AlertGatePolicy.Decision.SEND) {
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
        if (!critical) AlertGate.markSent(appContext, title, detail, now)
        // Persist before attempting network delivery. A process death must not lose an alert
        // merely because the asynchronous sender had not started yet.
        runCatching {
            log.tryAdd(LogEntry(now, title, detail, actor))
        }

        var queuedItem: PendingAlert? = null
        val queued = runCatching {
            val pending = PendingAlerts(appContext)
            try {
                queuedItem = pending.add(title, detail)
            } catch (error: Exception) {
                // A full queue must never silently drop a critical alert: evict the oldest
                // non-critical pending alert to make room. If every queued alert is also
                // critical there is nothing safe to evict and the failure is logged below.
                val evictable = if (critical) {
                    pending.list().firstOrNull { !AlertGatePolicy.isCritical(it.title) }
                } else {
                    null
                }
                if (evictable == null) throw error
                pending.remove(evictable)
                queuedItem = pending.add(title, detail)
                log.tryAdd(
                    LogEntry(
                        System.currentTimeMillis(),
                        "تنبيه قديم اتشال من القائمة",
                        "قائمة التنبيهات كانت مليانة، فاتشال أقدم تنبيه غير حرج «${evictable.title}» عشان تنبيه أمني مهم يتحفظ.",
                        actor,
                    )
                )
            }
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
        if (!queued) return
        if (!isOnline(appContext)) {
            // No internet at all: a critical alert goes out by SMS right away instead of
            // waiting in the queue for a network that may never come back. The queued copy
            // still flushes later; smsSent stops the same alert being texted twice.
            val item = queuedItem
            if (critical && item != null) {
                runCatching { executor.execute { runCatching { sendSmsFallback(appContext, item) } } }
            }
            return
        }

        // The queue remains authoritative; a failed or interrupted flush leaves the item pending.
        runCatching {
            executor.execute { runCatching { flushQueue(appContext) } }
        }
    }

    fun isOnline(context: Context): Boolean {
        // Without ACCESS_NETWORK_STATE (preview) these calls throw SecurityException.
        return runCatching {
            val manager = context.getSystemService(ConnectivityManager::class.java)
                ?: return@runCatching false
            val network = manager.activeNetwork ?: return@runCatching false
            val caps = manager.getNetworkCapabilities(network) ?: return@runCatching false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }.getOrDefault(false)
    }

    /**
     * Retries a small batch synchronously. Per-chat Telegram acceptance is persisted before
     * moving to another destination, so another chat or SMTP retry does not resend accepted
     * Telegram alerts. A process death after remote acceptance but before the local commit can
     * still cause a duplicate; exactly-once delivery cannot be guaranteed by the client alone.
     */
    @Synchronized
    fun flushQueue(context: Context): Boolean {
        val appContext = context.applicationContext
        val pending = PendingAlerts(appContext)
        if (!isOnline(appContext)) {
            // Offline flush attempt: critical alerts that never got their SMS fallback
            // (e.g. queued before a reboot) get it now, still once per alert.
            pending.list()
                .filter { AlertGatePolicy.isCritical(it.title) && !it.smsSent }
                .forEach { runCatching { sendSmsFallback(appContext, it) } }
            return pending.list().isEmpty()
        }
        val now = System.currentTimeMillis()
        pending.list()
            .filter { it.nextAttemptAt <= now }
            // Critical alerts flush first; stable sort keeps FIFO within each class.
            .sortedByDescending { AlertGatePolicy.isCritical(it.title) }
            .take(MAX_FLUSH_BATCH)
            .forEach { item ->
            val delivered = runCatching {
                sendToConfiguredDestinations(appContext, item)
            }.getOrDefault(false)
            if (delivered) {
                runCatching { pending.remove(item) }
            } else {
                runCatching { pending.markAttemptFailed(item) }
                // Internet channels failed for a critical alert: SMS fallback, once per
                // alert and under the daily cap. Failure here only logs; it never queues
                // another alert, so there is no loop.
                if (AlertGatePolicy.isCritical(item.title) && !item.smsSent) {
                    runCatching { sendSmsFallback(appContext, item) }
                }
            }
            // A failing alert must not block newer ones behind it; it stays queued and
            // is retried on the next flush while the rest of the batch proceeds.
        }
        // More than one batch may be queued; the caller must retry until the durable queue drains.
        return pending.list().isEmpty()
    }

    @Synchronized
    private fun sendToConfiguredDestinations(context: Context, item: PendingAlert): Boolean {
        val settings = VigilSettings(context)
        val contacts = TrustedContacts(context)
        val emailRecipients = if (settings.emailConfigured) {
            buildList {
                if (settings.alertEmail.isNotBlank()) add(settings.alertEmail)
                addAll(contacts.emails())
            }.distinct()
        } else emptyList()
        val smtpUser = settings.smtpUser
        val smtpPassword = settings.smtpPassword
        val token = settings.telegramBotToken
        val telegramTargets = if (token.isNotBlank()) {
            buildList {
                if (contacts.ownerTelegramId.isNotBlank()) add(contacts.ownerTelegramId)
                addAll(contacts.telegramIds())
            }.distinct()
        } else emptyList()

        var hasConfiguredDestination = false
        var everyTargetDelivered = true
        val log = EventLog(context)
        val queue = PendingAlerts(context)

        if (emailRecipients.isNotEmpty() && smtpUser.isNotBlank() && smtpPassword.isNotBlank()) {
            hasConfiguredDestination = true
            if (item.emailPermanentlyFailed) {
                // Keep the event queued, but do not retry this unchanged credential set.
                everyTargetDelivered = false
            } else {
                try {
                    EmailSender.send(smtpUser, smtpPassword, emailRecipients, item.title, item.detail, item.at)
                } catch (error: Exception) {
                    everyTargetDelivered = false
                    if (error is EmailPermanentFailureException) {
                        queue.markEmailPermanentlyFailed(item)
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
            // Entries created by older app versions used one boolean for all chats. Preserve
            // that success decision during upgrade; new entries track each bot/chat separately.
            if (!item.telegramDelivered) {
                telegramTargets.forEach { chatId ->
                    val targetKey = telegramTargetKey(token, chatId)
                    when {
                        targetKey in item.telegramDeliveredTargets -> Unit
                        targetKey in item.telegramPermanentlyFailedTargets -> everyTargetDelivered = false
                        else -> {
                            try {
                                sendTelegram(token, chatId, com.deeper.vigil.net.BotStyle.wrap("🚨", item.title, item.detail))
                                queue.markTelegramTargetDelivered(item, targetKey)
                            } catch (error: Exception) {
                                everyTargetDelivered = false
                                if (error is TelegramPermanentFailureException) {
                                    queue.markTelegramTargetPermanentlyFailed(item, targetKey)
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
                    }
                }
                if (telegramTargets.any { chatId ->
                        val targetKey = telegramTargetKey(token, chatId)
                        targetKey in item.telegramPermanentlyFailedTargets
                }) {
                    everyTargetDelivered = false
                }
            }
        }

        return hasConfiguredDestination && everyTargetDelivered
    }

    /**
     * Sends one critical alert by SMS to the owner phone + trusted phone contacts.
     * Returns how many messages were handed to SmsManager. Daily cap is persisted so a
     * restart cannot reset it; the per-alert smsSent flag is set before sending so a
     * crash mid-send cannot re-text the same alert on the next flush.
     */
    @Synchronized
    private fun sendSmsFallback(context: Context, item: PendingAlert): Int {
        val settings = VigilSettings(context)
        val permission = ContextCompat.checkSelfPermission(
            context, Manifest.permission.SEND_SMS,
        ) == PackageManager.PERMISSION_GRANTED
        val recipients = SmsAlertPolicy.recipients(
            settings.ownerPhone,
            runCatching { TrustedContacts(context).phones() }.getOrDefault(emptyList()),
        )
        val sentToday = smsSentToday(context)
        if (!SmsAlertPolicy.shouldSend(
                critical = AlertGatePolicy.isCritical(item.title),
                enabled = settings.smsAlertsEnabled,
                permissionGranted = permission,
                internetDelivered = false,
                sentToday = sentToday,
                recipientCount = recipients.size,
            )
        ) return 0
        val targets = recipients.take(SmsAlertPolicy.allowedRecipients(sentToday, recipients.size))
        if (targets.isEmpty()) return 0
        runCatching { PendingAlerts(context).markSmsSent(item) }
        val text = SmsAlertPolicy.text(item.title, item.detail)
        var sent = 0
        for (target in targets) {
            val ok = runCatching {
                @Suppress("DEPRECATION")
                val sms = SmsManager.getDefault()
                val parts = sms.divideMessage(text)
                if (parts.size <= 1) {
                    sms.sendTextMessage(target, null, text, null, null)
                } else {
                    sms.sendMultipartTextMessage(target, null, parts, null, null)
                }
            }.isSuccess
            if (ok) sent++
            EventLog(context).tryAdd(
                LogEntry(
                    System.currentTimeMillis(),
                    if (ok) "تنبيه SMS اتبعت" else "تنبيه SMS مابعتش",
                    "تنبيه حرج «${item.title}» ${if (ok) "اتبعت" else "مابعتش"} برسالة نصية لعدم وصوله بالنت.",
                    target,
                )
            )
        }
        if (sent > 0) recordSmsSent(context, sent)
        return sent
    }

    private fun smsSentToday(context: Context): Int {
        val prefs = context.getSharedPreferences(SMS_PREFS, Context.MODE_PRIVATE)
        val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            .format(java.util.Date())
        return if (prefs.getString(KEY_SMS_DAY, "") == today) prefs.getInt(KEY_SMS_COUNT, 0) else 0
    }

    private fun recordSmsSent(context: Context, count: Int) {
        val prefs = context.getSharedPreferences(SMS_PREFS, Context.MODE_PRIVATE)
        val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            .format(java.util.Date())
        val current = if (prefs.getString(KEY_SMS_DAY, "") == today) prefs.getInt(KEY_SMS_COUNT, 0) else 0
        prefs.edit().putString(KEY_SMS_DAY, today).putInt(KEY_SMS_COUNT, current + count).commit()
    }

    /** Persist only a one-way target fingerprint, never the bot token or raw chat ID. */
    private fun telegramTargetKey(token: String, chatId: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest("$token\u0000$chatId".toByteArray(Charsets.UTF_8))
            .take(16)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }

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
    private const val SMS_PREFS = "vigil_sms_alerts"
    private const val KEY_SMS_DAY = "day"
    private const val KEY_SMS_COUNT = "count"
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

    /** Same title+detail already sent inside the cooldown window. */
    fun isDuplicate(context: Context, title: String, detail: String, now: Long): Boolean {
        val sent = runCatching {
            JSONObject(prefs(context).getString(KEY_SENT, "{}").orEmpty())
        }.getOrDefault(JSONObject())
        val last = sent.optLong(key(title, detail), 0L)
        return last > 0 && now - last < COOLDOWN_MS
    }

    /** The 12-per-10-minutes budget for ordinary alerts is exhausted. */
    fun windowFull(context: Context, now: Long): Boolean =
        recentTimes(context, now).size >= WINDOW_MAX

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

/**
 * Pure alert-gate rules, kept Android-free so they are unit-testable. Alerts are typed by
 * their Arabic title at every call site, so criticality is classified from the title.
 */
internal object AlertGatePolicy {

    enum class Decision { SEND, SUPPRESS_MUTED, SUPPRESS_DUPLICATE, SUPPRESS_BUDGET }

    /** Exact critical titles: SIM change, admin disable, wipe, dead mode, live location. */
    private val CRITICAL_TITLES = setOf(
        "الشريحة اتغيرت",
        "الحماية اتوقفت",
        "محاولة مسح بكود غلط",
        "مسح عن بعد",
        "وضع ميت",
        "موقع مباشر",
        "جلسة الموقع اتوقفت",
        "الموقع المباشر وقف",
        "الموقع المباشر اتوقف",
        "علامات روت على التليفون",
        "الحماية ماشتغلتش في الخلفية",
        "الإشعارات مقفولة",
    )

    /** Break-in titles embed the attempt count, so they are matched by fragment. */
    private val CRITICAL_FRAGMENTS = listOf(
        "محاولات فتح",
        "محاولة فاشلة لفتح قفل",
        "دخول بعد محاولات غلط",
        "دخول ناجح بعد محاولة فاشلة",
        "حد فتح التطبيق بعد محاولات غلط",
    )

    fun isCritical(title: String): Boolean =
        title in CRITICAL_TITLES || CRITICAL_FRAGMENTS.any { it in title }

    /**
     * Critical alerts bypass duplicate suppression and the send budget; the owner's explicit
     * mute still applies to everything and is logged, never silent.
     */
    fun decide(
        critical: Boolean,
        muted: Boolean,
        duplicateRecent: Boolean,
        windowFull: Boolean,
    ): Decision = when {
        muted -> Decision.SUPPRESS_MUTED
        critical -> Decision.SEND
        duplicateRecent -> Decision.SUPPRESS_DUPLICATE
        windowFull -> Decision.SUPPRESS_BUDGET
        else -> Decision.SEND
    }
}
