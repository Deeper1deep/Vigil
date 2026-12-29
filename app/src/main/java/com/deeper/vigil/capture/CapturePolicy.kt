package com.deeper.vigil.capture

/** Owner capture spec: front+back photo, front+back 15s video, then 10s audio. */
object CapturePolicy {
    const val VIDEO_SECONDS = 15
    const val AUDIO_SECONDS = 10
    const val COOLDOWN_MS = 5 * 60 * 1000L

    enum class Step { FRONT_PHOTO, BACK_PHOTO, FRONT_VIDEO, BACK_VIDEO, AUDIO }

    fun plan(photos: Boolean, videos: Boolean, audio: Boolean): List<Step> = buildList {
        if (photos) { add(Step.FRONT_PHOTO); add(Step.BACK_PHOTO) }
        if (videos) { add(Step.FRONT_VIDEO); add(Step.BACK_VIDEO) }
        if (audio) add(Step.AUDIO)
    }

    fun shouldRun(now: Long, lastRunAt: Long, force: Boolean): Boolean =
        force || lastRunAt == 0L || now - lastRunAt >= COOLDOWN_MS
}
