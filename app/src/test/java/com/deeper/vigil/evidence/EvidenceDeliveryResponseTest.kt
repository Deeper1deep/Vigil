package com.deeper.vigil.evidence

import org.junit.Assert.assertEquals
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
    @Test
    fun telegramRoutesPhotosVideosAndOtherMediaCorrectly() {
        assertEquals(
            TelegramUploadRoute("sendPhoto", "photo"),
            telegramUploadRoute(EvidenceMediaType.IMAGE_JPEG, 10L * 1024L * 1024L),
        )
        assertEquals(
            TelegramUploadRoute("sendDocument", "document"),
            telegramUploadRoute(EvidenceMediaType.IMAGE_PNG, 10L * 1024L * 1024L + 1L),
        )
        assertEquals(
            TelegramUploadRoute("sendVideo", "video"),
            telegramUploadRoute(EvidenceMediaType.VIDEO_MP4, 50L * 1024L * 1024L),
        )
        assertEquals(
            TelegramUploadRoute("sendDocument", "document"),
            telegramUploadRoute(EvidenceMediaType.AUDIO_MP4, 1024L),
        )
    }

    @Test
    fun oversizedTelegramVideoIsRejectedBeforeUpload() {
        try {
            telegramUploadRoute(EvidenceMediaType.VIDEO_MP4, 50L * 1024L * 1024L + 1L)
            throw AssertionError("Expected oversized video rejection")
        } catch (expected: TelegramPermanentFailureException) {
            assertTrue(expected.message.orEmpty().contains("50 MiB"))
        }
    }

}
