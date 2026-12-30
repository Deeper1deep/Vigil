package com.deeper.vigil.evidence

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EvidenceEvictionAndRecoveryTest {

    private fun record(
        id: String,
        createdAt: Long,
        sizeBytes: Long = 10L,
        state: EvidenceDeliveryState = EvidenceDeliveryState.PENDING,
        delivered: Set<String> = emptySet(),
        permanentlyFailed: Set<String> = emptySet(),
    ) = EvidenceRecord(
        id = id,
        eventId = "event-1",
        createdAt = createdAt,
        mediaType = EvidenceMediaType.IMAGE_JPEG,
        fileName = "$id.jpg.enc",
        sizeBytes = sizeBytes,
        source = "test",
        state = state,
        attempts = 0,
        lastError = "",
        deliveredTargets = delivered,
        permanentlyFailedTargets = permanentlyFailed,
    )

    private fun delivered(id: String, createdAt: Long, sizeBytes: Long = 10L) =
        record(id, createdAt, sizeBytes, EvidenceDeliveryState.DELIVERED)

    // ---- Eviction selection ----

    @Test
    fun noEvictionWhenImportAlreadyFits() {
        val records = listOf(delivered("a", 1L), record("b", 2L))
        assertEquals(
            emptyList<EvidenceRecord>(),
            selectDeliveredEvictions(records, incomingBytes = 10L, maxItems = 3, maxTotalBytes = 100L),
        )
    }

    @Test
    fun countCapEvictsOldestDeliveredOnly() {
        val records = listOf(
            record("pending-new", 30L),
            delivered("delivered-new", 20L),
            delivered("delivered-old", 10L),
        )
        val evictions = selectDeliveredEvictions(
            records, incomingBytes = 1L, maxItems = 3, maxTotalBytes = 1_000L,
        )
        assertEquals(listOf("delivered-old"), evictions?.map { it.id })
    }

    @Test
    fun byteCapEvictsOldestDeliveredUntilItFits() {
        val records = listOf(
            delivered("old", 1L, sizeBytes = 60L),
            delivered("newer", 2L, sizeBytes = 30L),
            record("pending", 3L, sizeBytes = 10L),
        )
        // 100 stored + 50 incoming: evicting the 60-byte oldest is enough.
        assertEquals(
            listOf("old"),
            selectDeliveredEvictions(records, 50L, maxItems = 100, maxTotalBytes = 100L)
                ?.map { it.id },
        )
        // 100 stored + 80 incoming: both delivered records must go.
        assertEquals(
            listOf("old", "newer"),
            selectDeliveredEvictions(records, 80L, maxItems = 100, maxTotalBytes = 100L)
                ?.map { it.id },
        )
    }

    @Test
    fun undeliveredRecordsAreNeverEvicted() {
        val fullOfPending = listOf(record("a", 1L), record("b", 2L), record("c", 3L))
        assertNull(
            selectDeliveredEvictions(fullOfPending, 1L, maxItems = 3, maxTotalBytes = 1_000L)
        )

        val permanentlyFailed = listOf(
            record("a", 1L, state = EvidenceDeliveryState.FAILED_PERMANENT),
            record("b", 2L, state = EvidenceDeliveryState.FAILED),
            delivered("c", 3L),
        )
        // One delivered record can be evicted, but that still leaves no slot
        // once the incoming item is counted against a cap of 3 with 2 kept.
        assertEquals(
            listOf("c"),
            selectDeliveredEvictions(permanentlyFailed, 1L, maxItems = 3, maxTotalBytes = 1_000L)
                ?.map { it.id },
        )
        assertNull(
            selectDeliveredEvictions(
                permanentlyFailed + record("d", 4L),
                incomingBytes = 1L,
                maxItems = 3,
                maxTotalBytes = 1_000L,
            )
        )
    }

    @Test
    fun importLargerThanWholeCapCannotFit() {
        assertNull(
            selectDeliveredEvictions(
                listOf(delivered("a", 1L)),
                incomingBytes = 101L,
                maxItems = 100,
                maxTotalBytes = 100L,
            )
        )
    }

    // ---- Stale-target clearing / credential-change recovery ----

    @Test
    fun staleEmailPermanentFailureIsClearedForRetry() {
        val item = record(
            "a", 1L,
            state = EvidenceDeliveryState.FAILED_PERMANENT,
            permanentlyFailed = setOf("email:old-smtp@example.com:owner@example.com:aaaa1111"),
        )
        val current = setOf("email:new-smtp@example.com:owner@example.com:bbbb2222")
        val reconciled = reconcileRecordTargets(item, current)
        assertTrue(reconciled.permanentlyFailedTargets.isEmpty())
        assertEquals(EvidenceDeliveryState.PENDING, reconciled.state)
        assertTrue(hasUnresolvedDeliveryTarget(reconciled, current))
    }

    @Test
    fun currentPermanentFailureIsKept() {
        val target = "telegram:12345:aaaa1111"
        val item = record(
            "a", 1L,
            state = EvidenceDeliveryState.FAILED_PERMANENT,
            permanentlyFailed = setOf(target),
        )
        assertEquals(item, reconcileRecordTargets(item, setOf(target)))
    }

    @Test
    fun telegramTokenChangeClearsFailureAndMigratesDelivered() {
        val failed = record(
            "a", 1L,
            state = EvidenceDeliveryState.FAILED_PERMANENT,
            permanentlyFailed = setOf("telegram:12345:oldtoken"),
        )
        val reconciledFailed = reconcileRecordTargets(failed, setOf("telegram:12345:newtoken"))
        assertTrue(reconciledFailed.permanentlyFailedTargets.isEmpty())
        assertEquals(EvidenceDeliveryState.PENDING, reconciledFailed.state)

        // Same chat, new bot token: already delivered there, do not re-send.
        val sent = record(
            "b", 2L,
            state = EvidenceDeliveryState.PENDING,
            delivered = setOf("telegram:12345:oldtoken"),
        )
        val reconciledSent = reconcileRecordTargets(sent, setOf("telegram:12345:newtoken"))
        assertEquals(setOf("telegram:12345:newtoken"), reconciledSent.deliveredTargets)
        assertEquals(EvidenceDeliveryState.DELIVERED, reconciledSent.state)
    }

    @Test
    fun legacyOwnerPlusContactsEmailTargetMigratesToOwnerOnlyKey() {
        val current = setOf("email:smtp@example.com:owner@example.com:bbbb2222")
        val sent = record(
            "a", 1L,
            state = EvidenceDeliveryState.PENDING,
            delivered = setOf("email:owner@example.com,friend@example.com"),
        )
        val reconciled = reconcileRecordTargets(sent, current)
        assertEquals(current, reconciled.deliveredTargets)
        assertEquals(EvidenceDeliveryState.DELIVERED, reconciled.state)

        val failed = record(
            "b", 2L,
            state = EvidenceDeliveryState.FAILED_PERMANENT,
            permanentlyFailed = setOf("email:owner@example.com,friend@example.com"),
        )
        val reconciledFailed = reconcileRecordTargets(failed, current)
        assertTrue(reconciledFailed.permanentlyFailedTargets.isEmpty())
        assertEquals(EvidenceDeliveryState.PENDING, reconciledFailed.state)
    }

    @Test
    fun changedRecipientDoesNotInheritOldDelivery() {
        val sent = record(
            "a", 1L,
            state = EvidenceDeliveryState.PENDING,
            delivered = setOf("email:smtp@example.com:old-owner@example.com:aaaa1111"),
        )
        val current = setOf("email:smtp@example.com:new-owner@example.com:aaaa1111")
        val reconciled = reconcileRecordTargets(sent, current)
        assertEquals(EvidenceDeliveryState.PENDING, reconciled.state)
        assertTrue(hasUnresolvedDeliveryTarget(reconciled, current))
    }

    @Test
    fun staleFailureDoesNotBlockDeliveredState() {
        val item = record(
            "a", 1L,
            state = EvidenceDeliveryState.FAILED_PERMANENT,
            delivered = setOf("telegram:12345:aaaa1111"),
            permanentlyFailed = setOf("email:gone@example.com:owner@example.com:bbbb2222"),
        )
        // Email is no longer configured; Telegram already has the file.
        val reconciled = reconcileRecordTargets(item, setOf("telegram:12345:aaaa1111"))
        assertTrue(reconciled.permanentlyFailedTargets.isEmpty())
        assertEquals(EvidenceDeliveryState.DELIVERED, reconciled.state)
    }

    @Test
    fun noConfiguredTargetsLeavesRecordUntouched() {
        val item = record(
            "a", 1L,
            state = EvidenceDeliveryState.FAILED_PERMANENT,
            permanentlyFailed = setOf("email:smtp@example.com:owner@example.com:aaaa1111"),
        )
        assertEquals(item, reconcileRecordTargets(item, emptySet()))
    }

    // ---- Manual clear ----

    @Test
    fun manualClearReturnsRecordToPending() {
        val item = record(
            "a", 1L,
            state = EvidenceDeliveryState.FAILED_PERMANENT,
            permanentlyFailed = setOf("telegram:12345:aaaa1111", "email:smtp@example.com:owner@example.com:bbbb2222"),
        )
        val cleared = clearPermanentFailures(item)
        assertTrue(cleared.permanentlyFailedTargets.isEmpty())
        assertEquals(EvidenceDeliveryState.PENDING, cleared.state)

        val alreadyDelivered = record(
            "b", 2L,
            state = EvidenceDeliveryState.DELIVERED,
            permanentlyFailed = setOf("email:smtp@example.com:owner@example.com:bbbb2222"),
        )
        assertEquals(
            EvidenceDeliveryState.DELIVERED,
            clearPermanentFailures(alreadyDelivered).state,
        )
    }
}
