package com.deeper.vigil.notify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {

    @Test
    fun equalVersionsCompareZero() {
        assertEquals(0, UpdateChecker.compareVersions("1.0.13", "1.0.13"))
        assertEquals(0, UpdateChecker.compareVersions("v1.0.13", "1.0.13"))
        assertEquals(0, UpdateChecker.compareVersions("1.0", "1.0.0"))
        assertEquals(0, UpdateChecker.compareVersions("v2", "2.0.0"))
    }

    @Test
    fun newerVersionsComparePositive() {
        assertTrue(UpdateChecker.compareVersions("v1.0.14", "1.0.13") > 0)
        assertTrue(UpdateChecker.compareVersions("1.1.0", "1.0.99") > 0)
        assertTrue(UpdateChecker.compareVersions("2.0.0", "1.9.9") > 0)
        assertTrue(UpdateChecker.compareVersions("1.0.13.1", "1.0.13") > 0)
    }

    @Test
    fun olderVersionsCompareNegative() {
        assertTrue(UpdateChecker.compareVersions("1.0.12", "1.0.13") < 0)
        assertTrue(UpdateChecker.compareVersions("v0.9.9", "1.0.0") < 0)
    }

    @Test
    fun suffixesAreIgnored() {
        assertEquals(0, UpdateChecker.compareVersions("1.0.13-beta", "1.0.13"))
        assertEquals(0, UpdateChecker.compareVersions("1.0.13+42", "v1.0.13"))
        assertTrue(UpdateChecker.compareVersions("1.0.14-rc1", "1.0.13") > 0)
    }

    @Test
    fun updateMessageNamesTagAndUrl() {
        val message = UpdateChecker.updateMessage(
            current = "1.0.13",
            tag = "v1.1.0",
            releaseUrl = "https://github.com/Deeper1deep/Vigil/releases/tag/v1.1.0",
        )
        assertTrue(message.contains("v1.1.0"))
        assertTrue(message.contains("1.0.13"))
        assertTrue(message.contains("https://github.com/Deeper1deep/Vigil/releases/tag/v1.1.0"))
    }

    @Test
    fun upToDateMessage() {
        val message = UpdateChecker.updateMessage(
            current = "1.0.13",
            tag = "v1.0.13",
            releaseUrl = "https://github.com/Deeper1deep/Vigil/releases/tag/v1.0.13",
        )
        assertTrue(message.contains("محدّث"))
        assertTrue(message.contains("1.0.13"))
    }
}
