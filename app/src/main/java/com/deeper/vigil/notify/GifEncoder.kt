package com.deeper.vigil.notify

import java.io.ByteArrayOutputStream

/**
 * Minimal GIF89a encoder for email previews. Mail clients strip <video>, but an
 * animated GIF plays inline in Gmail, so a few seconds of frames become the
 * in-email preview while the real video stays attached. Written by hand to
 * keep the app dependency-free; preview quality (256-color median-cut palette,
 * no dithering) is deliberately traded for a small file.
 *
 * Pure JVM (ARGB IntArrays in, bytes out) so it is unit-testable.
 */
object GifEncoder {

    /**
     * Encodes [frames] (each width*height ARGB pixels) as a looping GIF.
     * [delayCentiseconds] is the per-frame delay; 40 = 0.4s per frame.
     */
    fun encode(
        frames: List<IntArray>,
        width: Int,
        height: Int,
        delayCentiseconds: Int = 40,
    ): ByteArray {
        require(frames.isNotEmpty()) { "GIF needs at least one frame" }
        require(width > 0 && height > 0) { "GIF dimensions must be positive" }
        require(frames.all { it.size == width * height }) { "Frame size does not match dimensions" }
        require(delayCentiseconds in 2..65535) { "GIF frame delay out of range" }

        val palette = medianCutPalette(frames)
        val out = ByteArrayOutputStream()
        out.write("GIF89a".toByteArray(Charsets.US_ASCII))
        writeShort(out, width)
        writeShort(out, height)
        // Global color table present, 8-bit color resolution, 256 entries.
        out.write(0xF7)
        out.write(0) // background color index
        out.write(0) // pixel aspect ratio
        for (index in 0 until 256) {
            val color = palette.getOrElse(index) { 0 }
            out.write((color shr 16) and 0xFF)
            out.write((color shr 8) and 0xFF)
            out.write(color and 0xFF)
        }
        // NETSCAPE2.0 looping extension, loop count 0 = forever.
        out.write(0x21)
        out.write(0xFF)
        out.write(11)
        out.write("NETSCAPE2.0".toByteArray(Charsets.US_ASCII))
        out.write(3)
        out.write(1)
        writeShort(out, 0)
        out.write(0)

        // Nearest-palette lookup cached per 5-bit-per-channel quantized color:
        // a full 256-entry scan per pixel would be far too slow on a phone,
        // and 32k cache entries bound the scans while keeping colors close.
        val nearestCache = IntArray(1 shl 15) { -1 }
        for (frame in frames) {
            // Graphic Control Extension: frame delay, no transparency.
            out.write(0x21)
            out.write(0xF9)
            out.write(4)
            out.write(0)
            writeShort(out, delayCentiseconds)
            out.write(0)
            out.write(0)
            // Image descriptor, full-canvas frame, no local color table.
            out.write(0x2C)
            writeShort(out, 0)
            writeShort(out, 0)
            writeShort(out, width)
            writeShort(out, height)
            out.write(0)
            val indices = IntArray(frame.size) { pixel ->
                nearestIndex(palette, nearestCache, frame[pixel])
            }
            val compressed = lzwCompress(indices, minCodeSize = 8)
            out.write(8) // LZW minimum code size
            var offset = 0
            while (offset < compressed.size) {
                val chunk = minOf(255, compressed.size - offset)
                out.write(chunk)
                out.write(compressed, offset, chunk)
                offset += chunk
            }
            out.write(0) // block terminator
        }
        out.write(0x3B) // trailer
        return out.toByteArray()
    }

