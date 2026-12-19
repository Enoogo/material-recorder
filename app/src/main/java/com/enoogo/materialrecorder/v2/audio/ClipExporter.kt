package com.enoogo.materialrecorder.v2.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer

/** Finalize the header locally because a document provider may only offer a pipe. */
internal suspend fun exportWavClip(context: Context, path: String, range: LongRange, uri: Uri) {
    val temp = File.createTempFile("selection", ".wav", context.cacheDir)
    try {
        decodeSelection(path, range, temp)
        temp.inputStream().use { source ->
            checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { destination ->
                source.copyTo(destination)
            }
        }
    } finally {
        temp.delete()
    }
}

internal suspend fun decodeSelection(path: String, range: LongRange, output: File) {
    RandomAccessFile(output, "rw").use { file ->
        file.setLength(0)
        file.seek(44)
        val pcm = ClipWriter(file, range)
        readPcm(path, range, pcm)
        pcm.finish()
    }
}

internal interface PcmSink {
    fun configure(format: MediaFormat)
    fun write(data: ByteBuffer, timeUs: Long)
}

private fun MediaExtractor.timedSeek(stats: WaveformStats?, time: Long, mode: Int) {
    if (stats == null) return seekTo(time, mode)
    val start = System.nanoTime()
    seekTo(time, mode)
    stats.seeks++
    stats.seekNs += System.nanoTime() - start
}

