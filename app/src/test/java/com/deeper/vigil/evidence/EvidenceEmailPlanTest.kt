package com.deeper.vigil.evidence

import java.util.TimeZone
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class EvidenceEmailPlanTest {

    private lateinit var originalZone: TimeZone

    @Before
    fun useUtc() {
        originalZone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    }

    @After
    fun restoreZone() {
        TimeZone.setDefault(originalZone)
    }

    @Test
    fun captureSourcesMapToArabicLabels() {
        assertEquals("صورة أمامية", evidenceLabel("front_photo", EvidenceMediaType.IMAGE_JPEG))
        assertEquals("صورة خلفية", evidenceLabel("back_photo", EvidenceMediaType.IMAGE_JPEG))
        assertEquals("فيديو أمامي — 10 ثواني", evidenceLabel("front_video", EvidenceMediaType.VIDEO_MP4))
        assertEquals("فيديو خلفي — 10 ثواني", evidenceLabel("back_video", EvidenceMediaType.VIDEO_MP4))
        assertEquals("تسجيل صوتي — 10 ثواني", evidenceLabel("audio", EvidenceMediaType.AUDIO_MP4))
    }

    @Test
    fun unknownSourceNeverEchoesRawEnglish() {
        val label = evidenceLabel("some_internal_source", EvidenceMediaType.IMAGE_PNG)
        assertEquals("صورة", label)
        assertFalse(label.contains("some_internal_source"))
        assertEquals(
            "صورة مختارة",
            evidenceLabel("owner_selected", EvidenceMediaType.IMAGE_JPEG),
        )
    }

    @Test
    fun fileNameIsReadableAndDated() {
        // 2026-12-30T01:25:00Z
        val at = 1798593900000L
        assertEquals(
            "Vigil-front-video-2026-12-30-0125.mp4",
            evidenceFileName("front_video", EvidenceMediaType.VIDEO_MP4, at),
        )
        assertEquals(
            "Vigil-audio-2026-12-30-0125.m4a",
            evidenceFileName("audio", EvidenceMediaType.AUDIO_MP4, at),
        )
    }

    @Test
    fun duplicateNamesGetSuffixes() {
        assertEquals(
            listOf("Vigil-photo-2026-12-30-0125.jpg", "Vigil-photo-2026-12-30-0125-2.jpg"),
            uniqueFileNames(
                listOf(
                    "Vigil-photo-2026-12-30-0125.jpg",
                    "Vigil-photo-2026-12-30-0125.jpg",
                )
            ),
        )
    }

    @Test
    fun specOrderIsFrontPhotoToAudio() {
        val shuffled = listOf("audio", "back_video", "front_photo", "front_video", "back_photo")
        assertEquals(CAPTURE_SOURCES, shuffled.sortedBy(::evidenceOrderIndex))
        assertTrue(isIntruderEvent(CAPTURE_SOURCES))
        assertFalse(isIntruderEvent(listOf("owner_selected")))
        assertFalse(isIntruderEvent(emptyList()))
    }

    @Test
    fun chunkingSplitsGreedilyAndIsolatesOversized() {
        val items = listOf("a" to 6L, "b" to 6L, "c" to 6L, "huge" to 99L, "d" to 2L)
        val result = chunkBySize(items, maxBytes = 14L) { it.second }
        assertEquals(listOf("huge"), result.oversized.map { it.first })
        assertEquals(
            listOf(listOf("a", "b"), listOf("c", "d")),
            result.chunks.map { chunk -> chunk.map { it.first } },
        )
        assertTrue(result.chunks.all { chunk -> chunk.sumOf { it.second } <= 14L })
    }

    @Test
    fun chunkingKeepsOneEventTogetherWhenItFits() {
        val result = chunkBySize(listOf(1L, 2L, 3L, 4L, 5L), maxBytes = 17L) { it }
        assertEquals(1, result.chunks.size)
        assertEquals(5, result.chunks.single().size)
        assertTrue(result.oversized.isEmpty())
    }

    @Test
    fun mapsUrlExtractedOnlyWhenPresent() {
        assertEquals(
            "https://maps.google.com/?q=42.3,-83.1",
            mapsUrlFrom("آخر موقع معروف:\nhttps://maps.google.com/?q=42.3,-83.1\nالدقة: 10 متر"),
        )
        assertNull(mapsUrlFrom("مفيش موقع محفوظ على التليفون."))
        assertNull(mapsUrlFrom(""))
    }

    @Test
    fun humanSizesAreReadable() {
        assertEquals("512 B", humanSize(512))
        assertEquals("340 KB", humanSize(340L * 1024))
        assertEquals("1.2 MB", humanSize((1.2 * 1024 * 1024).toLong()))
    }
}
