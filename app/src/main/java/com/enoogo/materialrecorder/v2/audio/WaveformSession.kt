package com.enoogo.materialrecorder.v2.audio

import android.media.AudioFormat
import android.media.MediaFormat
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Owned by a single visible recording. No waveform is written to disk or kept by the service. */
internal class WaveformSession(private val path: String) {
    private val lock = Mutex()
    private val wav by lazy { RandomAccessFile(path, "r").use { WavPcm.parse(it) } }
    private data class Entry(val data: WaveformSamples, val exact: Boolean, val completed: Int)
    private val cache = LinkedHashMap<SampleRegion, Entry>(32, .75f, true)

    private fun remember(key: SampleRegion, data: WaveformSamples, exact: Boolean, completed: Int = 0) {
        cache[key] = Entry(data, exact, completed)
        var bytes = cache.values.sumOf { it.data.bins * it.data.channels * 4 }
        while (bytes > 4 * 1024 * 1024 || cache.size > 32) {
            val old = cache.remove(cache.keys.first())!!.data
            bytes -= old.bins * old.channels * 4
        }
    }

    suspend fun load(
        region: SampleRegion, precise: Boolean, progress: (WaveformSamples) -> Unit = {},
    ): WaveformSamples = lock.withLock {
        val previous = cache[region]
        if (previous != null && (previous.exact || !precise)) return previous.data

        val source = wav
        val preview = previous?.data
        var lastUpdate = System.nanoTime()
        fun publish(data: WaveformSamples, frame: Long) {
            if (preview == null || System.nanoTime() - lastUpdate < 125_000_000L) return
            lastUpdate = System.nanoTime()
            val copy = data.snapshot()
            // Preserve the preview in unread bins while replacing fully scanned peaks.
            val first = ((frame - data.firstFrame) / data.stride).toInt().coerceIn(0, data.bins)
            if (preview.stride == data.stride && preview.channels == data.channels &&
                preview.bins == data.bins) {
                copy.copyBins(preview, first, first, data.bins - first)
            }
            remember(region, copy, exact = false, completed = first)
            progress(copy)
        }

        val data: WaveformSamples
        val exact: Boolean
        if (source != null) {
            data = WaveformSamples(region, source.rate, source.channels)
            exact = precise || data.stride <= 256
            reusePeaks(data)
            RandomAccessFile(path, "r").use { file ->
                if (!exact) {
                    source.preview(file, data)
                } else {
                    var i = 0
                    while (i < data.bins) {
                        if (data.low[0][i] <= data.high[0][i]) {
                            i++
                            continue
                        }
                        val start = i
                        while (i < data.bins && data.low[0][i] > data.high[0][i]) i++
                        source.exact(file, data, data.frame(start), data.frame(i)) { publish(data, it) }
                    }
                }
            }
        } else {
            // Seek at codec packet granularity. Keep the same signed bins as the exact pass.
            val stepUs = (region.endMs - region.startMs) * 1000 / minOf(128, region.columns)
            exact = precise || stepUs < 80_000
            data = decode(region, if (exact) 0 else stepUs, previous, ::publish)
            if (!exact) data.fillPreviewIntervals(stepUs)
        }
        check(data.hasData()) { "No PCM in requested interval" }
        remember(region, data, exact)
        data
    }

    private fun reusePeaks(out: WaveformSamples) {
        for ((data, exact, completed) in cache.values) {
            val last = if (exact) data.endFrame else data.frame(completed)
            if (data.stride != out.stride || last <= out.firstFrame ||
                data.firstFrame >= out.endFrame) continue
            val start = maxOf(out.firstFrame, data.firstFrame)
            val end = minOf(out.endFrame, last)
            // A clipped final bin is not a complete peak for a larger adjacent viewport.
            val count = ((end - start) / out.stride).toInt()
            out.copyBins(data, ((start - data.firstFrame) / out.stride).toInt(),
                ((start - out.firstFrame) / out.stride).toInt(), count)
        }
    }

    private suspend fun decode(
        region: SampleRegion, stepUs: Long, previous: Entry?, progress: (WaveformSamples, Long) -> Unit,
    ): WaveformSamples {
        var samples: WaveformSamples? = null
        val resumeMs = previous?.let { it.data.frame(it.completed) * 1000 / it.data.rate } ?: 0
        val startMs = resumeMs.coerceIn(region.startMs, region.endMs - 1)
        readPcm(path, startMs..region.endMs, object : PcmSink {
            override fun configure(format: MediaFormat) {
                require(!format.containsKey(MediaFormat.KEY_PCM_ENCODING) ||
                    format.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_16BIT)
                val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                if (samples?.rate != rate || samples?.channels != channels) {
                    val out = WaveformSamples(region, rate, channels)
                    if (previous != null && previous.completed > 0 &&
                        previous.data.rate == rate && previous.data.channels == channels) {
                        out.copyBins(previous.data, 0, 0, previous.completed)
                    }
                    samples = out
                }
            }

            override fun write(data: ByteBuffer, timeUs: Long) {
                val target = checkNotNull(samples)
                target.append(data, timeUs)
                if (stepUs == 0L) progress(target, timeUs * target.rate / 1_000_000)
            }
        }, stepUs)
        return checkNotNull(samples)
    }
}
