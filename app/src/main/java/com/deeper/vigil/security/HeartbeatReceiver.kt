package com.deeper.vigil.security

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import com.deeper.vigil.data.EventLog
import com.deeper.vigil.data.LogEntry
import com.deeper.vigil.data.VigilSettings
import com.deeper.vigil.service.VigilService

/**
 * Best-effort heartbeat. The alarm is inexact, OEM policy may defer it, and Android may block a
 * background service restart. It improves recovery chances but cannot guarantee continuous uptime.
 */
class HeartbeatReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val settings = VigilSettings(context)
        if (!settings.hasLockCode) return
        if (settings.serviceMode == com.deeper.vigil.data.ServiceMode.SCHEDULED) {
            // No service in this mode: perform one short Telegram poll off the receiver's main
            // thread. pollOnce uses timeout=0 so this does not hold a broadcast for a long poll.
            val token = settings.telegramBotToken
            if (token.isNotEmpty()) {
                val pendingResult = goAsync()
                Thread({
                    try {
                        runCatching { com.deeper.vigil.net.TelegramBot(context, token).pollOnce() }
                    } finally {
                        pendingResult.finish()
                    }
                }, "vigil-scheduled-poll").apply {
                    isDaemon = true
                    start()
                }
            }
            return
        }
        if (VigilService.isRunning()) return
        settings.serviceRestarts = settings.serviceRestarts + 1
        EventLog(context).tryAdd(
            LogEntry(
                System.currentTimeMillis(),
                "الخدمة كانت واقفة",
                "نبضة الحماية شغلتها تاني. عدد المرات: ${settings.serviceRestarts}",
                "التليفون",
            )
        )
        VigilService.start(context)
    }

    companion object {
        private const val REQUEST = 9911
        private const val INTERVAL_MS = 15 * 60 * 1000L

        fun schedule(context: Context) {
            val manager = context.getSystemService(AlarmManager::class.java) ?: return
            val pending = PendingIntent.getBroadcast(
                context,
                REQUEST,
                Intent(context, HeartbeatReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            runCatching {
                manager.setInexactRepeating(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + INTERVAL_MS,
                    INTERVAL_MS,
                    pending,
                )
            }
        }
    }
}
