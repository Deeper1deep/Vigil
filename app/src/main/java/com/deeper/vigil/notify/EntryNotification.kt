package com.deeper.vigil.notify

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.deeper.vigil.MainActivity

/**
 * The way back in when the launcher icon is hidden.
 *
 * The dial code is not dependable: on Samsung and several other dialers the secret-code broadcast
 * is swallowed and the phone just tries to place a call. So hiding the icon also leaves one quiet,
 * ongoing notification that opens the app. It is low importance, it does not ring, and it goes away
 * the moment the icon is shown again.
 */
object EntryNotification {

    private const val CHANNEL = "vigil_entry"
    private const val ID = 4711

    fun show(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL, "طريقة الدخول", NotificationManager.IMPORTANCE_LOW).apply {
                description = "بتفضل ظاهرة لما تكون أيقونة التطبيق مخفية"
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, CHANNEL)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }
        val notification = builder
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setContentTitle("Vigil")
            .setContentText("اضغط هنا لفتح التطبيق")
            .setContentIntent(open)
            .setOngoing(true)
            .setShowWhen(false)
            .build()
        runCatching { manager.notify(ID, notification) }
    }

    fun hide(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.cancel(ID)
    }
}
