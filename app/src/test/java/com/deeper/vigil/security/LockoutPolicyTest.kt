package com.deeper.vigil.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LockoutPolicyTest {

    @Test
    fun triesUnderTheThresholdDoNotPauseEntry() {
        for (attempts in 0 until LockoutPolicy.MAX_ATTEMPTS) {
            assertNull("$attempts", LockoutPolicy.waitMinutesAfterFailure(attempts))
            assertNull("$attempts", LockoutPolicy.lockoutUntil(attempts, now = 1_000L))
        }
    }

    @Test
    fun waitDoublesWithEachWrongTryPastTheThreshold() {
        assertEquals(1L, LockoutPolicy.waitMinutesAfterFailure(5))
        assertEquals(2L, LockoutPolicy.waitMinutesAfterFailure(6))
        assertEquals(4L, LockoutPolicy.waitMinutesAfterFailure(7))
        assertEquals(8L, LockoutPolicy.waitMinutesAfterFailure(8))
        assertEquals(16L, LockoutPolicy.waitMinutesAfterFailure(9))
        assertEquals(32L, LockoutPolicy.waitMinutesAfterFailure(10))
    }

    @Test
    fun waitIsCappedSoTheOwnerIsNeverLockedOutForGood() {
        assertEquals(LockoutPolicy.MAX_WAIT_MINUTES, LockoutPolicy.waitMinutesAfterFailure(11))
        assertEquals(LockoutPolicy.MAX_WAIT_MINUTES, LockoutPolicy.waitMinutesAfterFailure(20))
        assertEquals(LockoutPolicy.MAX_WAIT_MINUTES, LockoutPolicy.waitMinutesAfterFailure(1_000))
    }

    @Test
    fun lockoutDeadlineIsNowPlusTheWait() {
        assertEquals(61_000L, LockoutPolicy.lockoutUntil(attempts = 5, now = 1_000L))
        assertEquals(121_000L, LockoutPolicy.lockoutUntil(attempts = 6, now = 1_000L))
    }

    @Test
    fun entryResumesAtTheDeadline() {
        assertTrue(LockoutPolicy.isLockedOut(lockoutUntil = 61_000L, now = 60_999L))
        assertFalse(LockoutPolicy.isLockedOut(lockoutUntil = 61_000L, now = 61_000L))
        assertFalse(LockoutPolicy.isLockedOut(lockoutUntil = 0L, now = 61_000L))
    }
}
