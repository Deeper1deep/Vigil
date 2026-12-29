package com.deeper.vigil.evidence

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EvidenceDeliveryTargetsTest {

    private fun record(
        state: EvidenceDeliveryState = EvidenceDeliveryState.PENDING,
        delivered: Set<String> = emptySet(),
        permanentlyFailed: Set<String> = emptySet(),
    ) = EvidenceRecord(
        id = "123e4567-e89b-12d3-a456-426614174000",
        eventId = "event-1",
        createdAt = 1L,
        mediaType = EvidenceMediaType.IMAGE_JPEG,
        fileName = "123e4567-e89b-12d3-a456-426614174000.jpg.enc",
        sizeBytes = 1L,
        source = "test",
        state = state,
        attempts = 0,
        lastError = "",
        deliveredTargets = delivered,
        permanentlyFailedTargets = permanentlyFailed,
    )

    @Test
    fun successfulAndPermanentTargetsAreNotRetried() {
        val item = record(
            delivered = setOf("telegram:owner"),
            permanentlyFailed = setOf("email:owner@example.com"),
        )

        assertFalse(
            hasUnresolvedDeliveryTarget(
                item,
                setOf("telegram:owner", "email:owner@example.com"),
            )
        )
    }

    @Test
    fun newlyConfiguredDestinationCanRetryPreviouslyTerminalRecord() {
        val item = record(
            state = EvidenceDeliveryState.FAILED_PERMANENT,
            permanentlyFailed = setOf("email:owner@example.com"),
        )

        assertTrue(hasUnresolvedDeliveryTarget(item, setOf("telegram:new-owner-chat")))
    }

    @Test
    fun deliveredRecordIsNeverRetriedForAnyDestination() {
        val item = record(state = EvidenceDeliveryState.DELIVERED)

        assertFalse(hasUnresolvedDeliveryTarget(item, setOf("telegram:new-owner-chat")))
    }
}
