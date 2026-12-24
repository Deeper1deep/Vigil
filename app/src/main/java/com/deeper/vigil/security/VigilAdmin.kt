package com.deeper.vigil.security

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent
import com.deeper.vigil.notify.AlertDispatcher

/**
 * The device-admin receiver. This is what lets Vigil lock the screen and wipe the phone.
 * It does not stop an uninstall: Android only allows that for a device-owner app, which
 * this is not. What it does do is make the removal visible.
 */
class VigilAdmin : DeviceAdminReceiver() {

    override fun onDisableRequested(context: Context, intent: Intent): CharSequence =
        "لو أوقفت الحماية، التليفون مش هيتقفل ومش هيبعت مكانه لو اتسرق. صاحبه هيعرف إنها اتوقفت."

    override fun onDisabled(context: Context, intent: Intent) {
        AlertDispatcher.dispatch(
            context,
            "الحماية اتوقفت",
            "مدير الجهاز اتلغى من التليفون. القفل والمسح عن بعد مش هيشتغلوا.",
            "التليفون",
        )
    }
}
