package com.deeper.vigil.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.IBinder
import android.telephony.TelephonyManager
import com.deeper.vigil.MainActivity
import com.deeper.vigil.data.EventLog
import com.deeper.vigil.data.LogEntry
import com.deeper.vigil.data.VigilSettings
import com.deeper.vigil.location.LocationHelper
import com.deeper.vigil.net.TelegramBot
import com.deeper.vigil.notify.AlertDispatcher
import com.deeper.vigil.security.AdminActions

/**
 * Provides best-effort background bot/SIM monitoring. Actual uptime depends on Android and OEM
 * execution policies; foreground mode requires a visible notification.
 */
class VigilService : Service() {

    private var bot: TelegramBot? = null
    private var botToken: String = ""
    private var simReceiver: BroadcastReceiver? = null
    private var systemReceiver: BroadcastReceiver? = null
    @Volatile
    private var tickerRunning = false
    private var ticker: Thread? = null

    private var silentMode = false
    private var startupAborted = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        alive = true
        VigilSettings(this).serviceStartedAt = System.currentTimeMillis()
        val mode = VigilSettings(this).serviceMode
        if (mode == com.deeper.vigil.data.ServiceMode.SCHEDULED) {
            // Nothing long-running in this mode: the heartbeat does the polling instead.
            com.deeper.vigil.security.HeartbeatReceiver.schedule(this)
            stopSelf()
            return
        }
        if (mode == com.deeper.vigil.data.ServiceMode.VISIBLE && !com.deeper.vigil.security.hasNotifications(this)) {
            // Without this the foreground notification cannot post, Android kills the service and
            // every remote command dies with it. Say so instead of pretending to run.
            AlertDispatcher.dispatch(
                this,
                "الإشعارات مقفولة",
                "من غير صلاحية الإشعارات الخدمة بتتقفل، والأوامر مش هتوصل. افتح إعدادات التطبيق واسمح بالإشعارات.",
                "التليفون",
            )
            startupAborted = true
            stopSelf()
            return
        }
        com.deeper.vigil.security.HeartbeatReceiver.schedule(this)
        if (mode == com.deeper.vigil.data.ServiceMode.VISIBLE) {
            createChannel()
            if (!startForegroundSafely()) {
                startupAborted = true
                return
            }
        } else {
            // Silent mode is not a foreground service. Android/OEM policy may stop it and may
            // block a background restart; the heartbeat is best-effort only.
            silentMode = true
        }
        startBotIfConfigured()
        watchSim()
        watchSystem()
        checkRoot()
        startTicker()
        Thread { runCatching { com.deeper.vigil.net.BotStatus.check(this) } }.apply { isDaemon = true }.start()
        if (!com.deeper.vigil.security.hasSms(this)) {
            EventLog(this).tryAdd(
                LogEntry(
                    System.currentTimeMillis(),
                    "أوامر الرسائل مش شغالة",
                    "صلاحية الرسائل مش ممنوحة، فالرسائل مش هتوصل. تليجرام شغال عادي.",
                    "التليفون",
                )
            )
        }
    }

    /**
     * Android 14 refuses a location-typed foreground service when location is not granted, and a
     * boot or settings path can hit that. Ask for the type we can actually satisfy, and if even the
     * plain data-sync service is refused, stop quietly instead of crashing the app.
     */
    private fun startForegroundSafely(): Boolean {
        val notification = buildNotification()
        val started = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val locationOk = com.deeper.vigil.security.hasFineLocation(this) &&
                    runCatching {
                        val manager = getSystemService(android.location.LocationManager::class.java)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                            manager?.isLocationEnabled == true
                        } else {
                            manager?.isProviderEnabled(android.location.LocationManager.GPS_PROVIDER) == true ||
                                manager?.isProviderEnabled(android.location.LocationManager.NETWORK_PROVIDER) == true
                        }
                    }.getOrDefault(false)
                val types = if (locationOk) {
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION or
                        android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                } else {
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                }
                startForeground(NOTIFICATION_ID, notification, types)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        }.getOrElse { false }
        if (!started) {
            AlertDispatcher.dispatch(
                this,
                "الحماية ماشتغلتش في الخلفية",
                "النظام رفض تشغيل الخدمة. افتح التطبيق واتأكد من الصلاحيات.",
                "التليفون",
            )
            stopSelf()
            return false
        }
        return true
    }

    /** Airplane mode and a dying battery both leave a trail, even when the radio is off. */
    private fun watchSystem() {
        if (systemReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_AIRPLANE_MODE_CHANGED -> {
                        val on = intent.getBooleanExtra("state", false)
                        if (on) {
                            AlertDispatcher.dispatch(
                                this@VigilService,
                                "وضع الطيران اتفتح",
                                "الشبكة اتقفلت على التليفون. التنبيه هيتأخر لحد ما ترجع.",
                                "التليفون",
                            )
                        } else {
                            Thread { runCatching { AlertDispatcher.flushQueue(applicationContext) } }
                                .apply { isDaemon = true }.start()
                        }
                    }
                    Intent.ACTION_BATTERY_LOW -> {
                        val where = LocationHelper.describe(LocationHelper.lastKnown(this@VigilService))
                        AlertDispatcher.dispatch(this@VigilService, "البطارية على وشك تخلص", where, "التليفون")
                    }
                    Intent.ACTION_POWER_CONNECTED, Intent.ACTION_POWER_DISCONNECTED -> {
                        // Opt-in only, default off. The toggle lives in VigilSettings'
                        // prefs file under "charger_alerts" (the Settings UI switch is
                        // added separately); read it raw here so this service does not
                        // depend on a settings property that may not exist yet. Read at
                        // event time so flipping the toggle needs no service restart.
                        // Normal alert: mute/duplicate/budget gate applies as usual.
                        val enabled = runCatching {
                            this@VigilService.getSharedPreferences("vigil_settings", Context.MODE_PRIVATE)
                                .getBoolean("charger_alerts", false)
                        }.getOrDefault(false)
                        if (enabled) {
                            val battery = this@VigilService
                                .getSystemService(android.os.BatteryManager::class.java)
                                ?.getIntProperty(
                                    android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY
                                ) ?: -1
                            val connected = intent.action == Intent.ACTION_POWER_CONNECTED
                            AlertDispatcher.dispatch(
                                this@VigilService,
                                if (connected) "الشاحن اتوصل" else "الشاحن اتفصل",
                                if (battery >= 0) "البطارية $battery%" else "نسبة البطارية مش معروفة",
                                "التليفون",
                            )
                        }
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)
            addAction(Intent.ACTION_BATTERY_LOW)
            // Charger alerts ride the same dynamically-registered receiver: no new
            // permission, and they only fire while this service is running.
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        runCatching { registerReceiver(receiver, filter) }
        systemReceiver = receiver
    }

    /** Best effort: looks for the usual root markers, and says so if it finds any. */
    private fun checkRoot() {
        val markers = listOf(
            "/system/app/Superuser.apk", "/sbin/su", "/system/bin/su", "/system/xbin/su",
            "/data/local/xbin/su", "/data/local/bin/su", "/system/sd/xbin/su",
            "/system/bin/failsafe/su", "/data/local/su", "/su/bin/su",
        )
        val binary = markers.any { path -> runCatching { java.io.File(path).exists() }.getOrDefault(false) }
        val magisk = runCatching {
            java.io.File("/sbin/.magisk").exists() || java.io.File("/data/adb/magisk").exists()
        }.getOrDefault(false)
        if (binary || magisk) {
            AlertDispatcher.dispatch(
                this,
                "علامات روت على التليفون",
                "فيه ملفات روت ظاهرة. الحماية ممكن تكون اتكسرت.",
                "التليفون",
            )
        }
    }

    /** Retries anything queued while the phone had no connection. */
    private fun startTicker() {
        if (ticker?.isAlive == true) return
        tickerRunning = true
        ticker = Thread({
            while (tickerRunning && !Thread.currentThread().isInterrupted) {
                runCatching { AlertDispatcher.flushQueue(applicationContext) }
                runCatching {
                    val keyguard = getSystemService(android.app.KeyguardManager::class.java)
                    // Only an armed capture service can be triggered from here. Creating a
                    // camera/microphone foreground service from this background ticker is
                    // refused on Android 14+; unarmed pending steps wait for the owner's
                    // notification tap or next app open instead of retrying every 2 minutes.
                    if (VigilSettings(applicationContext).pendingCapture &&
                        keyguard?.isKeyguardLocked != true &&
                        com.deeper.vigil.capture.CaptureService.isArmed()
                    ) {
                        com.deeper.vigil.capture.CaptureService.start(applicationContext, force = true)
                    }
                }
                // Evidence selected by the owner stays private and queued until Telegram is
                // reachable; retry it alongside ordinary alerts after connectivity returns.
                runCatching {
                    com.deeper.vigil.evidence.EvidenceDelivery.deliverPending(applicationContext)
                }
                try {
                    Thread.sleep(120_000)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
            }
        }, "vigil-flush").apply {
            isDaemon = true
            start()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (startupAborted) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (VigilSettings(this).serviceMode == com.deeper.vigil.data.ServiceMode.SCHEDULED) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        startBotIfConfigured()
        rearmIfNeeded()
        return START_STICKY
    }

    /** After a reboot, put the lock screen or dead mode back before anything else. */
    private fun rearmIfNeeded() {
        val settings = VigilSettings(this)
        val target = when {
            settings.deadMode -> com.deeper.vigil.DeadModeActivity::class.java
            settings.lockScreenArmed -> com.deeper.vigil.LockActivity::class.java
            else -> null
        } ?: return
        runCatching {
            startActivity(
                Intent(this, target).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            )
        }
    }

    private fun startBotIfConfigured() {
        val token = VigilSettings(this).telegramBotToken
        if (bot != null && token == botToken) return
        // Token changed (or cleared) in settings: restart polling on the new one instead of
        // silently keeping the old bot alive until the process dies.
        bot?.stop()
        bot = null
        botToken = token
        if (token.isNotEmpty()) {
            bot = TelegramBot(this, token).also { it.start() }
        }
    }

    private fun watchSim() {
        val settings = VigilSettings(this)
        val manager = getSystemService(TelephonyManager::class.java)
        // A read that fails (no phone-state permission, or the radio is busy) must not look like
        // "the SIM name is empty", because then a real SIM change would be invisible.
        val current = runCatching { manager?.simOperatorName.orEmpty() }.getOrElse { error ->
            AlertDispatcher.dispatch(
                this,
                "مش قادر أقرا اسم الشريحة",
                "مراقبة تغيير الشريحة مش شغالة: ${error.message.orEmpty()}",
                "التليفون",
            )
            ""
        }

        if (settings.lastSimName.isEmpty()) {
            settings.lastSimName = current
        } else if (current.isNotEmpty() && current != settings.lastSimName) {
            settings.lastSimName = current
            AlertDispatcher.dispatch(
                this,
                "الشريحة اتغيرت",
                "شريحة جديدة اتحطت في التليفون، والتليفون اتقفل.",
                actor = "التليفون",
            )
            AdminActions.lockNow(this)
        }

        if (simReceiver == null) {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    if (intent?.action != ACTION_SIM_STATE_CHANGED) return
                    val state = intent.getIntExtra(EXTRA_SIM_STATE, -1)
                    if (state == TelephonyManager.SIM_STATE_READY) {
                        val name = runCatching { manager?.simOperatorName.orEmpty() }.getOrDefault("")
                        val stored = VigilSettings(this@VigilService).lastSimName
                        if (stored.isNotEmpty() && name.isNotEmpty() && name != stored) {
                            VigilSettings(this@VigilService).lastSimName = name
                            AlertDispatcher.dispatch(
                                this@VigilService,
                                "الشريحة اتغيرت",
                                "شريحة جديدة اتحطت في التليفون، والتليفون اتقفل.",
                                actor = "التليفون",
                            )
                            AdminActions.lockNow(this@VigilService)
                        }
                    }
                }
            }
            registerReceiver(receiver, IntentFilter(ACTION_SIM_STATE_CHANGED))
            simReceiver = receiver
        }
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        // When the owner asked for no permanent notification, the channel drops to the lowest
        // importance: still a foreground notification, because Android requires one, but silent,
        // badge-free and collapsed in the shade.
        val hidden = VigilSettings(this).hideServiceNotification
        val channel = NotificationChannel(
            CHANNEL_ID,
            "حماية Vigil",
            if (hidden) NotificationManager.IMPORTANCE_MIN else NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "بيشتغل في الخلفية عشان يحمي التليفون"
            setShowBadge(false)
            if (hidden) setSound(null, null)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = Notification.Builder(this, CHANNEL_ID)
        return builder
            .setContentTitle("Vigil شغال")
            .setContentText("بيحمي التليفون في الخلفية")
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentIntent(open)
            // Foreground-service notice stays in the shade; nothing on the lock screen
            // should say the phone is being guarded.
            .setVisibility(Notification.VISIBILITY_SECRET)
            .setOngoing(true)
            .build()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Best-effort restart request. Android may reject background service starts here.
        if (!VigilService.start(applicationContext)) {
            com.deeper.vigil.security.HeartbeatReceiver.schedule(this)
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        alive = false
        tickerRunning = false
        ticker?.interrupt()
        ticker = null
        bot?.stop()
        simReceiver?.let { runCatching { unregisterReceiver(it) } }
        systemReceiver?.let { runCatching { unregisterReceiver(it) } }
        super.onDestroy()
    }

    companion object {
        @Volatile
        private var alive = false

        fun isRunning(): Boolean = alive

        private const val CHANNEL_ID = "vigil_service"
        private const val NOTIFICATION_ID = 101
        private const val ACTION_SIM_STATE_CHANGED = "android.intent.action.SIM_STATE_CHANGED"
        private const val EXTRA_SIM_STATE = "ss"

        fun start(context: Context): Boolean {
            // Preview declares no FGS permissions; starting would crash inside the service.
            if (context.packageName.endsWith(".preview")) return false
            val intent = Intent(context, VigilService::class.java)
            val visible = VigilSettings(context).serviceMode == com.deeper.vigil.data.ServiceMode.VISIBLE
            return runCatching {
                // Only the visible mode promises a foreground notification. Starting a foreground
                // service and then not calling startForeground crashes the app on Android 8+.
                if (visible) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
                true
            }.getOrElse { error ->
                // A refused start must leave a trace: silently swallowing it made
                // "protection is on" indistinguishable from a dead service.
                runCatching {
                    EventLog(context).tryAdd(
                        LogEntry(
                            System.currentTimeMillis(),
                            "تعذر بدء خدمة Vigil",
                            "النظام رفض تشغيل الخدمة: ${error.message ?: error.javaClass.simpleName}",
                            "التليفون",
                        )
                    )
                }
                false
            }
        }
    }
}
