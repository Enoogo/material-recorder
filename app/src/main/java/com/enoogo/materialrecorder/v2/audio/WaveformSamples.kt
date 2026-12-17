package com.enoogo.materialrecorder.v2.audio

import android.media.AudioFormat
import android.media.MediaFormat
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ceil

/** Overlap neighbouring windows so small changes in the playhead reuse the same PCM. */
internal data class SampleRegion(val startMs: Long, val endMs: Long, val exact: Boolean) {
    companion object {
        fun forWindow(start: Long, span: Long, duration: Long): SampleRegion? {
            if (span !in 1..60_000) return null
            val step = when {
                span <= 500 -> 500L
                span <= 4_000 -> 4_000L
                span <= 16_000 -> 16_000L
                else -> 60_000L
            }
            val left = start / step * step
            return SampleRegion(left, minOf(duration, left + 2 * step), step == 500L)
        }
    }
}

/** One signed min/max pair per bin and channel. At full resolution each bin is one PCM sample. */
internal class WaveformSamples(val region: SampleRegion, val rate: Int, val channels: Int) {
    val firstFrame = region.startMs * rate / 1000
    private val frames = (region.endMs * rate / 1000 - firstFrame).toInt()
    val stride = if (region.exact) 1 else ceil(frames / 65536.0).toInt().coerceAtLeast(1)
    val bins = (frames + stride - 1) / stride
    val low = Array(channels) { ShortArray(bins) { Short.MAX_VALUE } }
    val high = Array(channels) { ShortArray(bins) { Short.MIN_VALUE } }

    fun append(buffer: ByteBuffer, timeUs: Long) {
        val data = buffer.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val offset = Math.round(timeUs * rate / 1_000_000.0) - firstFrame
        val from = maxOf(0L, -offset)
        val until = minOf(data.remaining().toLong() / channels, frames - offset)
        if (from >= until) return
        data.position(from.toInt() * channels)
        for (frame in (from + offset).toInt() until (until + offset).toInt()) {
            val bin = frame / stride
            for (c in 0 until channels) {
                val sample = data.get()
                if (sample < low[c][bin]) low[c][bin] = sample
                if (sample > high[c][bin]) high[c][bin] = sample
            }
        }
    }
}

internal suspend fun loadSamples(path: String, region: SampleRegion): WaveformSamples {
    var samples: WaveformSamples? = null
    readPcm(path, region.startMs..region.endMs, object : PcmSink {
        override fun configure(format: MediaFormat) {
            require(!format.containsKey(MediaFormat.KEY_PCM_ENCODING) ||
                format.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_16BIT)
            val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            require(rate in 1..384000 && channels in 1..8)
            if (samples?.rate != rate || samples?.channels != channels) {
                samples = WaveformSamples(region, rate, channels)
            }
        }

        override fun write(data: ByteBuffer, timeUs: Long) {
            checkNotNull(samples).append(data, timeUs)
        }
    })
    return checkNotNull(samples).also { data ->
        check((0 until data.bins).any { data.low[0][it] <= data.high[0][it] })
    }
}
