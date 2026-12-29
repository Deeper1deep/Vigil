package com.deeper.vigil.notify

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EvidenceEmailTemplateTest {

    private fun card(mapsUrl: String? = "https://maps.google.com/?q=42.3,-83.1") =
        EvidenceEmailCard(
            badge = "محاولتين فتح غلط",
            intruder = true,
            title = "أدلة محاولة فتح",
            items = listOf(
                EvidenceEmailItem(
                    label = "صورة أمامية",
                    fileName = "Vigil-front-photo-2026-12-30-0125.jpg",
                    sizeLabel = "340 KB",
                    previewCid = "vigil-preview-1-1",
                ),
                EvidenceEmailItem(
                    label = "فيديو أمامي — 10 ثواني",
                    fileName = "Vigil-front-video-2026-12-30-0125.mp4",
                    sizeLabel = "1.2 MB",
                    previewCid = "vigil-preview-1-2",
                    previewAnimated = true,
                ),
                EvidenceEmailItem(
                    label = "تسجيل صوتي — 10 ثواني",
                    fileName = "Vigil-audio-2026-12-30-0125.m4a",
                    sizeLabel = "90 KB",
                    isAudio = true,
                    note = "تسجيل صوتي — 10 ثواني، الملف في المرفق تحت",
                ),
            ),
            sequence = listOf(
                EvidenceSequenceStep("صورة أمامية", present = true),
                EvidenceSequenceStep("صورة خلفية", present = true),
                EvidenceSequenceStep("فيديو أمامي", present = true),
                EvidenceSequenceStep("فيديو خلفي", present = false),
                EvidenceSequenceStep("صوت", present = true),
            ),
            atMillis = 1798593900000L,
            device = "SM-A356E",
            mapsUrl = mapsUrl,
        )

    @Test
    fun htmlShowsInlinePreviewsArabicLabelsAndLogo() {
        val html = EmailTemplate.evidenceHtml(card())
        assertTrue(html.contains("cid:${EmailTemplate.LOGO_CID}"))
        assertTrue(html.contains("cid:vigil-preview-1-1"))
        assertTrue(html.contains("cid:vigil-preview-1-2"))
        assertTrue(html.contains("محاولتين فتح غلط"))
        assertTrue(html.contains("أدلة محاولة فتح"))
        assertTrue(html.contains("صورة أمامية"))
        assertTrue(html.contains("فيديو أمامي — 10 ثواني"))
        assertTrue(html.contains("معاينة متحركة"))
        assertTrue(html.contains("Vigil-front-video-2026-12-30-0125.mp4"))
        assertTrue(html.contains("افتح في الخرائط"))
        assertTrue(html.contains("href=\"https://maps.google.com/?q=42.3,-83.1\""))
    }

    @Test
    fun htmlHasNoRawEpochUuidOrEnglishSource() {
        val html = EmailTemplate.evidenceHtml(card())
        assertFalse(html.contains("1798593900000"))
        assertFalse(html.contains("front_video"))
        assertFalse(html.contains("Unavailable"))
    }

    @Test
    fun locationRowOmittedWhenUnavailable() {
        val html = EmailTemplate.evidenceHtml(card(mapsUrl = null))
        assertFalse(html.contains("افتح في الخرائط"))
        assertFalse(html.contains("الموقع"))
    }

    @Test
    fun subjectCountsFilesAndParts() {
        assertTrue(
            EmailTemplate.evidenceSubject("أدلة محاولة فتح", 5)
                .contains("تنبيه Vigil: أدلة محاولة فتح — 5 ملفات")
        )
        assertTrue(
            EmailTemplate.evidenceSubject("أدلة محاولة فتح", 5, part = 1, parts = 2)
                .contains("جزء 1 من 2")
        )
        assertFalse(EmailTemplate.evidenceSubject("أدلة محاولة فتح", 5).contains("جزء"))
    }

    @Test
    fun plainTextListsItemsWithoutRawMetadata() {
        val plain = EmailTemplate.evidencePlainText(card())
        assertTrue(plain.contains("صورة أمامية"))
        assertTrue(plain.contains("Vigil-audio-2026-12-30-0125.m4a"))
        assertTrue(plain.contains("الجهاز: SM-A356E"))
        assertTrue(plain.contains("https://maps.google.com/?q=42.3,-83.1"))
        assertFalse(plain.contains("1798593900000"))
        assertFalse(plain.contains("front_photo"))
    }
}
