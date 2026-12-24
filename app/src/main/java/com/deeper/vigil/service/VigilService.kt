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
import com.deeper.vigil.data.VigilSettings
import com.deeper.vigil.net.TelegramBot
import com.deeper.vigil.notify.AlertDispatcher
import com.deeper.vigil.security.AdminActions

/**
 * Keeps the phone protected while the screen is off: runs the bot, watches the SIM,
 * and survives a reboot. Android requires the small notification; it can't be hidden.
 */
class VigilService : Service() {

    private var bot: TelegramBot? = null
    private var simReceiver: BroadcastReceiver? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
        startBotIfConfigured()
        watchSim()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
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
        if (bot != null) return
        val token = VigilSettings(this).telegramBotToken
        if (token.isNotEmpty()) {
            bot = TelegramBot(this, token).also { it.start() }
        }
    }

    private fun watchSim() {
        val settings = VigilSettings(this)
        val manager = getSystemService(TelephonyManager::class.java)
        val current = runCatching { manager?.simOperatorName.orEmpty() }.getOrDefault("")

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
        val channel = NotificationChannel(
            CHANNEL_ID,
            "حماية Vigil",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "بيشتغل في الخلفية عشان يحمي التليفون"
            setShowBadge(false)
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
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setContentTitle("Vigil شغال")
            .setContentText("بيحمي التليفون في الخلفية")
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        bot?.stop()
        simReceiver?.let { runCatching { unregisterReceiver(it) } }
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "vigil_service"
        private const val NOTIFICATION_ID = 101
        private const val ACTION_SIM_STATE_CHANGED = "android.intent.action.SIM_STATE_CHANGED"
        private const val EXTRA_SIM_STATE = "ss"

        fun start(context: Context) {
            val intent = Intent(context, VigilService::class.java)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }
    }
}
