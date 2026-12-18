package com.enoogo.materialrecorder.v2.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Align the viewport to small overlapping margins so tiny movements reuse the same result. */
internal data class SampleRegion(val startMs: Long, val endMs: Long, val columns: Int) {
    companion object {
        fun forWindow(start: Long, span: Long, duration: Long, width: Int = 1024): SampleRegion? {
            if (span <= 0 || width <= 0) return null
            val step = java.lang.Long.highestOneBit(span / 8).coerceAtLeast(1)
            val left = start / step * step
            val right = minOf(duration, (start + span + step - 1) / step * step)
            return SampleRegion(left, right, width.coerceAtMost(4096))
        }
    }
}

/** One signed min/max pair per bin per channel. A one-frame bin is an individual PCM sample. */
internal class WaveformSamples(val region: SampleRegion, val rate: Int, val channels: Int) {
    init {
        require(rate in 1..384000 && channels in 1..8)
        require(region.endMs > region.startMs && region.columns > 0)
    }

    private val start = region.startMs * rate / 1000
    val endFrame = (region.endMs * rate + 999) / 1000
    // Anchor bins to the file, not to the finger. Nearby views share exactly the same extrema.
    val stride = Integer.highestOneBit(((endFrame - start) / region.columns)
        .coerceIn(1, Int.MAX_VALUE.toLong()).toInt())
    val firstFrame = start / stride * stride
    val bins = ((endFrame - firstFrame + stride - 1) / stride).toInt()
    val low = Array(channels) { ShortArray(bins) { Short.MAX_VALUE } }
    val high = Array(channels) { ShortArray(bins) { Short.MIN_VALUE } }

    fun frame(bin: Int) = minOf(endFrame, firstFrame + bin.toLong() * stride)
    fun hasData() = low[0].indices.any { low[0][it] <= high[0][it] }

    private var scratch = ShortArray(0)
    fun append(buffer: ByteBuffer, timeUs: Long) {
        val data = buffer.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val offset = Math.round(timeUs * rate / 1_000_000.0)
        val count = data.remaining() / channels
        val begin = maxOf(offset, firstFrame)
        val end = minOf(offset + count, endFrame)
        if (begin >= end) return
        val size = ((end - begin) * channels).toInt()
        if (scratch.size < size) scratch = ShortArray(size)
        data.position(((begin - offset) * channels).toInt())
        data.get(scratch, 0, size)
        addFrames(scratch, begin, size / channels)
    }

    /** Reduce a whole run at a time. Avoid a division and nested channel loop per PCM value. */
    fun addFrames(values: ShortArray, offset: Long, count: Int, from: Int = 0) {
        var frame = offset
        val end = minOf(offset + count, endFrame)
        while (frame < end) {
            val bin = ((frame - firstFrame) / stride).toInt()
            val next = minOf(end, frame(bin + 1))
            val base = from + ((frame - offset) * channels).toInt()
            val limit = from + ((next - offset) * channels).toInt()
            for (c in 0 until channels) {
                var i = base + c
                var min = low[c][bin]
                var max = high[c][bin]
                while (i < limit) {
                    val sample = values[i]
                    if (sample < min) min = sample
                    if (sample > max) max = sample
                    i += channels
                }
                low[c][bin] = min
                high[c][bin] = max
            }
            frame = next
        }
    }

    fun copyBins(source: WaveformSamples, src: Int, dst: Int, count: Int) {
        for (c in 0 until channels) {
            source.low[c].copyInto(low[c], dst, src, src + count)
            source.high[c].copyInto(high[c], dst, src, src + count)
        }
    }

    /** Spread sparse codec bursts over their preview interval only. Unread bins in
     * the exact pass remain empty until they have real samples. */
    fun fillPreviewIntervals(intervalUs: Long) {
        val group = ((intervalUs * rate / 1_000_000 + stride - 1) / stride).toInt().coerceAtLeast(1)
        for (c in 0 until channels) {
            for (i in 0 until bins step group) {
                val end = minOf(i + group, bins)
                var min = Short.MAX_VALUE
                var max = Short.MIN_VALUE
                for (j in i until end) {
                    min = minOf(min, low[c][j])
                    max = maxOf(max, high[c][j])
                }
                for (j in i until end) {
                    if (low[c][j] > high[c][j]) {
                        low[c][j] = min
                        high[c][j] = max
                    }
                }
            }
        }
    }

    fun snapshot() = WaveformSamples(region, rate, channels).also { it.copyBins(this, 0, 0, bins) }
}

/** Stable jitter within each stratum avoids repeatedly hitting the same phase of a tone. */
internal fun sampleOffset(index: Long, room: Long): Long {
    val hash = (index xor (index ushr 32)).toInt() * -1640531527
    return ((hash xor (hash ushr 16)).toLong() and 0x7fffffffL) * room / 0x80000000L
}