internal suspend fun readPcm(
    path: String, range: LongRange, pcm: PcmSink, previewStepUs: Long = 0,
    points: PointSchedule? = null, stats: WaveformStats? = null,
) {
    require(range.first >= 0 && range.last > range.first)
    val started = if (stats != null) System.nanoTime() else 0L
    if (stats != null) stats.opens++
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(path)
        val track = (0 until extractor.trackCount).first {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        }
        extractor.selectTrack(track)
        val format = extractor.getTrackFormat(track)
        val mime = requireNotNull(format.getString(MediaFormat.KEY_MIME))
        val sampler = if (previewStepUs > 0) PacketSampler(range.first * 1000, range.last * 1000, previewStepUs, points, stats) else null
        if (mime == MediaFormat.MIMETYPE_AUDIO_RAW) {
            extractor.timedSeek(stats, range.first * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            pcm.configure(format)
            val buffer = ByteBuffer.allocateDirect(256 * 1024)
            while (extractor.sampleTime >= 0 && extractor.sampleTime < range.last * 1000) {
                currentCoroutineContext().ensureActive()
                buffer.clear()
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                buffer.position(0).limit(size)
                pcm.write(buffer, extractor.sampleTime)
                if (!extractor.advance()) break
                if (sampler != null && !sampler.advanceToBurst(extractor, 0)) break
            }
        } else {
            if (stats != null) stats.codecs++
            val decoder = MediaCodec.createDecoderByType(mime)
            try {
                // Apply the track's encoder delay once on its timeline. MediaCodec would
                // otherwise discard samples at the start of every independently decoded region.
                val delayFrames = if (format.containsKey(MediaFormat.KEY_ENCODER_DELAY)) {
                    format.getInteger(MediaFormat.KEY_ENCODER_DELAY)
                } else 0
                val delayUs = if (extractor.sampleTime < 0) 0L
                    else delayFrames * 1_000_000L / format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                format.setInteger(MediaFormat.KEY_ENCODER_DELAY, 0)
                format.setInteger(MediaFormat.KEY_ENCODER_PADDING, 0)
                // Seeking to zero can skip the AAC priming packet. Keep it for codec overlap.
                val seekUs = (range.first - if (sampler != null) 25 else 250) * 1000
                if (seekUs > 0) extractor.timedSeek(stats, seekUs + delayUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                decoder.configure(format, null, null, 0)
                decoder.start()
                if (stats != null) stats.setupNs += System.nanoTime() - started
                decoder.decode(extractor, range.last * 1000 + delayUs, delayUs, pcm, sampler, stats)
            } finally {
                decoder.release()
            }
        }
    } finally {
        extractor.release()
    }
}

/** Keep adjacent packets for codec overlap, seeking only between preview bursts.
 * Exact reads and clip exports always use an uninterrupted stream. */
private class PacketSampler(
    private val startUs: Long, private val endUs: Long, private val stepUs: Long, private val points: PointSchedule?,
    private val stats: WaveformStats?,
) {
    private var packets = 0
    private var burst = 0L

    /** A monotonic budget also bounds work on extractors that round a seek backwards at EOF. */
    fun advanceToBurst(source: MediaExtractor, delayUs: Long): Boolean {
        if (points != null) {
            // The next packet starts at sampleTime. Skip only columns whose frame has
            // already been decoded. Keep one packet of overlap for AAC/AMR priming.
            val time = source.sampleTime - delayUs
            while (burst < points.columns) {
                if (!points.wants(burst.toInt())) {
                    burst++
                    continue
                }
                val target = startUs + (endUs - startUs) * burst / points.columns
                if (target + 1_000 >= time) {
                    if (target - time > 60_000) {
                        source.timedSeek(stats, target + delayUs - 24_000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                        if (source.sampleTrackIndex < 0 || source.sampleTime - delayUs <= time) {
                            source.timedSeek(stats, time + delayUs, MediaExtractor.SEEK_TO_NEXT_SYNC)
                            if (source.sampleTime - delayUs < time) return false
                        }
                    }
                    return true
                }
                burst++
            }
            return false
        }
        if (++packets < 3) return true
        packets = 0
        val time = source.sampleTime
        val base = startUs + delayUs
        burst = maxOf(burst + 1, (time - base) / stepUs + 1)
        val target = base + burst * stepUs + sampleOffset(burst, stepUs / 2)
        if (target >= endUs + delayUs) return false
        if (target - time > stepUs / 2) {
            source.timedSeek(stats, target, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            if (source.sampleTrackIndex >= 0 && source.sampleTime < time) {
                source.timedSeek(stats, target, MediaExtractor.SEEK_TO_NEXT_SYNC)
            }
            if (source.sampleTrackIndex < 0 || source.sampleTime < time) return false
        }
        return true
    }
}

private suspend fun MediaCodec.decode(
    source: MediaExtractor, endUs: Long, delayUs: Long, pcm: PcmSink, sampler: PacketSampler?, stats: WaveformStats?
) {
    val info = MediaCodec.BufferInfo()
    // MP4/3GP edit lists can put the decoder priming packet before time zero.
    // Shift it for MediaCodec and map decoded timestamps back to the file timeline.
    val shiftUs = (-source.sampleTime).coerceAtLeast(0L)
    var finishedInput = false
    var previewDone = false
    var idlePolls = 0
    while (true) {
        currentCoroutineContext().ensureActive()
        var queued = false
        if (!finishedInput) {
            val inputStart = if (stats != null) System.nanoTime() else 0L
            val index = dequeueInputBuffer(10_000)
            if (stats != null) stats.inputNs += System.nanoTime() - inputStart
            if (index >= 0) {
                queued = true
                val time = source.sampleTime
                val size = if (!previewDone && source.sampleTrackIndex >= 0 && time < endUs) {
                    source.readSampleData(getInputBuffer(index)!!, 0)
                } else -1
                if (size < 0) {
                    queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    finishedInput = true
                } else {
                    if (stats != null) stats.queued++
                    queueInputBuffer(index, 0, size, time + shiftUs, 0)
                    if (source.advance() && sampler != null) {
                        previewDone = !sampler.advanceToBurst(source, delayUs)
                    }
                }
            }
        }
        // Feed a preview codec until its queue fills instead of waiting for output
        // after every input packet. Once full, block for output rather than spinning.
        val outputStart = if (stats != null) System.nanoTime() else 0L
        val index = dequeueOutputBuffer(info, if (sampler != null && queued && !finishedInput) 0L else 10_000L)
        if (stats != null) stats.outputNs += System.nanoTime() - outputStart
        if (sampler != null) {
            idlePolls = if (!queued && index == MediaCodec.INFO_TRY_AGAIN_LATER) idlePolls + 1 else 0
            if (idlePolls >= 50) break // Keep the preview already decoded by a stalled codec.
        }
        if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) pcm.configure(outputFormat)
        if (index >= 0) {
            if (info.size > 0) pcm.write(getOutputBuffer(index)!!, info.presentationTimeUs - shiftUs - delayUs)
            releaseOutputBuffer(index, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
        }
    }
}

internal class ClipWriter(private val file: RandomAccessFile, private val range: LongRange) : PcmSink {
    private var rate = 0
    private var channels = 0
    private val scratch = ByteArray(65536)

    override fun configure(format: MediaFormat) {
        require(!format.containsKey(MediaFormat.KEY_PCM_ENCODING) ||
            format.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_16BIT)
        rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
    }

    // Trim both boundaries in PCM frames, including selections shorter than one codec packet.
    override fun write(data: ByteBuffer, timeUs: Long) {
        require(rate > 0 && channels > 0)
        val stride = channels * 2
        val frames = data.remaining() / stride
        val firstFrame = Math.round(timeUs * rate / 1_000_000.0)
        fun offset(ms: Long) = ((ms * rate / 1000 - firstFrame).coerceIn(0, frames.toLong()) * stride).toInt()
        val start = data.position()
        data.limit(start + offset(range.last))
        data.position(start + offset(range.first))
        while (data.hasRemaining()) {
            val size = minOf(data.remaining(), scratch.size)
            data.get(scratch, 0, size)
            file.write(scratch, 0, size)
        }
    }

    fun finish() {
        val bytes = file.length() - 44
        require(bytes in 1..(0xffffffffL - 36))
        file.seek(0)
        file.write(createWavHeader(bytes, bytes + 36, rate, channels, rate * channels * 2L))
    }
}
