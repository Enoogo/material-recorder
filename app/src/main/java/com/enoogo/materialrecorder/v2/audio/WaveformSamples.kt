package com.enoogo.materialrecorder.v2.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Align the viewport to small overlapping margins so tiny movements reuse the same result. */
internal data class SampleRegion(val startMs: Long, val endMs: Long, val columns: Int) {
    companion object {
        // The first image spans the whole viewport and uses at most 127 WAV reads.
        const val OVERVIEW_COLUMNS = 64

        fun forWindow(start: Long, span: Long, duration: Long, width: Int = 1024): SampleRegion? {
            if (span <= 0 || width <= 0) return null
            val step = java.lang.Long.highestOneBit(span / 8).coerceAtLeast(1)
            val left = start / step * step
            val right = minOf(duration, (start + span + step - 1) / step * step)
            return SampleRegion(left, right, width.coerceAtMost(4096))
        }
    }
}

/** Interlace expensive packet seeks. Start with widely spaced columns on the exact
 * same pixel grid, including both edges. Subsequent work skips the points already read. */
internal class PointSchedule(
    val columns: Int, private val overview: Boolean, private val known: WaveformSamples?,
) {
    private val step = (columns + 31) / 32
    fun wants(column: Int): Boolean = when {
        overview -> column % step == 0 || column == columns - 1
        known == null -> true
        else -> known.low[0][column] > known.high[0][column]
    }
}

/** One signed min/max pair per bin per channel. A one-frame bin is an individual PCM sample. */
internal class WaveformSamples(
    val region: SampleRegion, val rate: Int, val channels: Int, val single: Boolean = false,
    val partialPoints: Boolean = false,
) {
    init {
        require(rate in 1..384000 && channels in 1..8)
        require(region.endMs > region.startMs && region.columns > 0)
    }

    private val start = region.startMs * rate / 1000
    val endFrame = (region.endMs * rate + 999) / 1000
    // Anchor bins to the file, not to the finger. Nearby views share exactly the same extrema.
    // Preserve time order when several samples share a pixel. This bounds the polyline
    // to four vertices per column while keeping the transition to individual samples smooth.
    val stride = if (single || endFrame - start <= 4L * region.columns) 1 else
        Integer.highestOneBit(((endFrame - start) / region.columns).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
    val firstFrame = if (single) (region.startMs * rate + 999) / 1000 else start / stride * stride
    val bins = if (single) minOf(region.columns.toLong(), endFrame - firstFrame).toInt()
        else ((endFrame - firstFrame + stride - 1) / stride).toInt()
    val framesPerBin: Double = if (single) (endFrame - firstFrame).toDouble() / bins else stride.toDouble()
    val low = Array(channels) { ShortArray(bins) { Short.MAX_VALUE } }
    val high = Array(channels) { ShortArray(bins) { Short.MIN_VALUE } }

    // Integer division from the absolute origin avoids accumulating rounding error on long files.
    fun frame(bin: Int) = if (single) firstFrame + (endFrame - firstFrame) * bin / bins
        else minOf(endFrame, firstFrame + bin.toLong() * stride)
    fun hasData() = low[0].indices.any { low[0][it] <= high[0][it] }

    private var scratch = ShortArray(0)
    fun append(buffer: ByteBuffer, timeUs: Long) {
        val data = buffer.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val offset = Math.round(timeUs * rate / 1_000_000.0)
        val count = data.remaining() / channels
        val begin = maxOf(offset, firstFrame)
        val end = minOf(offset + count, endFrame)
        if (begin >= end) return
        if (single) {
            // The codec outputs complete packets. Keep just one frame per requested column.
            val length = endFrame - firstFrame
            var i = (((begin - firstFrame) * bins + length - 1) / length).toInt()
            while (i < bins) {
                val index = frame(i)
                if (index >= end) break
                val base = ((index - offset) * channels).toInt()
                if (low[0][i] > high[0][i]) {
                    for (channel in 0 until channels) {
                        val value = data.get(base + channel)
                        low[channel][i] = value
                        high[channel][i] = value
                    }
                }
                i++
            }
            return
        }
        val size = ((end - begin) * channels).toInt()
        if (scratch.size < size) scratch = ShortArray(size)
        data.position(((begin - offset) * channels).toInt())
        data.get(scratch, 0, size)
        addFrames(scratch, begin, size / channels)
    }

    /** Feed one authentic decoded block, trimming guard frames at viewport boundaries. */
    fun addPacket(values: ShortArray, offset: Long, known: PointSchedule? = null) {
        val begin = maxOf(offset, firstFrame)
        val end = minOf(offset + values.size / channels, endFrame)
        if (begin >= end) return
        if (!single) {
            addFrames(values, begin, (end - begin).toInt(), ((begin - offset) * channels).toInt())
            return
        }
        val length = endFrame - firstFrame
        var i = (((begin - firstFrame) * bins + length - 1) / length).toInt()
        while (i < bins && frame(i) < end) {
            if (low[0][i] > high[0][i] && (known == null || known.wants(i))) {
                val base = ((frame(i) - offset) * channels).toInt()
                for (c in 0 until channels) {
                    low[c][i] = values[base + c]
                    high[c][i] = values[base + c]
                }
            }
            i++
        }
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

    /** Bridge the spaces between actual codec timestamps, which need not lie on an
     * interval boundary. Never apply estimates to the exact pass or across failed seeks. */
    fun fillPreviewIntervals(intervalUs: Long) {
        val spacing = ((intervalUs * rate / 1_000_000 + stride - 1) / stride).toInt().coerceAtLeast(1)
        for (c in 0 until channels) {
            val lo = low[c]
            val hi = high[c]
            var left = -1
            for (right in lo.indices) {
                if (lo[right] > hi[right]) continue
                if (left < 0) {
                    val start = maxOf(0, right - spacing * 2)
                    lo.fill(lo[right], start, right)
                    hi.fill(hi[right], start, right)
                } else if (right - left <= spacing * 2 + 1) {
                    val gap = right - left
                    for (j in 1 until gap) {
                        lo[left + j] = (lo[left] + (lo[right] - lo[left]) * j / gap).toShort()
                        hi[left + j] = (hi[left] + (hi[right] - hi[left]) * j / gap).toShort()
                    }
                }
                left = right
            }
            if (left >= 0) {
                val end = minOf(bins, left + 1 + spacing * 2)
                lo.fill(lo[left], left + 1, end)
                hi.fill(hi[left], left + 1, end)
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