    private fun writeShort(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value shr 8) and 0xFF)
    }

    private fun nearestIndex(palette: IntArray, cache: IntArray, argb: Int): Int {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        val key = ((r shr 3) shl 10) or ((g shr 3) shl 5) or (b shr 3)
        val cached = cache[key]
        if (cached >= 0) return cached
        var best = 0
        var bestDistance = Int.MAX_VALUE
        for (index in palette.indices) {
            val color = palette[index]
            val dr = r - ((color shr 16) and 0xFF)
            val dg = g - ((color shr 8) and 0xFF)
            val db = b - (color and 0xFF)
            val distance = dr * dr + dg * dg + db * db
            if (distance < bestDistance) {
                bestDistance = distance
                best = index
                if (distance == 0) break
            }
        }
        cache[key] = best
        return best
    }

    /**
     * Median-cut palette over sampled pixels from all frames, so one global
     * table serves the whole animation and colors do not flicker per frame.
     */
    private fun medianCutPalette(frames: List<IntArray>, maxColors: Int = 256): IntArray {
        val samples = ArrayList<Int>()
        for (frame in frames) {
            var index = 0
            while (index < frame.size) {
                samples.add(frame[index] and 0xFFFFFF)
                index += 7 // sample stride: enough for a preview palette
            }
        }
        if (samples.isEmpty()) return intArrayOf(0)
        val boxes = mutableListOf(samples)
        while (boxes.size < maxColors) {
            var bestBox = -1
            var bestChannel = 0
            var bestRange = 0
            for (boxIndex in boxes.indices) {
                val box = boxes[boxIndex]
                if (box.size < 2) continue
                for (channel in 0..2) {
                    val shift = 16 - channel * 8
                    var low = 255
                    var high = 0
                    for (color in box) {
                        val value = (color shr shift) and 0xFF
                        if (value < low) low = value
                        if (value > high) high = value
                    }
                    if (high - low > bestRange) {
                        bestRange = high - low
                        bestBox = boxIndex
                        bestChannel = channel
                    }
                }
            }
            if (bestBox < 0 || bestRange == 0) break
            val shift = 16 - bestChannel * 8
            val sorted = boxes.removeAt(bestBox).sortedBy { (it shr shift) and 0xFF }
            val middle = sorted.size / 2
            boxes.add(ArrayList(sorted.subList(0, middle)))
            boxes.add(ArrayList(sorted.subList(middle, sorted.size)))
        }
        return IntArray(boxes.size) { boxIndex ->
            val box = boxes[boxIndex]
            var r = 0
            var g = 0
            var b = 0
            for (color in box) {
                r += (color shr 16) and 0xFF
                g += (color shr 8) and 0xFF
                b += color and 0xFF
            }
            val count = box.size.coerceAtLeast(1)
            ((r / count) shl 16) or ((g / count) shl 8) or (b / count)
        }
    }

    /**
     * GIF-variant LZW: variable code size starting at minCodeSize+1, clear
     * code resets the dictionary when it fills (4096 entries).
     */
    private fun lzwCompress(indices: IntArray, minCodeSize: Int): ByteArray {
        val clearCode = 1 shl minCodeSize
        val endCode = clearCode + 1
        val out = ByteArrayOutputStream()
        var bitBuffer = 0
        var bitCount = 0
        fun emit(code: Int, size: Int) {
            bitBuffer = bitBuffer or (code shl bitCount)
            bitCount += size
            while (bitCount >= 8) {
                out.write(bitBuffer and 0xFF)
                bitBuffer = bitBuffer ushr 8
                bitCount -= 8
            }
        }
        // Dictionary keyed by (prefix code, next index) packed into one Int.
        var table = HashMap<Int, Int>()
        var nextCode = endCode + 1
        var codeSize = minCodeSize + 1
        emit(clearCode, codeSize)
        var prefix = indices[0]
        for (position in 1 until indices.size) {
            val pixel = indices[position]
            val key = (prefix shl 8) or pixel
            val joined = table[key]
            if (joined != null) {
                prefix = joined
                continue
            }
            emit(prefix, codeSize)
            if (nextCode < 4096) {
                table[key] = nextCode
                nextCode++
                if (nextCode > (1 shl codeSize) && codeSize < 12) codeSize++
            } else {
                emit(clearCode, codeSize)
                table = HashMap()
                nextCode = endCode + 1
                codeSize = minCodeSize + 1
            }
            prefix = pixel
        }
        emit(prefix, codeSize)
        emit(endCode, codeSize)
        if (bitCount > 0) out.write(bitBuffer and 0xFF)
        return out.toByteArray()
    }
}
