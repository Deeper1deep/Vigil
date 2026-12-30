package com.deeper.vigil.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import java.util.TimeZone

class LocationHistoryPolicyTest {

    private val now = 1_700_000_000_000L

    private fun entry(
        at: Long,
        latitude: Double = 30.0444,
        longitude: Double = 31.2357,
        accuracy: Float? = 12f,
        source: String = "live",
    ) = LocationHistory.Entry(at, latitude, longitude, accuracy, source)

    @Test
    fun pruneDropsEntriesOlderThanThirtyDaysAndSortsNewestFirst() {
        val day = 24 * 60 * 60_000L
        val entries = listOf(
            entry(now - 31 * day),
            entry(now - 1_000L),
            entry(now - 30 * day),
            entry(now),
        )

        val pruned = LocationHistoryPolicy.prune(entries, now)

        assertEquals(listOf(now, now - 1_000L, now - 30 * day), pruned.map { it.at })
    }

    @Test
    fun pruneCapsAtTwoHundredNewest() {
        val entries = (0 until 250).map { entry(now - it * 60_000L) }

        val pruned = LocationHistoryPolicy.prune(entries, now)

        assertEquals(200, pruned.size)
        assertEquals(now, pruned.first().at)
        assertEquals(now - 199 * 60_000L, pruned.last().at)
    }

    @Test
    fun nearIdenticalFixWithinFiveMinutesIsDeduplicated() {
        val existing = listOf(entry(now))
        // ~11 m north, one minute later: same spot for history purposes.
        val candidate = entry(now + 60_000L, latitude = 30.0445)

        assertFalse(LocationHistoryPolicy.shouldRecord(candidate, existing))
    }

    @Test
    fun sameSpotAfterFiveMinutesIsRecordedAgain() {
        val existing = listOf(entry(now))
        val candidate = entry(now + LocationHistoryPolicy.DEDUPE_WINDOW_MS)

        assertTrue(LocationHistoryPolicy.shouldRecord(candidate, existing))
    }

    @Test
    fun movedFixWithinFiveMinutesIsRecorded() {
        val existing = listOf(entry(now))
        // ~1.1 km north, one minute later.
        val candidate = entry(now + 60_000L, latitude = 30.0544)

        assertTrue(LocationHistoryPolicy.shouldRecord(candidate, existing))
    }

    @Test
    fun staleLastKnownFixIsNotReRecordedAgainstOlderHistory() {
        val staleAt = now - 2 * 24 * 60 * 60_000L
        val existing = listOf(entry(now), entry(staleAt))
        // The same stale fix looked up again: nearest in time is the old entry, not the newest.
        val candidate = entry(staleAt, source = "last_known")

        assertFalse(LocationHistoryPolicy.shouldRecord(candidate, existing))
    }

    @Test
    fun firstFixIsAlwaysRecorded() {
        assertTrue(LocationHistoryPolicy.shouldRecord(entry(now), emptyList()))
    }

    @Test
    fun encodeDecodeRoundTripsIncludingMissingAccuracy() {
        val entries = listOf(
            entry(now),
            entry(now - 60_000L, accuracy = null, source = "last_known"),
        )

        assertEquals(entries, LocationHistoryPolicy.decode(LocationHistoryPolicy.encode(entries)))
    }

    @Test
    fun decodeSkipsMalformedLinesAndSanitizesSource() {
        val raw = listOf(
            "not-a-line",
            "$now|30.0444|31.2357|12.0|live",
            "${now - 1_000L}|999.0|31.2357||gps",
            "${now - 2_000L}|30.0|31.0|bad|gps",
        ).joinToString("\n")

        val decoded = LocationHistoryPolicy.decode(raw)

        assertEquals(1, decoded.size)
        assertEquals("live", decoded.single().source)
        assertEquals("a b", LocationHistoryPolicy.sanitizeSource("a|b"))
        assertEquals("unknown", LocationHistoryPolicy.sanitizeSource("  "))
    }

    @Test
    fun formatEmptyStateIsArabic() {
        val text = LocationHistoryPolicy.format(emptyList())

        assertTrue(text.contains("مفيش مواقع متسجلة"))
    }

    @Test
    fun formatShowsNewestFirstWithMapsLinkTimeAndAccuracy() {
        val entries = listOf(
            entry(now - 60_000L, source = "last_known"),
            entry(now),
        )

        val text = LocationHistoryPolicy.format(
            entries,
            limit = 10,
            timeZone = TimeZone.getTimeZone("UTC"),
            locale = Locale.US,
        )

        assertTrue(text.contains("https://maps.google.com/?q=30.0444,31.2357"))
        assertTrue(text.contains("موقع مباشر"))
        assertTrue(text.contains("آخر موقع معروف"))
        assertTrue(text.contains("الدقة: 12 متر"))
        assertTrue(text.indexOf("موقع مباشر") < text.indexOf("آخر موقع معروف"))
    }

    @Test
    fun formatRespectsLimit() {
        val entries = (0 until 15).map { entry(now - it * 60_000L, latitude = 30.0 + it) }

        val text = LocationHistoryPolicy.format(entries, limit = 3)

        assertEquals(3, text.split("https://maps.google.com/").size - 1)
    }
}
