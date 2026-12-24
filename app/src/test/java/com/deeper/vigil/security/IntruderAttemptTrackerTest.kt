package com.deeper.vigil.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class IntruderAttemptTrackerTest {

    @Test
    fun oneFailureThenSuccessIsNotReportedAsBreakIn() {
        val fixture = Fixture()
        assertEquals(1, fixture.tracker.recordFailure())

        assertNull(fixture.tracker.recordSuccessfulUnlock())
        assertEquals(IntruderAttemptState(), fixture.state)
    }

    @Test
    fun thresholdFailuresThenSuccessProducesBreakInEvent() {
        val fixture = Fixture()
        fixture.tracker.recordFailure()
        fixture.advanceBy(2_000)
        fixture.tracker.recordFailure()
        fixture.advanceBy(1_000)

        val event = fixture.tracker.recordSuccessfulUnlock()

        assertNotNull(event)
        assertEquals(2, event!!.failedAttempts)
        assertEquals(10_000L, event.firstFailureAt)
        assertEquals(13_000L, event.unlockedAt)
        assertEquals(IntruderAttemptState(), fixture.state)
    }

    @Test
    fun failuresOutsideWindowStartANewSequence() {
        val fixture = Fixture()
        fixture.tracker.recordFailure()
        fixture.advanceBy(IntruderAttemptTracker.DEFAULT_WINDOW_MS + 1)
        assertEquals(1, fixture.tracker.recordFailure())

        assertNull(fixture.tracker.recordSuccessfulUnlock())
    }

    @Test
    fun successAlwaysResetsTheSequence() {
        val fixture = Fixture()
        fixture.tracker.recordFailure()
        fixture.tracker.recordFailure()
        assertNotNull(fixture.tracker.recordSuccessfulUnlock())

        assertEquals(1, fixture.tracker.recordFailure())
        assertNull(fixture.tracker.recordSuccessfulUnlock())
    }

    @Test
    fun clockMovingBackwardsDoesNotReuseOldFailures() {
        val fixture = Fixture()
        fixture.tracker.recordFailure()
        fixture.now = 9_000L

        assertEquals(1, fixture.tracker.recordFailure())
        assertNull(fixture.tracker.recordSuccessfulUnlock())
    }

    private class Fixture {
        var now = 10_000L
        var state = IntruderAttemptState()
        val tracker = IntruderAttemptTracker(
            loadState = { state },
            saveState = { state = it },
            clock = { now },
        )

        fun advanceBy(delta: Long) {
            now += delta
        }
    }
}
