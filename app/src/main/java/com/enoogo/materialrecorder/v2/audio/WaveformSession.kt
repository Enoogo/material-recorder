package com.enoogo.materialrecorder.v2.audio

import android.media.AudioFormat
import android.media.MediaFormat
import com.enoogo.materialrecorder.v2.data.model.WaveformMode
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Owned by a single visible recording. No waveform is written to disk or kept by the service. */
internal class WaveformSession(
    private val path: String, private val mode: WaveformMode = WaveformMode.CLASSIC,
    private val stats: WaveformStats? = null,
) {
    private var aac: AacWaveformDecoder? = null
    private var usePlatform = stats?.platformOnly == true

    suspend fun close() = withContext(NonCancellable + Dispatchers.IO) {
        lock.withLock {
            cache.clear()
            aac?.close()
            aac = null
        }
    }
    private val lock = Mutex()
    private val wav by lazy { RandomAccessFile(path, "r").use { WavPcm.parse(it) } }
    fun canPrefetch() = mode != WaveformMode.SINGLE && try {
        wav != null
    } catch (_: SecurityException) {
        false
    } catch (_: java.io.IOException) {
        false
    }

    /** Only the indexed reader can reuse these probes when filling in the next level. */
    fun intermediate(region: SampleRegion): SampleRegion? =
        if (aac != null && mode != WaveformMode.SINGLE && region.columns > 512 &&
            region.endMs - region.startMs > LONG_PREVIEW_MS) region.copy(columns = 128) else null
    private data class Entry(
        val data: WaveformSamples, val exact: Boolean,
        val completed: Int, val partial: WaveformSamples?,
    ) {
        val bytes = data.bins * data.channels * 4 * (if (partial == null) 1 else 2)
    }
    private val cache = LinkedHashMap<SampleRegion, Entry>(32, .75f, true)

    private fun remember(
        key: SampleRegion, data: WaveformSamples, exact: Boolean,
        completed: Int = 0, partial: WaveformSamples? = null,
    ) {
        cache[key] = Entry(data, exact, completed, partial)
        var bytes = cache.values.sumOf { it.bytes }
        while (bytes > 4 * 1024 * 1024 || cache.size > 32) {
            bytes -= cache.remove(cache.keys.first())!!.bytes
        }
    }

    /** Publish a complete overview before doing thousands of seeks or a full decode.
     * Reopening an already cached viewport should never replace it with coarser data. */
    suspend fun initial(region: SampleRegion): WaveformSamples {
        val first = lock.withLock {
            cache[region]?.let { return it.data }
            val span = region.endMs - region.startMs
            if (mode == WaveformMode.SINGLE) {
                if (wav == null && span > 10_000 && region.columns > 64) {
                    val points = decode(region, span * 1000 / region.columns, null, overview = true) { _, _ -> }
                    check(points.hasData()) { "No points in overview" }
                    remember(region, points, exact = false)
                    return points
                }
                return@withLock region
            }
            val expensive = wav?.let { span * it.rate > region.columns * 256_000L }
                ?: (span > 10_000)
            if (expensive && region.columns > SampleRegion.OVERVIEW_COLUMNS) {
                region.copy(columns = SampleRegion.OVERVIEW_COLUMNS)
            } else region
        }
        return load(first, precise = false)
    }

    suspend fun load(region: SampleRegion, precise: Boolean): WaveformSamples = lock.withLock {
        val previous = cache[region]
        if (previous != null && (previous.exact || !precise && !previous.data.partialPoints)) return previous.data

        val source = wav
        if (mode == WaveformMode.SINGLE) {
            val points = if (source != null) {
                WaveformSamples(region, source.rate, source.channels, single = true).also {
                    RandomAccessFile(path, "r").use { file -> source.points(file, it) }
                }
            } else {
                val stepUs = (region.endMs - region.startMs) * 1000 / region.columns
                decode(region, if (stepUs >= 80_000) stepUs else 0, previous) { _, _ -> }
            }
            check(points.hasData()) { "No sample points in requested interval" }
            remember(region, points, exact = true)
            return points
        }
        val preview = previous?.data
        var lastCheckpoint = System.nanoTime()
        fun checkpoint(data: WaveformSamples, frame: Long) {
            if (preview == null || System.nanoTime() - lastCheckpoint < 500_000_000L) return
            lastCheckpoint = System.nanoTime()
            // Keep the finished preview visible on cancellation. A half-refined image
            // would show an artificial boundary when the user returns to this viewport.
            val count = ((frame - data.firstFrame) / data.stride).toInt().coerceIn(0, data.bins)
            if (count > 0 && preview.rate == data.rate && preview.channels == data.channels) {
                remember(region, preview, exact = false, completed = count, partial = data.snapshot())
            }
        }

        val data: WaveformSamples
        val exact: Boolean
        if (source != null) {
            data = WaveformSamples(region, source.rate, source.channels)
            exact = precise || data.stride <= 256
            reusePeaks(data)
            RandomAccessFile(path, "r").use { file ->
                if (!exact) {
                    source.preview(file, data, classic = mode == WaveformMode.CLASSIC)
                } else {
                    var i = 0
                    while (i < data.bins) {
                        if (data.low[0][i] <= data.high[0][i]) {
                            i++
                            continue
                        }
                        val start = i
                        while (i < data.bins && data.low[0][i] > data.high[0][i]) i++
                        source.exact(file, data, data.frame(start), data.frame(i)) { checkpoint(data, it) }
                    }
                }
            }
        } else {
            // Seek at codec packet granularity. Keep the same signed bins as the exact pass.
            val bursts = when {
                region.columns <= SampleRegion.OVERVIEW_COLUMNS -> 24
                mode == WaveformMode.CLASSIC -> 128
                else -> 160
            }
            val stepUs = (region.endMs - region.startMs) * 1000 / minOf(bursts, region.columns)
            exact = precise || stepUs < 80_000
            data = decode(region, if (exact) 0 else stepUs, previous, progress = ::checkpoint)
            if (!exact) data.fillPreviewIntervals(stepUs)
        }
        check(data.hasData()) { "No PCM in requested interval" }
        remember(region, data, exact)
        data
    }

    private fun reusePeaks(out: WaveformSamples) {
        for ((preview, exact, completed, partial) in cache.values) {
            val data = partial ?: preview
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
        region: SampleRegion, stepUs: Long, previous: Entry?, overview: Boolean = false,
        progress: (WaveformSamples, Long) -> Unit,
    ): WaveformSamples {
        val schedule = if (mode == WaveformMode.SINGLE) PointSchedule(region.columns, overview, previous?.data) else null
        if (!usePlatform && (path.endsWith(".m4a", true) || path.endsWith(".mp4", true))) {
            try {
                val reader = aac ?: AacWaveformDecoder.open(path, stats).also { aac = it }
                return reader.render(region, stepUs, schedule, overview,
                    if (schedule != null) previous?.data else previous?.partial, previous?.completed ?: 0, progress)
            } catch (cancel: CancellationException) {
                // A canceled queue may have an outstanding slot or unconsumed output.
                // Drop it before servicing the next viewport.
                aac?.abort()
                throw cancel
            } catch (e: Exception) {
                aac?.close()
                aac = null
                usePlatform = true
                if (stats != null) android.util.Log.w("WaveBench", "Using platform reader", e)
            }
        }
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
                    val out = WaveformSamples(region, rate, channels, single = schedule != null, partialPoints = overview)
                    if (schedule != null && previous != null && previous.data.rate == rate &&
                        previous.data.channels == channels) {
                        out.copyBins(previous.data, 0, 0, out.bins)
                    }
                    if (previous?.partial != null && previous.completed > 0 &&
                        previous.data.rate == rate && previous.data.channels == channels) {
                        out.copyBins(previous.partial, 0, 0, previous.completed)
                    }
                    samples = out
                }
            }

            override fun write(data: ByteBuffer, timeUs: Long) {
                val target = checkNotNull(samples)
                target.append(data, timeUs)
                if (stepUs == 0L) progress(target, timeUs * target.rate / 1_000_000)
            }
        }, stepUs, points = schedule, stats = stats)
        return checkNotNull(samples)
    }
}
