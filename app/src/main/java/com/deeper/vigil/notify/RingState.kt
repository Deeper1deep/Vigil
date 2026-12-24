package com.deeper.vigil.notify

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The ring that is playing right now, kept here so it can be stopped before its sixty seconds are
 * up: the owner sends /ring stop, or taps the action on the notification. The notification is
 * public, so the action shows on the lock screen and he does not have to unlock the phone first.
 */
object RingState {

    private const val CHANNEL = "vigil_ring"
    private const val ID = 4713

    @Volatile
    private var stopper: (() -> Unit)? = null

    private val finished = AtomicBoolean(true)

    fun start(context: Context, stop: () -> Unit) {
        stopper = stop
        finished.set(false)
        post(context)
    }

    fun isRinging(): Boolean = stopper != null

    /** Stops the sound, puts the volume and Do Not Disturb state back, and takes the notification away. */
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL, "الرنة", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "زرار لإيقاف الرنة من شاشة القفل"
                setSound(null, null)
                enableVibration(false)
            }
            manager.createNotificationChannel(channel)
        }
        val stopIntent = PendingIntent.getBroadcast(
            context,
            3,
            Intent(context, RingStopReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, CHANNEL)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }
        val notification = builder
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
