package com.deeper.vigil.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EventLogPolicyTest {

    private fun entry(at: Long, title: String, actor: String = "123") =
        LogEntry(at, title, "تفاصيل", actor)

    @Test fun rejectionFromSameActorCoalescesWithCount() {
        val first = entry(1_000, "أمر من رقم مش موثوق")
        val merged = EventLogPolicy.merge(listOf(first), entry(2_000, "أمر من رقم مش موثوق"))
        assertEquals(1, merged.size)
        assertEquals(2_000L, merged[0].at)
        assertTrue(merged[0].detail.endsWith("(اتكرر 2 مرة)"))
        val again = EventLogPolicy.merge(merged, entry(3_000, "أمر من رقم مش موثوق"))
        assertEquals(1, again.size)
        assertTrue(again[0].detail.endsWith("(اتكرر 3 مرة)"))
    }

    @Test fun differentActorOrExpiredWindowDoesNotCoalesce() {
        val first = entry(1_000, "رسالة أمر بسر غلط", actor = "0100")
        val other = EventLogPolicy.merge(
            listOf(first), entry(2_000, "رسالة أمر بسر غلط", actor = "0200"),
        )
        assertEquals(2, other.size)
        val expired = EventLogPolicy.merge(
            listOf(first),
            entry(1_000 + EventLogPolicy.COALESCE_WINDOW_MS + 1, "رسالة أمر بسر غلط", "0100"),
        )
        assertEquals(2, expired.size)
    }

    @Test fun securityEntriesAreNeverCoalesced() {
        val first = entry(1_000, "الشريحة اتغيرت", actor = "التليفون")
        val merged = EventLogPolicy.merge(
            listOf(first), entry(2_000, "الشريحة اتغيرت", actor = "التليفون"),
        )
        assertEquals(2, merged.size)
    }

    @Test fun trimEvictsRejectionsBeforeSecurityEntries() {
        val security = (1..3).map { entry(it * 1_000L, "حدث أمني $it", actor = "التليفون") }
        val rejections = (5 downTo 1).map { entry(10_000L + it, "أمر من رقم مش موثوق", actor = "$it") }
        // Newest first, as stored.
        val trimmed = EventLogPolicy.trim(rejections + security, max = 4)
        assertEquals(4, trimmed.size)
        assertEquals(3, trimmed.count { it.title.startsWith("حدث أمني") })
        // The surviving rejection is the newest one.
        assertEquals("5", trimmed.first { it.title == "أمر من رقم مش موثوق" }.actor)
    }

    @Test fun trimAllRejectionsKeepsNewest() {
        val rejections = (5 downTo 1).map { entry(it * 1_000L, "أمر من شات مش خاص", actor = "$it") }
        val trimmed = EventLogPolicy.trim(rejections, max = 2)
        assertEquals(listOf("5", "4"), trimmed.map { it.actor })
    }

    @Test fun trimUnderCapIsUnchanged() {
        val entries = listOf(entry(2_000, "أ"), entry(1_000, "ب"))
        assertEquals(entries, EventLogPolicy.trim(entries, max = 500))
    }
}
