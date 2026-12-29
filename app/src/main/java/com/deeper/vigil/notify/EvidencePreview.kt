package com.deeper.vigil.notify

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.os.Build
import com.deeper.vigil.evidence.EvidenceMediaType
import java.io.ByteArrayOutputStream
import java.io.File

/** Inline preview bytes for one evidence item; [animated] marks a GIF. */
data class EvidencePreviewImage(
    val bytes: ByteArray,
    val mimeType: String,
    val extension: String,
    val animated: Boolean,
) {
    // ByteArray in a data class: keep equals/hashCode honest.
    override fun equals(other: Any?): Boolean =
        other is EvidencePreviewImage && mimeType == other.mimeType &&
            animated == other.animated && bytes.contentEquals(other.bytes)

    override fun hashCode(): Int =
        31 * (31 * bytes.contentHashCode() + mimeType.hashCode()) + animated.hashCode()
}

/**
 * Builds the in-email previews. Everything here is best-effort: any failure
 * returns null and the email still goes out with the attachment, because a
 * missing preview must never block evidence delivery.
 */
object EvidencePreview {

    private const val PHOTO_MAX_WIDTH = 720
    private const val GIF_MAX_WIDTH = 480
    private const val GIF_FRAMES = 6
    private const val GIF_WINDOW_MS = 3_000L
    private const val MAX_GIF_BYTES = 800 * 1024

    fun forMedia(file: File, mediaType: EvidenceMediaType): EvidencePreviewImage? =
        runCatching {
            when (mediaType) {
                EvidenceMediaType.IMAGE_JPEG,
                EvidenceMediaType.IMAGE_PNG,
                EvidenceMediaType.IMAGE_WEBP,
                -> photoPreview(file)
                EvidenceMediaType.VIDEO_MP4 -> videoPreview(file)
                else -> null // audio gets a styled section, no preview image
            }
        }.getOrNull()

    /** Duration in whole seconds for audio/video sections, when readable. */
    fun durationSeconds(file: File): Long? = runCatching {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.let { (it + 500) / 1000 }
        } finally {
            releaseRetriever(retriever)
        }
    }.getOrNull()

    private fun photoPreview(file: File): EvidencePreviewImage? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= PHOTO_MAX_WIDTH) sample *= 2
        val decoded = BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply { inSampleSize = sample },
        ) ?: return null
        // Camera JPEGs often carry rotation only in EXIF; Gmail honors it for
        // the attachment, so the inline preview must apply it too or it can
        // appear sideways next to a correct attachment.
        val upright = applyExifRotation(file, decoded)
        return try {
            val scaled = scaleToWidth(upright, PHOTO_MAX_WIDTH)
            try {
                jpegPreview(scaled)
            } finally {
                if (scaled !== upright) scaled.recycle()
            }
        } finally {
            upright.recycle()
            if (upright !== decoded) decoded.recycle()
        }
    }

    private fun videoPreview(file: File): EvidencePreviewImage? {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            val durationMs = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: GIF_WINDOW_MS
            val windowMs = minOf(GIF_WINDOW_MS, durationMs.coerceAtLeast(1L))
            val frames = mutableListOf<Bitmap>()
            try {
                for (index in 0 until GIF_FRAMES) {
                    val atUs = windowMs * 1000L * index / GIF_FRAMES
                    val frame = retriever.getFrameAtTime(
                        atUs,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    ) ?: continue
                    frames.add(scaleToWidth(frame, GIF_MAX_WIDTH).also {
                        if (it !== frame) frame.recycle()
                    })
                }
                if (frames.isEmpty()) return null
                // Gmail strips <video>; a looping GIF is the inline preview,
                // the full video stays attached at original quality.
                val gif = runCatching {
                    val width = frames.first().width
                    val height = frames.first().height
                    val pixels = frames.map { bitmap ->
                        IntArray(width * height).also { array ->
                            // Frames can differ by a pixel after scaling; crop
                            // or pad to the first frame's size for the encoder.
                            val copyWidth = minOf(width, bitmap.width)
                            val copyHeight = minOf(height, bitmap.height)
                            for (y in 0 until copyHeight) {
                                bitmap.getPixels(array, y * width, width, 0, y, copyWidth, 1)
                            }
                        }
                    }
                    // ~2 frames/sec across the 3-second window.
                    GifEncoder.encode(pixels, width, height, delayCentiseconds = 50)
                }.getOrNull()
                if (gif != null && gif.size <= MAX_GIF_BYTES) {
                    return EvidencePreviewImage(gif, "image/gif", "gif", animated = true)
                }
                // GIF failed or grew too large: a poster frame still beats
                // a bare attachment chip.
                return jpegPreview(frames.first())
            } finally {
                frames.forEach { it.recycle() }
            }
        } finally {
            releaseRetriever(retriever)
        }
    }

    private fun releaseRetriever(retriever: MediaMetadataRetriever) {
        // release() exists only on API 29+; older versions free it via GC.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { retriever.release() }
        }
    }

    private fun applyExifRotation(file: File, bitmap: Bitmap): Bitmap {
        val degrees = runCatching {
            when (ExifInterface(file.absolutePath)
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        }.getOrDefault(0f)
        if (degrees == 0f) return bitmap
        val matrix = Matrix().apply { postRotate(degrees) }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun scaleToWidth(bitmap: Bitmap, maxWidth: Int): Bitmap {
        if (bitmap.width <= maxWidth) return bitmap
        val height = (bitmap.height.toLong() * maxWidth / bitmap.width)
            .toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, maxWidth, height, true)
    }

    private fun jpegPreview(bitmap: Bitmap): EvidencePreviewImage {
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 80, out)
        return EvidencePreviewImage(out.toByteArray(), "image/jpeg", "jpg", animated = false)
    }
}
