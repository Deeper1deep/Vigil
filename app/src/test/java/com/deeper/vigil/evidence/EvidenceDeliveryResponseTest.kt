package com.deeper.vigil.evidence

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EvidenceDeliveryResponseTest {
    @Test
    fun permanentTelegramClientErrorsAreNotRetriedForever() {
        assertTrue(isPermanentTelegramResponse(400))
        assertTrue(isPermanentTelegramResponse(401))
        assertTrue(isPermanentTelegramResponse(403))
        assertTrue(isPermanentTelegramResponse(404))
    }

    @Test
    fun rateLimitsAndServerErrorsRemainRetryable() {
        assertFalse(isPermanentTelegramResponse(408))
        assertFalse(isPermanentTelegramResponse(409))
        assertFalse(isPermanentTelegramResponse(425))
        assertFalse(isPermanentTelegramResponse(429))
        assertFalse(isPermanentTelegramResponse(500))
        assertFalse(isPermanentTelegramResponse(503))
    }

    @Test
    fun nonErrorStatusesAreNotPermanentFailures() {
        assertFalse(isPermanentTelegramResponse(200))
        assertFalse(isPermanentTelegramResponse(302))
    }
}
