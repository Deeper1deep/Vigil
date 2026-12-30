package com.deeper.vigil.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CaptureJournalTest {

    private val plan = CapturePolicy.plan(photos = true, videos = true, audio = true)

    @Test fun roundTripRemainingExcludesCompleted() {
        val raw = CaptureJournal.encode(
            "capture-123", plan,
            listOf(CapturePolicy.Step.FRONT_PHOTO, CapturePolicy.Step.BACK_PHOTO),
        )
        val decoded = CaptureJournal.decode(raw)
        assertEquals("capture-123", decoded?.eventId)
        assertEquals(plan, decoded?.plan)
        assertEquals(
            listOf(
                CapturePolicy.Step.FRONT_VIDEO,
                CapturePolicy.Step.BACK_VIDEO,
                CapturePolicy.Step.AUDIO,
            ),
            decoded?.remaining,
        )
    }

    @Test fun nothingCompletedMeansWholePlanRemains() {
        val decoded = CaptureJournal.decode(CaptureJournal.encode("e", plan, emptyList()))
        assertEquals(plan, decoded?.remaining)
    }

    @Test fun allCompletedMeansNothingRemains() {
        val decoded = CaptureJournal.decode(CaptureJournal.encode("e", plan, plan))
        assertEquals(emptyList<CapturePolicy.Step>(), decoded?.remaining)
    }

    @Test fun malformedJournalsDecodeToNull() {
        assertNull(CaptureJournal.decode(""))
        assertNull(CaptureJournal.decode("garbage"))
        assertNull(CaptureJournal.decode("|FRONT_PHOTO|"))
        assertNull(CaptureJournal.decode("e|BOGUS|"))
        assertNull(CaptureJournal.decode("e||"))
    }
}
