package com.enoogo.materialrecorder.v2.audio

import android.media.AudioFormat
import android.media.AudioRecord
import com.enoogo.materialrecorder.v2.data.model.RecordingFormat
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import timber.log.Timber

/** One hardware input for both sides of a tap. No timers, waveform, encoder or files while armed. */
internal class PreCapture(
    val source: AudioInput,
    val rate: Int,
    val channels: Int,
    val format: RecordingFormat,
    seconds: Int,
) : AudioInput {
    private val frameBytes = channels * 2
    val pcm = RollingPcm(rate * frameBytes, seconds)
    var prefixMs = 0L
        private set

    @Volatile private var lastBlockNanos = 0L

    fun promote() {
        val last = lastBlockNanos
        val elapsed = if (last == 0L) 0L else (System.nanoTime() - last).coerceIn(0L, 200_000_000L)
        val pendingFrames = (elapsed * rate / 1_000_000_000L).toInt()
        prefixMs = pcm.promote(pendingFrames * frameBytes)
    }

    suspend fun capture() {
        var record: AudioRecord? = null
        try {
            if (pcm.finished) return
            val mask = if (channels == 1) AudioFormat.CHANNEL_IN_MONO else AudioFormat.CHANNEL_IN_STEREO
            val encoding = AudioFormat.ENCODING_PCM_16BIT
            val min = AudioRecord.getMinBufferSize(rate, mask, encoding)
            require(min > 0)
            val block = ByteArray(rate / 5 * frameBytes)
            val activeBytes = rate / 50 * frameBytes
            record = AudioRecordFactory.create(source, rate, mask, encoding, maxOf(min * 4, block.size * 4))
            check(record.state == AudioRecord.STATE_INITIALIZED)
            if (pcm.finished) return
            record.startRecording()
            check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            val context = currentCoroutineContext()
            while (context.isActive && !pcm.finished) {
                val length = if (pcm.buffering) block.size else activeBytes
                val n = record.read(block, 0, length, AudioRecord.READ_BLOCKING)
                check(n > 0 && n % frameBytes == 0) { "AudioRecord.read returned $n" }
                lastBlockNanos = System.nanoTime()
                pcm.offer(block, n)
            }
        } catch (e: Exception) {
            Timber.e(e, "Pre-recording input failed")
        } catch (e: OutOfMemoryError) {
            Timber.e(e, "Insufficient memory for pre-recording")
        } finally {
            pcm.finish(error = true)
            runCatching { record?.stop() }
            record?.release()
        }
    }
}

/** The existing WAV and codec writers can consume hardware or an already running input. */
internal class PcmReader(input: AudioInput, rate: Int, mask: Int, encoding: Int, bufferSize: Int) {
    val buffered = (input as? PreCapture)?.pcm
    private val hardware = if (buffered != null) null else
        AudioRecordFactory.create(input, rate, mask, encoding, bufferSize)
    val state get() = hardware?.state ?: AudioRecord.STATE_INITIALIZED

    fun startRecording() { hardware?.startRecording() }
    fun read(data: ByteArray, length: Int) =
        buffered?.read(data, length) ?: checkNotNull(hardware).read(data, 0, length)
    fun stop() { buffered?.finish() ?: hardware?.stop() }
    fun release() {
        buffered?.finish()
        hardware?.release()
    }
}
