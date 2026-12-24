package com.deeper.vigil.security

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.os.Build
import android.os.Vibrator
import android.os.VibratorManager
import android.content.Context.VIBRATOR_SERVICE

/** The device-admin actions Vigil is allowed to take on a phone it protects. */
object AdminActions {

    private fun dpm(context: Context): DevicePolicyManager? =
        context.getSystemService(DevicePolicyManager::class.java)

    /** Locks the screen right now. Returns false when device admin is off or the call fails. */
    fun lockNow(context: Context): Boolean {
        val manager = dpm(context) ?: return false
        if (!manager.isAdminActive(adminComponent(context))) return false
        return runCatching {
            manager.lockNow()
            true
        }.getOrDefault(false)
    }

    /** Wipes the phone. Irreversible, and it takes Vigil with it. */
    fun wipe(context: Context, confirm: Boolean): Boolean {
        if (!confirm) return false
        val manager = dpm(context) ?: return false
        if (!manager.isAdminActive(adminComponent(context))) return false
        return runCatching {
            manager.wipeData(0)
            true
        }.getOrDefault(false)
    }

    fun setPasswordQuality(context: Context) {
        val admin = adminComponent(context)
        val manager = dpm(context) ?: return
        if (!manager.isAdminActive(admin)) return
        runCatching {
            manager.setPasswordQuality(admin, DevicePolicyManager.PASSWORD_QUALITY_SOMETHING)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                manager.setPasswordMinimumLength(admin, 4)
            }
        }
    }

    fun vibrate(context: Context, millis: Long = 400) {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(VIBRATOR_SERVICE) as? Vibrator
        }
        runCatching { vibrator?.vibrate(millis) }
    }
}
