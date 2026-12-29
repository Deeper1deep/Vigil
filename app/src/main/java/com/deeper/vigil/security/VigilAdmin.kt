package com.deeper.vigil.security

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent
import com.deeper.vigil.data.EventLog
import com.deeper.vigil.data.LogEntry
import com.deeper.vigil.capture.CaptureService
import com.deeper.vigil.notify.AlertDispatcher

/**
 * Receives Android's native lock-screen authentication callbacks.
 *
 * This only observes PIN/password/pattern events that Android exposes to an active device
 * administrator with the watch-login policy. It does not read credentials or observe biometric
 * failures. After the configured failed-attempt threshold it asks CaptureService to record evidence.
 * Android may defer camera access until unlock; the visible foreground-service notification and
 * Android camera/microphone privacy indicators remain in place.
 */
class VigilAdmin : DeviceAdminReceiver() {

    override fun onPasswordFailed(context: Context, intent: Intent) {
        val count = tracker(context).recordFailure()
        EventLog(context).tryAdd(
            LogEntry(
                at = System.currentTimeMillis(),
                title = "محاولة فتح قفل Android فاشلة",
                detail = "Android أبلغ عن محاولة فاشلة. عدد المحاولات في نافذة المراقبة: $count.",
                actor = "شاشة قفل Android",
            )
        )
        if (count >= IntruderAttemptTracker.DEFAULT_THRESHOLD) {
            AlertDispatcher.dispatch(
                context = context,
                title = "محاولة فاشلة لفتح قفل Android",
                detail = "تم رصد $count محاولات فاشلة لفتح قفل Android.",
                actor = "شاشة قفل Android",
            )
            CaptureService.start(context, force = false)
        }
    }

    override fun onPasswordSucceeded(context: Context, intent: Intent) {
        if (com.deeper.vigil.data.VigilSettings(context).pendingCapture) {
            CaptureService.start(context, force = true)
        }
        val event = tracker(context).recordSuccessfulUnlock() ?: return
        AlertDispatcher.dispatch(
            context = context,
            title = "دخول ناجح بعد محاولة فاشلة",
            detail = "تم فتح قفل Android بنجاح بعد ${event.failedAttempts} محاولة فاشلة خلال نافذة المراقبة. أول محاولة: ${event.firstFailureAt}، ووقت الفتح: ${event.unlockedAt}.",
            actor = "شاشة قفل Android",
        )
    }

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

    private fun tracker(context: Context): IntruderAttemptTracker {
        val prefs = context.applicationContext.getSharedPreferences(
            PREFS_NAME,
            Context.MODE_PRIVATE,
        )
        return IntruderAttemptTracker(
            loadState = {
                IntruderAttemptState(
                    failedAttempts = prefs.getInt(KEY_FAILED_ATTEMPTS, 0),
                    firstFailureAt = prefs.getLong(KEY_FIRST_FAILURE_AT, 0L),
                )
            },
            saveState = { state ->
                // Commit synchronously: a process death immediately after the system callback
                // must not silently discard the failure count.
                prefs.edit()
                    .putInt(KEY_FAILED_ATTEMPTS, state.failedAttempts)
                    .putLong(KEY_FIRST_FAILURE_AT, state.firstFailureAt)
                    .commit()
            },
        )
    }

    private companion object {
        const val PREFS_NAME = "vigil_intruder_attempts"
        const val KEY_FAILED_ATTEMPTS = "failed_attempts"
        const val KEY_FIRST_FAILURE_AT = "first_failure_at"
    }
}
