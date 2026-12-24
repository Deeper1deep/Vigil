package com.deeper.vigil.notify

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings

/**
 * Airplane mode and mobile data cannot be switched by an ordinary app with device admin: airplane
 * mode needs WRITE_SECURE_SETTINGS (system privilege) and mobile data needs MODIFY_PHONE_STATE
 * (signature privilege). Even a device owner cannot flip airplane mode, because it is not in the
 * settings allowlist DevicePolicyManager.setGlobalSetting accepts.
 *
 * So instead of pretending, this posts one high-priority notification whose buttons open the exact
 * system panels, which is the fastest honest route on a normal phone.
 */
object NetworkPanel {

    private const val CHANNEL = "vigil_network"
    private const val ID = 4712

    fun post(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL, "الشبكة", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "اختصارات لوضع الطيران والبيانات"
            }
            manager.createNotificationChannel(channel)
        }
        val airplane = PendingIntent.getActivity(
            context,
            1,
            Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val data = PendingIntent.getActivity(
            context,
            2,
            Intent(Settings.ACTION_DATA_ROAMING_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, CHANNEL)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }
        val notification = builder
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .setContentTitle("شبكة التليفون")
            .setContentText("وضع الطيران أو البيانات: اضغط لفتح الإعداد")
            .setAutoCancel(true)
            .addAction(Notification.Action.Builder(null, "وضع الطيران", airplane).build())
            .addAction(Notification.Action.Builder(null, "بيانات الموبايل", data).build())
            .build()
        runCatching { manager.notify(ID, notification) }
    }
}
