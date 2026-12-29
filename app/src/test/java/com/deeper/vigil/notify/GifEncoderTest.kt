package com.deeper.vigil.notify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GifEncoderTest {

    private fun frame(width: Int, height: Int, seed: Int): IntArray =
        IntArray(width * height) { index ->
            val x = index % width
            val y = index / width
            val r = (x * 8 + seed * 40) % 256
            val g = (y * 10) % 256
            val b = ((x + y) * 4) % 256
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }

    @Test
    fun encodesValidLoopingGif89a() {
        val gif = GifEncoder.encode(
            frames = listOf(frame(32, 24, 0), frame(32, 24, 1), frame(32, 24, 2)),
            width = 32,
            height = 24,
            delayCentiseconds = 50,
        )
        assertEquals("GIF89a", String(gif.copyOfRange(0, 6), Charsets.US_ASCII))
        // Logical screen descriptor: width/height little-endian.
        assertEquals(32, gif[6].toInt() and 0xFF)
        assertEquals(24, gif[8].toInt() and 0xFF)
        assertEquals(0x3B, gif.last().toInt() and 0xFF) // trailer
        val asText = String(gif, Charsets.ISO_8859_1)
        assertTrue(asText.contains("NETSCAPE2.0")) // looping extension
        // Graphic Control Extension with 50cs delay (0x32 0x00 little-endian).
        assertTrue(
            gif.indices.any { index ->
                index + 5 < gif.size &&
                    gif[index] == 0x21.toByte() && gif[index + 1] == 0xF9.toByte() &&
                    gif[index + 4] == 50.toByte() && gif[index + 5] == 0.toByte()
            }
        )
    }

    @Test
    fun singleSolidFrameStaysSmall() {
        val gif = GifEncoder.encode(
            frames = listOf(IntArray(64 * 64) { 0xFF204060.toInt() }),
            width = 64,
            height = 64,
        )
        assertEquals("GIF89a", String(gif.copyOfRange(0, 6), Charsets.US_ASCII))
        assertTrue("solid frame should compress well, was ${gif.size}", gif.size < 2_000)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsMismatchedFrameSize() {
        GifEncoder.encode(listOf(IntArray(10)), width = 32, height = 24)
    }
}
