package com.deeper.vigil.security

import android.Manifest
import android.app.NotificationManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat

/**
 * What the app needs before it can protect the phone, and whether each one is in place.
 * Every row here maps to something the protection actually uses, nothing more.
 */
data class PermissionSnapshot(
    val deviceAdmin: Boolean = false,
    val backgroundLocation: Boolean = false,
    val batteryExempt: Boolean = false,
    val notificationPolicy: Boolean = false,
    val sms: Boolean = false,
    val phoneState: Boolean = false,
    val notifications: Boolean = false,
) {
    val grantedCount: Int
        get() = listOf(
            deviceAdmin, backgroundLocation, batteryExempt, notificationPolicy, sms, phoneState, notifications,
        ).count { it }

    val complete: Boolean
        get() = grantedCount == TOTAL

    companion object {
        /** Rows shown on the setup screen. Keep in step with the rows themselves. */
        const val TOTAL = 7

        fun read(context: Context) = PermissionSnapshot(
            deviceAdmin = isDeviceAdmin(context),
            backgroundLocation = hasBackgroundLocation(context),
            batteryExempt = context.getSystemService(PowerManager::class.java)
                ?.isIgnoringBatteryOptimizations(context.packageName) == true,
            notificationPolicy = context.getSystemService(NotificationManager::class.java)
                ?.isNotificationPolicyAccessGranted == true,
            sms = hasSms(context),
            phoneState = hasPhoneState(context),
            notifications = hasNotifications(context),
        )
    }
}

fun adminComponent(context: Context) = ComponentName(context, VigilAdmin::class.java)

fun isDeviceAdmin(context: Context): Boolean =
    context.getSystemService(DevicePolicyManager::class.java)?.isAdminActive(adminComponent(context)) == true

fun hasFineLocation(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED

fun hasBackgroundLocation(context: Context): Boolean {
    if (!hasFineLocation(context)) return false
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
    } else {
        true
    }
}

fun requestDeviceAdminIntent(context: Context): Intent =
    Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
        .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, adminComponent(context))
        .putExtra(
            DevicePolicyManager.EXTRA_ADD_EXPLANATION,
            "Vigil بيستخدم مدير الجهاز عشان يدعم القفل والمسح عن بعد. لازم تلغي تفعيله قبل إزالة التطبيق؛ لكنه لا يمنع مالك الجهاز من إزالة التطبيق نهائيًا.",
        )

fun hasSms(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.RECEIVE_SMS) ==
        PackageManager.PERMISSION_GRANTED &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) ==
        PackageManager.PERMISSION_GRANTED

fun hasNotifications(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
    return ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED
}

fun hasPhoneState(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) ==
        PackageManager.PERMISSION_GRANTED

fun batterySettingsIntent(): Intent =
    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)

/**
 * Opens the "Do Not Disturb access" list, where Vigil has to be allowed so it can ring
 * at full volume while the phone is on silent. The app only appears in that list because
 * the manifest declares ACCESS_NOTIFICATION_POLICY. Some One UI builds ignore the
 * per-app detail page, so this opens the list itself.
 */
fun notificationPolicyIntent(context: Context): Intent =
    Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)

fun appDetailsIntent(context: Context): Intent =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
