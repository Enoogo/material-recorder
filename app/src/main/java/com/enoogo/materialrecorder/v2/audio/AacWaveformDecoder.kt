package com.enoogo.materialrecorder.v2.audio

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.Closeable
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** One file, serialized by WaveformSession. No decoder state is shared with playback or export. */
internal class AacWaveformDecoder private constructor(
    private val file: RandomAccessFile, private val index: AacPacketIndex,
    private val format: MediaFormat, private val origin: Long,
    private val stats: WaveformStats?,
) : Closeable {
    companion object {
        private const val FRAMES = 1024

        suspend fun open(path: String, stats: WaveformStats?): AacWaveformDecoder {
            val start = System.nanoTime()
            val file = RandomAccessFile(path, "r")
            try {
                val source = MediaExtractor()
                try {
                    if (stats != null) stats.opens++
                    source.setDataSource(file.fd)
                    require(source.trackCount == 1)
                    val format = source.getTrackFormat(0)
                    require(format.getString(MediaFormat.KEY_MIME) == MediaFormat.MIMETYPE_AUDIO_AAC)
                    val config = requireNotNull(format.getByteBuffer("csd-0")).duplicate()
                    require(config.remaining() >= 2 && (config.short.toInt() and 0xf807) == 0x1000)
                    val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    require(rate in 8000..96000 && format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) in 1..2)
                    source.selectTrack(0)
                    val firstUs = source.sampleTime
                    val delay = if (firstUs < 0 || !format.containsKey(MediaFormat.KEY_ENCODER_DELAY)) 0
                        else format.getInteger(MediaFormat.KEY_ENCODER_DELAY)
                    val origin = Math.round(firstUs * rate / 1_000_000.0) - delay
                    require(origin in -4096L..0L)
                    val index = AacPacketIndex.read(file, rate)
                    // Reject tracks where the platform applies a different edit or framing.
                    val packet = ByteBuffer.allocate(8192)
                    val bytes = source.readSampleData(packet, 0)
                    require(bytes == index.size(0))
                    val first = ByteArray(bytes)
                    file.seek(index.offset(0))
                    file.readFully(first)
                    require(first.indices.all { first[it] == packet.get(it) })
                    require(source.advance() && Math.round((source.sampleTime - firstUs) * rate / 1_000_000.0) == FRAMES.toLong())
                    format.setInteger(MediaFormat.KEY_ENCODER_DELAY, 0)
                    format.setInteger(MediaFormat.KEY_ENCODER_PADDING, 0)
                    if (stats != null) {
                        stats.indexBytes = index.bytes
                        stats.setupNs += System.nanoTime() - start
                    }
                    return AacWaveformDecoder(file, index, format, origin, stats)
                } finally {
                    source.release()
                }
            } catch (e: Throwable) {
                file.close()
                throw e
            }
        }
    }

    private val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
    private val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
    private val blockBytes = FRAMES * channels * 2
    private val capacity = (Runtime.getRuntime().maxMemory() / 32)
        .coerceIn(512L * 1024, 4L * 1024 * 1024).toInt() / blockBytes
    private val pages = LinkedHashMap<Int, ShortArray>(128, .75f, true)
    private val preview = AacPreview(origin, index.count)
    private var previewBudget: Int? = null
    private val compressed = ByteArray(32 * 1024)
    private val scratch = ShortArray(FRAMES * channels)
    private var bufferStart = -1L
    private var bufferEnd = -1L
    private var decoder: MediaCodec? = null
    private var outputChecked = false

    private fun codec(restart: Boolean): MediaCodec {
        val start = System.nanoTime()
        val active = decoder
        if (active != null && outputChecked && !restart) {
            if (stats != null) stats.flushes++
            active.flush()
            return active
        }
        // Flush does not reset all AAC synthesis state on every device (notably
        // the first packet after a sparse pass). Restart at the absolute beginning.
        outputChecked = false
        val created = active?.apply { reset() } ?: MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        decoder = created
        created.configure(format, null, null, 0)
        created.start()
        if (stats != null) {
            stats.codecs++
            stats.setupNs += System.nanoTime() - start
        }
        return created
    }

    fun abort() {
        val active = decoder
        decoder = null
        outputChecked = false
        active?.release()
    }

    override fun close() {
        pages.clear()
        try {
            abort()
        } finally {
            file.close()
        }
    }

    private fun packet(frame: Long) = ((frame - origin) / FRAMES).toInt().coerceIn(0, index.count)
    private fun frame(id: Int) = origin + id.toLong() * FRAMES

    private data class Run(val first: Int, var end: Int, val keepFrom: Int)

    private fun readPacket(id: Int, end: Int, input: ByteBuffer) {
        val start = index.offset(id)
        val length = index.size(id)
        if (start < bufferStart || start + length > bufferEnd) {
            val n = minOf(index.offset(end) - start, compressed.size.toLong()).toInt()
            val time = if (stats == null) 0L else System.nanoTime()
            file.seek(start)
            file.readFully(compressed, 0, n)
            if (stats != null) {
                stats.reads++
                stats.seekNs += System.nanoTime() - time
            }
            bufferStart = start
            bufferEnd = start + n
        }
        input.put(compressed, (start - bufferStart).toInt(), length)
    }

    /** Estimate how many adjacent packets are cheaper to decode than another random read.
     * The overlap packet is mandatory even if random seeks are free. */
    private var packetNs = 400_000L
    private var readNs = 100_000L
    private val bridge get() = (1 + readNs / packetNs.coerceAtLeast(1)).coerceIn(1, 8).toInt()

    suspend fun render(
        region: SampleRegion, stepUs: Long, points: PointSchedule?, overview: Boolean,
        previous: WaveformSamples?, resume: Int, progress: (WaveformSamples, Long) -> Unit,
    ): WaveformSamples {
        val out = WaveformSamples(region, rate, channels, single = points != null, partialPoints = overview)
        if (previous != null) out.copyBins(previous, 0, 0, if (points != null) out.bins else resume)
        val left = packet(out.frame(resume))
        val right = minOf(index.count, packet(out.endFrame - 1) + 1)
        val sparsePeaks = points == null && stepUs > 0
        val aligned = sparsePeaks && region.endMs - region.startMs > LONG_PREVIEW_MS
        val local = !sparsePeaks && !overview && right - left <= capacity - 2
        val runs = ArrayList<Run>()
        val context = currentCoroutineContext()
        fun add(first: Int, end: Int, preroll: Int) {
            if (first >= end) return
            val prior = runs.lastOrNull()
            if (prior != null && first <= prior.end + bridge) {
                prior.end = maxOf(prior.end, end)
            } else {
                runs.add(Run(maxOf(0, first - preroll, prior?.end ?: 0), end, first))
            }
        }
        fun cached(id: Int): Boolean {
            val pcm = pages[id] ?: return false
            out.addPacket(pcm, frame(id), points)
            if (stats != null) stats.reusedFrames += FRAMES
            return true
        }
        val scatteredPoints = points != null && (overview || right - left > out.bins * (bridge + 1))
        if (aligned) {
            // Preserve the small first-paint budget. Later passes add targets on
            // the same timeline, with bounded work even for multi-hour recordings.
            val limit = when {
                region.columns <= SampleRegion.OVERVIEW_COLUMNS -> 32
                region.columns <= 256 -> 224
                else -> previewBudget ?: 1024
            }
            preview.select(out, limit) { id ->
                if (preview.reuse(id, out)) {
                    if (stats != null) stats.reusedFrames += FRAMES
                } else if (!cached(id)) {
                    // The first AAC window overlaps its predecessor. Discard the
                    // predecessor instead of mixing a previous seek into this peak.
                    val prior = runs.lastOrNull()
                    if (prior != null && prior.end == id) prior.end++
                    else runs.add(Run(maxOf(0, id - 1), id + 1, id))
                }
            }
        } else if (sparsePeaks) {
            // Keep the same burst budget and deterministic phase variation as the ordinary reader.
            var i = 0L
            var target = region.startMs * 1000
            while (target < region.endMs * 1000) {
                val id = packet(target * rate / 1_000_000)
                add(id, minOf(id + 3, right), 0)
                i++
                target = region.startMs * 1000 + i * stepUs + sampleOffset(i, stepUs / 2)
            }
        } else if (points != null && scatteredPoints) {
            var last = -1
            for (i in 0 until out.bins) {
                if (!points.wants(i)) continue
                val id = packet(out.frame(i))
                if (id != last && id < right && !cached(id)) add(id, id + 1, 1)
                last = id
            }
        } else if (local) {
            // Only completed, continuously decoded AAC packets enter the PCM cache.
            // Decode a small, bounded margin to serve the next several drag positions.
            var id = left
            while (id < right) {
                if (id and 31 == 0) context.ensureActive()
                if (cached(id)) {
                    id++
                    continue
                }
                val begin = id
                while (id < right && !pages.containsKey(id)) id++
                val margin = minOf(rate / FRAMES / 2, (capacity - (right - left)) / 2)
                var pre = begin
                var post = id
                if (begin == left) {
                    while (pre > 0 && begin - pre < margin / 2 && !pages.containsKey(pre - 1)) pre--
                }
                if (id == right) {
                    while (post < index.count && post - id < margin && !pages.containsKey(post)) post++
                }
                add(pre, post, rate / FRAMES / 4 + 1)
            }
        } else {
            add(left, right, rate / FRAMES / 4 + 1)
        }
        if (runs.isNotEmpty()) {
            val dense = !sparsePeaks && !scatteredPoints
            // A single-point session never supplies peaks. Retain the packets following
            // preroll for adjacent point requests, never for an exact envelope.
            pump(runs, out, points, (local && dense) || scatteredPoints,
                if (dense && points == null) progress else null, aligned)
            // Measure a representative pass, then keep the density stable for
            // this file. A probe costs a read, a warm-up and a retained packet.
            if (aligned && previewBudget == null && runs.size >= 96) {
                val probeNs = (readNs + 2 * packetNs).coerceAtLeast(1)
                previewBudget = (1_650_000_000L / probeNs).coerceIn(672, 1536).toInt()
            }
        }
        check(out.hasData())
        return out
    }

    @Suppress("DEPRECATION")
    private suspend fun pump(
        runs: List<Run>, out: WaveformSamples, points: PointSchedule?, save: Boolean,
        progress: ((WaveformSamples, Long) -> Unit)?,
        aligned: Boolean,
    ) {
        val context = currentCoroutineContext()
        context.ensureActive()
        val codec = codec(restart = runs.first().first == 0 && (save || points != null || progress != null))
        val info = MediaCodec.BufferInfo()
        // Reuse buffer arrays for long previews and full scans. Refresh them on
        // buffer changes and fall back to readPcm on unsupported codecs.
        val stream = progress != null && !save && runs.size == 1
        val batchSize = if (stream) 1 else 8
        val inputs = if (stream || aligned) codec.inputBuffers else null
        var outputs = if (stream || aligned) codec.outputBuffers else null
        var run = 0
        var id = runs.first().first
        var consume = 0
        var expected = runs.first().first
        var sentEnd = false
        var stalls = 0
        var total = 0
        val began = System.nanoTime()
        var reads = 0
        var ioNs = 0L
        while (true) {
            context.ensureActive()
            var moved = false
            // Keep the codec supplied, then drain available output before blocking.
            if (!sentEnd) {
                for (batch in 0 until batchSize) {
                    context.ensureActive()
                    val start = if (stats == null) 0L else System.nanoTime()
                    val slot = codec.dequeueInputBuffer(if (stream) 2000L else 0L)
                    if (stats != null) stats.inputNs += System.nanoTime() - start
                    if (slot < 0) break
                    moved = true
                    if (run == runs.size) {
                        codec.queueInputBuffer(slot, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        sentEnd = true
                        break
                    }
                    val buffer = checkNotNull(if (inputs != null) inputs[slot] else codec.getInputBuffer(slot))
                    val miss = index.offset(id) < bufferStart || index.offset(id + 1) > bufferEnd
                    val before = if (miss) System.nanoTime() else 0L
                    readPacket(id, runs[run].end, buffer)
                    if (miss) {
                        ioNs += System.nanoTime() - before
                        reads++
                    }
                    codec.queueInputBuffer(slot, 0, index.size(id), id * 1_024_000_000L / rate, 0)
                    if (stats != null) stats.queued++
                    id++
                    if (id == runs[run].end && ++run < runs.size) id = runs[run].first
                }
            }
            for (batch in 0 until batchSize) {
                context.ensureActive()
                val start = if (stats == null) 0L else System.nanoTime()
                val slot = codec.dequeueOutputBuffer(info, if (moved) 0L else 2_000L)
                if (stats != null) stats.outputNs += System.nanoTime() - start
                if (slot == MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED && outputs != null) {
                    outputs = codec.outputBuffers
                    continue
                }
                if (slot == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val actual = codec.outputFormat
                    check(actual.getInteger(MediaFormat.KEY_CHANNEL_COUNT) == channels &&
                        actual.getInteger(MediaFormat.KEY_SAMPLE_RATE) == rate &&
                        (!actual.containsKey(MediaFormat.KEY_PCM_ENCODING) ||
                            actual.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_16BIT))
                    outputChecked = true
                    moved = true
                    continue
                }
                if (slot < 0) break
                moved = true
                try {
                    if (info.size > 0) {
                        val packetId = Math.round(info.presentationTimeUs * rate / 1_024_000_000.0).toInt()
                        check(outputChecked && info.size == blockBytes && packetId == expected && consume < runs.size)
                        if (packetId >= runs[consume].keepFrom) {
                            val data = checkNotNull(if (outputs != null) outputs[slot] else codec.getOutputBuffer(slot))
                            data.limit(info.offset + info.size).position(info.offset)
                            val page = if (save) acquire(packetId) else scratch
                            data.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(page)
                            if (aligned) preview.add(packetId, page, out)
                            else out.addPacket(page, frame(packetId), points)
                            if (save) {
                                pages[packetId] = page
                                if (stats != null) stats.peakBytes = maxOf(stats.peakBytes, pages.size * blockBytes)
                            }
                            if (total and 63 == 0) progress?.invoke(out, frame(packetId + 1))
                        }
                        total++
                        expected++
                        if (expected == runs[consume].end && ++consume < runs.size) expected = runs[consume].first
                    }
                } finally {
                    codec.releaseOutputBuffer(slot, false)
                }
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                    check(consume == runs.size)
                    if (reads > 0) readNs = ioNs / reads
                    packetNs = (System.nanoTime() - began - ioNs) / total.coerceAtLeast(1)
                    return
                }
            }
            stalls = if (moved) 0 else stalls + 1
            check(stalls < 750) { "AAC decoder stopped responding" }
        }
    }

    private fun acquire(id: Int): ShortArray {
        pages.remove(id)?.let { return it }
        if (pages.size >= capacity) return pages.remove(pages.keys.first())!!
        return ShortArray(FRAMES * channels)
    }
}
