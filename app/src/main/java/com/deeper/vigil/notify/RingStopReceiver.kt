package com.deeper.vigil.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.deeper.vigil.data.EventLog
import com.deeper.vigil.data.LogEntry

/** Stops the active remote ring from its lock-screen notification action. */
class RingStopReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        RingState.stop(context)
        runCatching {
            EventLog(context).add(
                LogEntry(
                    at = System.currentTimeMillis(),
                    title = "رنة",
                    detail = "الرنة اتوقفت من الإشعار",
                    actor = "الإشعار",
                )
            )
        }
    }
}
