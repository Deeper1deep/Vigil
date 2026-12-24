package com.deeper.vigil.location

import android.content.Context
import com.deeper.vigil.notify.AlertDispatcher

/**
 * A live location session the owner starts with /loc and stops with /loc stop.
 *
 * It runs for a fixed window and then ends by itself, so a forgotten session cannot flatten the
 * battery. Every point is a fresh fix with its own accuracy and time; if a fix cannot be taken the
 * message says so instead of repeating an old point as if it were current.
 */
object LiveLocation {

    private const val INTERVAL_MS = 30_000L
    private const val WINDOW_MS = 15 * 60_000L

    @Volatile
    private var worker: Thread? = null

    @Volatile
    private var stopAt: Long = 0L

    val running: Boolean get() = worker?.isAlive == true

    fun start(context: Context) {
        if (running) {
            stopAt = System.currentTimeMillis() + WINDOW_MS
            return
        }
        stopAt = System.currentTimeMillis() + WINDOW_MS
        worker = Thread({
            while (System.currentTimeMillis() < stopAt) {
                val fix = LocationHelper.fresh(context, 12_000)
                val text = if (fix == null) {
                    "مش قادر أجيب موقع جديد دلوقتي. يا الصلاحية مش ممنوحة، يا الموقع مقفول."
                } else {
                    LocationHelper.describe(fix)
                }
                AlertDispatcher.dispatch(context, "موقع مباشر", text, "التليفون")
                runCatching { Thread.sleep(INTERVAL_MS) }
            }
            AlertDispatcher.dispatch(
                context,
                "الموقع المباشر وقف",
                "خلصت الـ15 دقيقة. ابعت /loc تاني لو عايزه من جديد.",
                "التليفون",
            )
            worker = null
        }, "vigil-live-location").apply {
            isDaemon = true
            start()
        }
    }

    fun stop(context: Context) {
        stopAt = 0L
        worker = null
        AlertDispatcher.dispatch(context, "الموقع المباشر اتوقف", "بأمر منك.", "التليفون")
    }
}
