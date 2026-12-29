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
        assertEquals(15, CapturePolicy.VIDEO_SECONDS)
        assertEquals(10, CapturePolicy.AUDIO_SECONDS)
    }

    @Test fun togglesAndCooldown() {
        assertEquals(listOf(CapturePolicy.Step.AUDIO), CapturePolicy.plan(false, false, true))
        assertTrue(CapturePolicy.shouldRun(1000, 0, false))
        assertFalse(CapturePolicy.shouldRun(1000, 900, false))
        assertTrue(CapturePolicy.shouldRun(1000, 900, true))
    }
}
