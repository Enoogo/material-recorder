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
    require(range.first >= 0 && range.last > range.first)
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(path)
        val track = (0 until extractor.trackCount).first {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        }
        extractor.selectTrack(track)
        val format = extractor.getTrackFormat(track)
        val mime = requireNotNull(format.getString(MediaFormat.KEY_MIME))
        extractor.seekTo(range.first * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        RandomAccessFile(output, "rw").use { file ->
            file.setLength(0)
            file.seek(44)
            val pcm = ClipWriter(file, range)
            if (mime == MediaFormat.MIMETYPE_AUDIO_RAW) {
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
                }
            } else {
                val decoder = MediaCodec.createDecoderByType(mime)
                try {
                    decoder.configure(format, null, null, 0)
                    decoder.start()
                    decoder.decode(extractor, range.last * 1000, pcm)
                } finally {
                    decoder.release()
                }
            }
            pcm.finish()
        }
    } finally {
        extractor.release()
    }
}

private suspend fun MediaCodec.decode(source: MediaExtractor, endUs: Long, pcm: ClipWriter) {
    val info = MediaCodec.BufferInfo()
    var finishedInput = false
    while (true) {
        currentCoroutineContext().ensureActive()
        if (!finishedInput) {
            val index = dequeueInputBuffer(10_000)
            if (index >= 0) {
                val time = source.sampleTime
                val size = if (time in 0 until endUs) source.readSampleData(getInputBuffer(index)!!, 0) else -1
                if (size < 0) {
                    queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    finishedInput = true
                } else {
                    queueInputBuffer(index, 0, size, time, 0)
                    source.advance()
                }
            }
        }
        val index = dequeueOutputBuffer(info, 10_000)
        if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) pcm.configure(outputFormat)
        if (index >= 0) {
            if (info.size > 0) pcm.write(getOutputBuffer(index)!!, info.presentationTimeUs)
            releaseOutputBuffer(index, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
        }
    }
}

internal class ClipWriter(private val file: RandomAccessFile, private val range: LongRange) {
    private var rate = 0
    private var channels = 0
    private val scratch = ByteArray(65536)

    fun configure(format: MediaFormat) {
        require(!format.containsKey(MediaFormat.KEY_PCM_ENCODING) ||
            format.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_16BIT)
        rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
    }

    // Trim both boundaries in PCM frames, including selections shorter than one codec packet.
    fun write(data: ByteBuffer, timeUs: Long) {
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
