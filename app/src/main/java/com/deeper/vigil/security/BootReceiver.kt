package com.deeper.vigil.security

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.deeper.vigil.service.VigilService

/** Comes back up after a reboot without anyone opening the app. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_LOCKED_BOOT_COMPLETED) return
        VigilService.start(context)
    }
}
