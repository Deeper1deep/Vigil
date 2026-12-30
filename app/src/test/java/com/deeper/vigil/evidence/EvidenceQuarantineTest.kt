package com.deeper.vigil.evidence

import java.io.IOException
import javax.crypto.AEADBadTagException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EvidenceQuarantineTest {

    private fun record(
        quarantined: Boolean = false,
        state: EvidenceDeliveryState = EvidenceDeliveryState.PENDING,
        permanentlyFailedTargets: Set<String> = emptySet(),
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
        permanentlyFailedTargets = permanentlyFailedTargets,
        quarantined = quarantined,
    )

    @Test
    fun quarantinedRecordIsNeverPending() {
        val targets = setOf("telegram:owner")
        assertTrue(hasUnresolvedDeliveryTarget(record(), targets))
        assertFalse(hasUnresolvedDeliveryTarget(record(quarantined = true), targets))
    }

    @Test
    fun quarantinedRecordIsNotResurrectedByRecoveryPaths() {
        val quarantined = record(
            quarantined = true,
            state = EvidenceDeliveryState.FAILED_PERMANENT,
            permanentlyFailedTargets = setOf("email:owner@example.com"),
        )
        assertEquals(quarantined, clearPermanentFailures(quarantined))
        assertEquals(
            quarantined,
            reconcileRecordTargets(quarantined, setOf("telegram:owner")),
        )
    }

    @Test
    fun quarantinedRecordIsNeverEvictedForCapacity() {
        val quarantinedDelivered = record(
            quarantined = true,
            state = EvidenceDeliveryState.DELIVERED,
        )
        // One slot total, already taken by the quarantined record: the
        // import must fail rather than evict quarantined evidence.
        assertEquals(
            null,
            selectDeliveredEvictions(
                records = listOf(quarantinedDelivered),
                incomingBytes = 1L,
                maxItems = 1,
                maxTotalBytes = 1_000L,
            ),
        )
    }

    @Test
    fun corruptClassificationCoversAuthenticationAndHeaderFailures() {
        assertTrue(isCorruptEvidenceError(EvidenceCorruptException("damaged")))
        assertTrue(
            isCorruptEvidenceError(
                IOException(
                    "Evidence authentication failed; file may be damaged or altered",
                    AEADBadTagException("tag mismatch"),
                )
            )
        )
        assertTrue(isCorruptEvidenceError(IOException("Unknown evidence file format")))
        assertTrue(isCorruptEvidenceError(IOException("Evidence file header is incomplete")))
    }

    @Test
    fun transientFailuresDoNotQuarantine() {
        assertFalse(isCorruptEvidenceError(IOException("Unable to publish authenticated evidence file")))
        assertFalse(isCorruptEvidenceError(IOException("No space left on device")))
        assertFalse(
            isCorruptEvidenceError(
                IOException("Unable to initialize evidence decryption", RuntimeException("keystore busy"))
            )
        )
        assertFalse(
            isCorruptEvidenceError(
                IOException(
                    "Encrypted evidence was migrated, but the legacy plaintext copy could not be removed"
                )
            )
        )
    }
}
