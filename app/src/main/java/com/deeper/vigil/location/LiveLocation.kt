package com.deeper.vigil.location

import android.content.Context
import com.deeper.vigil.notify.AlertDispatcher

/** A permission-gated live location session started by the authenticated owner. */
object LiveLocation {

    private const val INTERVAL_MS = 30_000L
    private const val WINDOW_MS = 15 * 60_000L

    enum class StartResult {
        STARTED,
        ALREADY_RUNNING,
        PERMISSION_DENIED,
        LOCATION_DISABLED,
    }

    @Volatile
    private var worker: Thread? = null

    @Volatile
    private var stopAt: Long = 0L

    @Volatile
    private var generation: Long = 0L

    val running: Boolean get() = worker?.isAlive == true

    @Synchronized
    fun start(context: Context): StartResult {
        when (LocationHelper.accessState(context)) {
            LocationAccessState.PERMISSION_DENIED -> return StartResult.PERMISSION_DENIED
            LocationAccessState.LOCATION_DISABLED -> return StartResult.LOCATION_DISABLED
            LocationAccessState.AVAILABLE -> Unit
        }
        if (running) {
            stopAt = System.currentTimeMillis() + WINDOW_MS
            return StartResult.ALREADY_RUNNING
        }

        val appContext = context.applicationContext
        val gen = ++generation
        stopAt = System.currentTimeMillis() + WINDOW_MS
        worker = Thread({
            var endedNaturally = true
            try {
                while (gen == generation && System.currentTimeMillis() < stopAt) {
                    when (LocationHelper.accessState(appContext)) {
                        LocationAccessState.PERMISSION_DENIED -> {
                            AlertDispatcher.dispatch(
                                appContext,
                                "جلسة الموقع اتوقفت",
                                "صلاحية الموقع اتسحبت. لم يعد Vigil يتتبع الموقع.",
                                "التليفون",
                            )
                            endedNaturally = false
                            break
                        }
                        LocationAccessState.LOCATION_DISABLED -> {
                            AlertDispatcher.dispatch(
                                appContext,
                                "جلسة الموقع اتوقفت",
                                "خدمات الموقع اتقفلت. لم يعد Vigil يتتبع الموقع.",
                                "التليفون",
                            )
                            endedNaturally = false
                            break
                        }
                        LocationAccessState.AVAILABLE -> Unit
                    }

                    // fresh() records each fix into the encrypted LocationHistory as "live".
                    val fix = LocationHelper.fresh(appContext, 12_000, source = "live")
                    if (gen != generation) return@Thread
                    // Permission/provider state may change while the location request is waiting.
                    if (LocationHelper.accessState(appContext) != LocationAccessState.AVAILABLE) continue
                    val text = if (fix == null) {
                        "مش قادر أجيب موقع جديد دلوقتي. مفيش إحداثيات حديثة متاحة."
                    } else {
                        LocationHelper.describe(fix)
                    }
                    AlertDispatcher.dispatch(appContext, "موقع مباشر", text, "التليفون")
                    try {
                        Thread.sleep(INTERVAL_MS)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        endedNaturally = false
                        break
                    }
                }
            } finally {
                if (gen == generation) {
                    if (endedNaturally && System.currentTimeMillis() >= stopAt) {
                        AlertDispatcher.dispatch(
                            appContext,
                            "الموقع المباشر وقف",
                            "خلصت الـ15 دقيقة. ابعت /loc تاني لو عايزه من جديد.",
                            "التليفون",
                        )
                    }
                    worker = null
                }
            }
        }, "vigil-live-location").apply {
            isDaemon = true
            start()
        }
        return StartResult.STARTED
    }

    @Synchronized
    fun stop(context: Context) {
        generation++
        stopAt = 0L
        worker?.interrupt()
        worker = null
        AlertDispatcher.dispatch(context, "الموقع المباشر اتوقف", "بأمر منك.", "التليفون")
    }
}
