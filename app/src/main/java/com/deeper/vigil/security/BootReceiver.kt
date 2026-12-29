package com.deeper.vigil.security

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.deeper.vigil.data.VigilSettings
import com.deeper.vigil.service.VigilService

/** Comes back up after a reboot, but only for a phone that was actually set up and armed. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_LOCKED_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) return
        val settings = VigilSettings(context)
        if (!settings.hasLockCode) return
        if (settings.serviceMode == com.deeper.vigil.data.ServiceMode.SCHEDULED) {
            // Recreate the inexact polling alarm after reboot without trying to start a service.
            HeartbeatReceiver.schedule(context)
            return
        }
        VigilService.start(context)
    }
}
