package com.deeper.vigil.evidence

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Human-readable naming for evidence delivery. The owner reads these in email
 * and Telegram, so they carry an Arabic label and a formatted time — never the
 * raw epoch, record UUID, or English capture-step name the store uses inside.
 * Pure functions so the mapping is unit-testable.
 */

/** Capture steps in the order the intruder sequence records them. */
internal val CAPTURE_SOURCES = listOf(
    "front_photo",
    "back_photo",
    "front_video",
    "back_video",
    "audio",
)

internal fun isCaptureSource(source: String): Boolean =
    source.lowercase() in CAPTURE_SOURCES || source.lowercase() == "rear_photo" ||
        source.lowercase() == "rear_video"

/** True when the event looks like the failed-unlock capture sequence. */
internal fun isIntruderEvent(sources: Collection<String>): Boolean =
    sources.isNotEmpty() && sources.all(::isCaptureSource)

internal fun evidenceLabel(source: String, mediaType: EvidenceMediaType): String =
    when (source.lowercase()) {
        "front_photo" -> "صورة أمامية"
        "back_photo", "rear_photo" -> "صورة خلفية"
        "front_video" -> "فيديو أمامي — 10 ثواني"
        "back_video", "rear_video" -> "فيديو خلفي — 10 ثواني"
        "audio" -> "تسجيل صوتي — 10 ثواني"
        "owner_selected" -> when (mediaType) {
            EvidenceMediaType.VIDEO_MP4 -> "فيديو مختار"
            EvidenceMediaType.AUDIO_MP4, EvidenceMediaType.AUDIO_3GPP -> "تسجيل صوتي مختار"
            else -> "صورة مختارة"
        }
        // Unknown sources are never echoed raw; fall back to the media kind.
        else -> when (mediaType) {
            EvidenceMediaType.VIDEO_MP4 -> "فيديو"
            EvidenceMediaType.AUDIO_MP4, EvidenceMediaType.AUDIO_3GPP -> "تسجيل صوتي"
            else -> "صورة"
        }
    }

/** Short label for the sequence strip, without the duration suffix. */
internal fun evidenceShortLabel(source: String): String = when (source.lowercase()) {
    "front_photo" -> "صورة أمامية"
    "back_photo", "rear_photo" -> "صورة خلفية"
    "front_video" -> "فيديو أمامي"
    "back_video", "rear_video" -> "فيديو خلفي"
    "audio" -> "صوت"
    else -> "ملف"
}

internal fun evidenceSlug(source: String, mediaType: EvidenceMediaType): String =
    when (source.lowercase()) {
        "front_photo" -> "front-photo"
        "back_photo", "rear_photo" -> "back-photo"
        "front_video" -> "front-video"
        "back_video", "rear_video" -> "back-video"
        "audio" -> "audio"
        else -> when (mediaType) {
            EvidenceMediaType.VIDEO_MP4 -> "video"
            EvidenceMediaType.AUDIO_MP4, EvidenceMediaType.AUDIO_3GPP -> "audio"
            else -> "photo"
        }
    }

/** Spec order first (front photo … audio); anything else keeps capture time order. */
internal fun evidenceOrderIndex(source: String): Int {
    val normalized = when (source.lowercase()) {
        "rear_photo" -> "back_photo"
        "rear_video" -> "back_video"
        else -> source.lowercase()
    }
    val index = CAPTURE_SOURCES.indexOf(normalized)
    return if (index >= 0) index else CAPTURE_SOURCES.size
}

/** e.g. Vigil-front-video-2026-12-30-0125.mp4 */
internal fun evidenceFileName(
    source: String,
    mediaType: EvidenceMediaType,
    createdAtMillis: Long,
): String {
    val stamp = SimpleDateFormat("yyyy-MM-dd-HHmm", Locale.US).format(Date(createdAtMillis))
    return "Vigil-${evidenceSlug(source, mediaType)}-$stamp.${mediaType.extension}"
}

/**
 * Makes attachment names unique within one email: two generic photos taken in
 * the same minute would otherwise collide as Vigil-photo-…-0125.jpg twice.
 */
internal fun uniqueFileNames(names: List<String>): List<String> {
    val seen = mutableMapOf<String, Int>()
    return names.map { name ->
        val count = (seen[name] ?: 0) + 1
        seen[name] = count
        if (count == 1) {
            name
        } else {
            val dot = name.lastIndexOf('.')
            if (dot > 0) "${name.substring(0, dot)}-$count${name.substring(dot)}" else "$name-$count"
        }
    }
}

internal fun humanSize(bytes: Long): String = when {
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> "${(bytes / 1024.0).let { "%.0f".format(Locale.US, it) }} KB"
    else -> "${"%.1f".format(Locale.US, bytes / (1024.0 * 1024.0))} MB"
}

private val MAPS_URL_REGEX = Regex("https?://\\S+")

/** Extracts a Google Maps link from a record location blob, if one is there. */
internal fun mapsUrlFrom(location: String): String? =
    MAPS_URL_REGEX.findAll(location)
        .map { it.value.trimEnd('.', '،', ')', ']') }
        .firstOrNull { it.contains("maps") || it.contains("goo.gl") }

/**
 * Greedy size chunking for one grouped email: items stay in order, each chunk
 * holds as many as fit under [maxBytes] (attachments + previews). An item
 * larger than the cap on its own is returned separately in [Chunking.oversized]
 * so it can fail permanently without blocking the rest of the event.
 */
internal data class Chunking<T>(val chunks: List<List<T>>, val oversized: List<T>)

internal fun <T> chunkBySize(
    items: List<T>,
    maxBytes: Long,
    sizeOf: (T) -> Long,
): Chunking<T> {
    val chunks = mutableListOf<List<T>>()
    val oversized = mutableListOf<T>()
    var current = mutableListOf<T>()
    var currentBytes = 0L
    for (item in items) {
        val size = sizeOf(item)
        if (size > maxBytes) {
            oversized.add(item)
            continue
        }
        if (current.isNotEmpty() && currentBytes + size > maxBytes) {
            chunks.add(current)
            current = mutableListOf()
            currentBytes = 0L
        }
        current.add(item)
        currentBytes += size
    }
    if (current.isNotEmpty()) chunks.add(current)
    return Chunking(chunks, oversized)
}
