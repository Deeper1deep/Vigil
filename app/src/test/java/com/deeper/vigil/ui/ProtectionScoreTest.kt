package com.deeper.vigil.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtectionScoreTest {
    @Test fun fullProtectionScores100() {
        assertEquals(100, protectionScore(true, true, true, true, true, true, 7, 7, 80))
    }

    @Test fun nothingScoresLow() {
        assertEquals(0, protectionScore(false, false, false, false, false, false, 0, 7, 10))
    }

    @Test fun partialStatesScoreBetween() {
        val enabledNotArmed = protectionScore(true, true, false, false, true, true, 7, 7, 80)
        val armed = protectionScore(true, true, true, false, true, true, 7, 7, 80)
        assertTrue(armed > enabledNotArmed)
        assertTrue(enabledNotArmed in 1..99)
    }
}
