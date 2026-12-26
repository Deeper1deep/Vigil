package com.deeper.vigil.notify

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Owns the active remote ring so it can be stopped by command, notification action, or timeout.
 */
object RingState {
    private const val CHANNEL = "vigil_ring"
    private const val ID = 4713

    @Volatile
    private var stopper: (() -> Unit)? = null
    private val finished = AtomicBoolean(true)

    @Synchronized
    fun start(context: Context, stop: () -> Unit) {
        stop(context)
        stopper = stop
        finished.set(false)
        post(context)
    }

    fun isRinging(): Boolean = stopper != null

    @Synchronized
    fun stop(context: Context) {
        val action = stopper
        stopper = null
        if (action != null && finished.compareAndSet(false, true)) {
            runCatching { action() }
        }
        runCatching { context.getSystemService(NotificationManager::class.java)?.cancel(ID) }
    }

    private fun post(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(CHANNEL, "الرنة", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "زرار لإيقاف الرنة من شاشة القفل"
            setSound(null, null)
            enableVibration(false)
        }
        manager.createNotificationChannel(channel)

        val stopIntent = PendingIntent.getBroadcast(
            context,
            3,
            Intent(context, RingStopReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_silent_mode_off)
            .setContentTitle("التليفون بيرن")
            .setContentText("دوس «قفّل الرنة» لو خلاص")
            .setOngoing(true)
            .setAutoCancel(false)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_ALARM)
            .addAction(Notification.Action.Builder(null, "قفّل الرنة", stopIntent).build())
            .build()
        runCatching { manager.notify(ID, notification) }
    }
}
