package com.deeper.vigil.security

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.deeper.vigil.data.VigilSettings
import com.deeper.vigil.notify.AlertDispatcher
import com.deeper.vigil.service.VigilService

/** Comes back up after a reboot, but only for a phone that was actually set up and armed. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) return
        val settings = VigilSettings(context)
        if (!settings.hasLockCode) return
        if (action == Intent.ACTION_BOOT_COMPLETED) {
            // LOCKED_BOOT_COMPLETED is intentionally not registered: Vigil's settings live in
            // credential-encrypted storage and are unreadable before the first unlock. If the
            // network is not up yet the alert stays in the pending queue and the service ticker
            // flushes it. A package update is not a reboot: no alert.
            runCatching {
                AlertDispatcher.dispatch(
                    context,
                    "التليفون اتفتح",
                    "التليفون اشتغل من جديد، وحماية Vigil بترجع تشتغل.",
                    "التليفون",
                )
            }
        }
        if (settings.serviceMode == com.deeper.vigil.data.ServiceMode.SCHEDULED) {
            // Recreate the inexact polling alarm after reboot without trying to start a service.
            HeartbeatReceiver.schedule(context)
            return
        }
        VigilService.start(context)
    }
}
