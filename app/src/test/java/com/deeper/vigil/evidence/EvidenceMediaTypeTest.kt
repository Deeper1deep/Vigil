package com.deeper.vigil.evidence

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EvidenceMediaTypeTest {

    @Test
    fun acceptsSupportedImageTypes() {
        assertEquals(EvidenceMediaType.IMAGE_JPEG, EvidenceMediaType.fromMimeType("image/jpeg"))
        assertEquals(EvidenceMediaType.IMAGE_PNG, EvidenceMediaType.fromMimeType("image/png"))
        assertEquals(EvidenceMediaType.IMAGE_WEBP, EvidenceMediaType.fromMimeType("image/webp"))
    }

    @Test
    fun acceptsSupportedVideoAndAudioTypes() {
        assertEquals(EvidenceMediaType.VIDEO_MP4, EvidenceMediaType.fromMimeType("video/mp4"))
        assertEquals(EvidenceMediaType.AUDIO_MP4, EvidenceMediaType.fromMimeType("audio/mp4"))
        assertEquals(EvidenceMediaType.AUDIO_3GPP, EvidenceMediaType.fromMimeType("audio/3gpp"))
    }

    @Test
    fun normalizesCaseAndMimeParameters() {
        assertEquals(
            EvidenceMediaType.IMAGE_JPEG,
            EvidenceMediaType.fromMimeType(" IMAGE/JPEG; charset=binary "),
        )
    }

    @Test
    fun rejectsUnsupportedAndMissingMimeTypes() {
        assertNull(EvidenceMediaType.fromMimeType("application/pdf"))
        assertNull(EvidenceMediaType.fromMimeType("image/gif"))
        assertNull(EvidenceMediaType.fromMimeType(null))
        assertNull(EvidenceMediaType.fromMimeType(""))
    }
}
