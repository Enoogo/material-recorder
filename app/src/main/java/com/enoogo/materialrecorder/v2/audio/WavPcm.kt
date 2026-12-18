package com.enoogo.materialrecorder.v2.audio

import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Direct access to PCM16 WAV, including tagged files with non-audio RIFF chunks. */
internal class WavPcm private constructor(
    val rate: Int, val channels: Int, private val offset: Long, private val frames: Long,
) {
    companion object {
        fun parse(file: RandomAccessFile): WavPcm? {
            if (file.length() < 44 || file.readInt() != 0x52494646) return null // RIFF
            file.seek(8)
            if (file.readInt() != 0x57415645) return null // WAVE
            var rate = 0
            var channels = 0
            while (file.filePointer + 8 <= file.length()) {
                val tag = file.readInt()
                val size = Integer.reverseBytes(file.readInt()).toLong() and 0xffffffffL
                val start = file.filePointer
                if (size > file.length() - start) return null
                when (tag) {
                    0x666d7420 -> { // fmt
                        if (size < 16 || file.readShort().toInt() != 0x0100) return null
                        channels = java.lang.Short.reverseBytes(file.readShort()).toInt()
                        rate = Integer.reverseBytes(file.readInt())
                        file.skipBytes(4)
                        if (channels !in 1..8 || rate !in 1..384000 ||
                            java.lang.Short.reverseBytes(file.readShort()).toInt() != 2 * channels ||
                            file.readShort().toInt() != 0x1000) return null
                    }
                    0x64617461 -> { // data
                        if (channels == 0 || size == 0L) return null
                        return WavPcm(rate, channels, start, size / (2 * channels))
                    }
                }
                file.seek(start + size + size % 2)
            }
            return null
        }
    }

    private val bytes = ByteArray(64 * 1024)
    private val shorts = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
    private val scratch = ShortArray(shorts.capacity())
    private val pageFrames = 2048 / channels
    private val pages = object : LinkedHashMap<Long, ShortArray>(512, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ShortArray>) = size > 512
    }

    private fun read(file: RandomAccessFile, start: Long, count: Int, dst: ShortArray, seek: Boolean = true) {
        if (seek) file.seek(offset + start * channels * 2)
        file.readFully(bytes, 0, count * channels * 2)
        shorts.position(0)
        shorts.get(dst, 0, count * channels)
    }

    /** Group nearby requests into one physical read. Only the requested PCM values are used. */
    suspend fun points(file: RandomAccessFile, out: WaveformSamples) {
        val context = currentCoroutineContext()
        var i = 0
        while (i < out.bins) {
            context.ensureActive()
            val first = out.frame(i)
            if (first >= frames) break
            var next = i + 1
            val limit = minOf(frames, first + pageFrames)
            while (next < out.bins && out.frame(next) < limit) next++
            read(file, first, (out.frame(next - 1) - first + 1).toInt(), scratch)
            while (i < next) {
                val base = (out.frame(i) - first).toInt() * channels
                for (channel in 0 until channels) {
                    val value = scratch[base + channel]
                    out.low[channel][i] = value
                    out.high[channel][i] = value
                }
                i++
            }
        }
    }

    /** One contiguous burst per coarse bin, two independent bursts for the finer preview. */
    suspend fun preview(file: RandomAccessFile, out: WaveformSamples, classic: Boolean) {
        val context = currentCoroutineContext()
        for (bin in 0 until out.bins) {
            context.ensureActive()
            if (out.low[0][bin] <= out.high[0][bin]) continue
            val start = out.frame(bin)
            val end = minOf(out.frame(bin + 1), frames)
            if (start >= end) break
            if (out.region.columns <= SampleRegion.OVERVIEW_COLUMNS) {
                // One short read captures both signs, even at low frequencies.
                val count = minOf(1024L, end - start).toInt()
                val first = start + sampleOffset(start, end - start - count + 1)
                read(file, first, count, scratch)
                out.addFrames(scratch, first, count)
                continue
            }
            val mid = (start + end) / 2
            for (part in 0..1) {
                val first = if (part == 0) start else mid
                val last = if (part == 0) mid else end
                val budget = if (classic) 96 else (out.stride / 32).coerceIn(96, 512)
                val count = minOf(budget, (last - first).toInt())
                if (count == 0) continue
                val frame = first + sampleOffset(first, last - first - count + 1)
                read(file, frame, count, scratch)
                out.addFrames(scratch, frame, count)
            }
        }
    }

    suspend fun exact(
        file: RandomAccessFile, out: WaveformSamples, first: Long, end: Long,
        progress: (Long) -> Unit,
    ) {
        val context = currentCoroutineContext()
        var frame = first
        val limit = minOf(frames, end)
        // Keep nearby PCM for deep zoom. Streaming a long overview never evicts those pages.
        val cache = (limit - first) <= pageFrames * 512L
        while (frame < limit) {
            context.ensureActive()
            val count: Int
            if (cache) {
                val page = frame / pageFrames * pageFrames
                val data = pages.getOrPut(page) {
                    val n = minOf(pageFrames.toLong(), frames - page).toInt()
                    ShortArray(n * channels).also { read(file, page, n, it) }
                }
                count = minOf(limit - frame, page + pageFrames - frame).toInt()
                out.addFrames(data, frame, count, (frame - page).toInt() * channels)
            } else {
                count = minOf(limit - frame, (scratch.size / channels).toLong()).toInt()
                read(file, frame, count, scratch, seek = frame == first)
                out.addFrames(scratch, frame, count)
            }
            frame += count
            progress(frame)
        }
    }
}
