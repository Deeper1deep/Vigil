package com.deeper.vigil.security

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.deeper.vigil.MainActivity

/**
 * Opens the app from the dialer with *#*#84445#*#* (VIGIL on the keypad).
 * Release builds have no launcher icon, so this is the way in.
 */
class SecretDialReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != "android.provider.Telephony.SECRET_CODE") return
        if (intent.data?.host != SECRET_HOST) return

        context.startActivity(
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        )
    }

    companion object {
        const val SECRET_HOST = "84445"
    }
}
