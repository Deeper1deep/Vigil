package com.deeper.vigil.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CapturePolicyTest {
    @Test fun fullPlanMatchesOwnerSpec() {
        assertEquals(
            listOf(
                CapturePolicy.Step.FRONT_PHOTO, CapturePolicy.Step.BACK_PHOTO,
                CapturePolicy.Step.FRONT_VIDEO, CapturePolicy.Step.BACK_VIDEO,
                CapturePolicy.Step.AUDIO,
            ),
            CapturePolicy.plan(photos = true, videos = true, audio = true),
        )
        assertEquals(10, CapturePolicy.VIDEO_SECONDS)
        assertEquals(10, CapturePolicy.AUDIO_SECONDS)
    }

    @Test fun pendingStepsRestoreInSpecOrder() {
        // Pending steps persist as a set; order must come back as the owner spec.
        assertEquals(
            listOf(
                CapturePolicy.Step.FRONT_PHOTO, CapturePolicy.Step.BACK_VIDEO,
                CapturePolicy.Step.AUDIO,
            ),
            CapturePolicy.orderedSteps(setOf("AUDIO", "BACK_VIDEO", "FRONT_PHOTO", "AUDIO", "BOGUS")),
        )
    }

    @Test fun runnableStepsRespectPermissions() {
        val full = CapturePolicy.plan(photos = true, videos = true, audio = true)
        assertEquals(full, CapturePolicy.runnableSteps(full, camera = true, microphone = true))
        assertEquals(
            listOf(CapturePolicy.Step.AUDIO),
            CapturePolicy.runnableSteps(full, camera = false, microphone = true),
        )
        assertEquals(
            full.dropLast(1),
            CapturePolicy.runnableSteps(full, camera = true, microphone = false),
        )
        assertEquals(
            emptyList<CapturePolicy.Step>(),
            CapturePolicy.runnableSteps(full, camera = false, microphone = false),
        )
        assertTrue(CapturePolicy.needsCamera(full))
        assertTrue(CapturePolicy.needsMicrophone(full))
        assertFalse(CapturePolicy.needsCamera(listOf(CapturePolicy.Step.AUDIO)))
    }

    @Test fun togglesAndCooldown() {
        assertEquals(listOf(CapturePolicy.Step.AUDIO), CapturePolicy.plan(false, false, true))
        assertTrue(CapturePolicy.shouldRun(1000, 0, false))
        assertFalse(CapturePolicy.shouldRun(1000, 900, false))
        assertTrue(CapturePolicy.shouldRun(1000, 900, true))
    }
}
