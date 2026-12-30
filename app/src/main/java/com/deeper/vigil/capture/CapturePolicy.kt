package com.deeper.vigil.capture

/** Owner capture spec: front+back photo, front+back 10s video, then 10s audio. */
object CapturePolicy {
    const val VIDEO_SECONDS = 10
    const val AUDIO_SECONDS = 10
    const val COOLDOWN_MS = 5 * 60 * 1000L

    enum class Step { FRONT_PHOTO, BACK_PHOTO, FRONT_VIDEO, BACK_VIDEO, AUDIO }

    fun plan(photos: Boolean, videos: Boolean, audio: Boolean): List<Step> = buildList {
        if (photos) { add(Step.FRONT_PHOTO); add(Step.BACK_PHOTO) }
        if (videos) { add(Step.FRONT_VIDEO); add(Step.BACK_VIDEO) }
        if (audio) add(Step.AUDIO)
    }

    /**
     * Pending steps are persisted as a string set, which loses order. Always restore them
     * in spec order so a retry never records audio before the photos, for example.
     */
    fun orderedSteps(names: Collection<String>): List<Step> =
        names.mapNotNull { name -> Step.entries.firstOrNull { it.name == name } }
            .distinct()
            .sortedBy { it.ordinal }

    /**
     * Steps that can actually run with the permissions currently granted. A missing camera
     * must not block an audio-only plan, and a missing microphone drops only the audio step
     * (videos then record without an audio track).
     */
    fun runnableSteps(plan: List<Step>, camera: Boolean, microphone: Boolean): List<Step> =
        plan.filter { step ->
            when (step) {
                Step.AUDIO -> microphone
                else -> camera
            }
        }

    fun needsCamera(plan: List<Step>): Boolean = plan.any { it != Step.AUDIO }

    fun needsMicrophone(plan: List<Step>): Boolean = plan.any {
        it == Step.AUDIO || it == Step.FRONT_VIDEO || it == Step.BACK_VIDEO
    }

    fun shouldRun(now: Long, lastRunAt: Long, force: Boolean): Boolean =
        force || lastRunAt == 0L || now - lastRunAt >= COOLDOWN_MS

    /**
     * Steps for an explicit owner command (/photo, /video, /audio), or null for anything
     * else. The owner asked for exactly these steps, so the per-type intruder toggles in
     * settings do not trim them; permissions still do (see [runnableSteps]).
     */
    fun stepsForOwnerCommand(command: String): List<Step>? = when (command.lowercase()) {
        "photo" -> listOf(Step.FRONT_PHOTO, Step.BACK_PHOTO)
        "video" -> listOf(Step.FRONT_VIDEO, Step.BACK_VIDEO)
        "audio" -> listOf(Step.AUDIO)
        else -> null
    }
}
