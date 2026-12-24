package com.deeper.vigil

import com.deeper.vigil.security.BreakInDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BreakInDetectorTest {

    private var time = 1_000L
    private fun detector() = BreakInDetector { time }

    @Test
    fun correctCodeWithoutFailuresIsNotABreakIn() {
        val detector = detector()
        assertNull(detector.onUnlocked())
    }

    @Test
    fun oneFailureThenSuccessIsReported() {
        val detector = detector()
        detector.onFailedAttempt()
        time = 2_000L
        val event = detector.onUnlocked()
        assertEquals(1, event?.failedAttempts)
        assertEquals(1_000L, event?.firstFailureAt)
        assertEquals(2_000L, event?.unlockedAt)
    }

    @Test
    fun severalFailuresKeepTheFirstFailureTime() {
        val detector = detector()
        detector.onFailedAttempt()
        time = 1_500L
        detector.onFailedAttempt()
        time = 1_800L
        detector.onFailedAttempt()
        time = 3_000L
        val event = detector.onUnlocked()
        assertEquals(3, event?.failedAttempts)
        assertEquals(1_000L, event?.firstFailureAt)
        assertEquals(3_000L, event?.unlockedAt)
    }

    @Test
    fun theCountResetsAfterASuccessfulUnlock() {
        val detector = detector()
        detector.onFailedAttempt()
        detector.onUnlocked()
        assertNull(detector.onUnlocked())
        assertEquals(0, detector.failedCount)
    }
}
