package com.deeper.vigil.security

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent

/**
 * The device-admin receiver. This is what lets Vigil block its own uninstall,
 * lock the screen, and wipe the phone on command.
 */
class VigilAdmin : DeviceAdminReceiver() {

    override fun onDisableRequested(context: Context, intent: Intent): CharSequence =
        "لو أوقفت الحماية، التليفون مش هيتقفل ومش هيبعت مكانه لو اتسرق."

    override fun onDisabled(context: Context, intent: Intent) {
        // TODO(P2): lock the device and queue an alert to the owner here.
    }
}
