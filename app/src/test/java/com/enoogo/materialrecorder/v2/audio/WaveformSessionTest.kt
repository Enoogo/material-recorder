package com.enoogo.materialrecorder.v2.audio

import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WaveformSessionTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun previewResistsAliasingAndExactPassRestoresSingleFramePeaks() = runBlocking {
        val rate = 16_000
        val frames = 72 * rate
        val bytes = frames * 4
        val pcm = ByteBuffer.allocate(bytes).order(ByteOrder.LITTLE_ENDIAN)
        repeat(frames) { i ->
            pcm.putShort(if (i % 16 < 8) 1000 else -2000)
            pcm.putShort(if (i % 16 < 8) -3000 else 4000)
        }
        // Sample 128 sits between the two preview bursts of the first bin.
        pcm.putShort(128 * 4, Short.MAX_VALUE)
        pcm.putShort(128 * 4 + 2, Short.MIN_VALUE)
        val file = folder.newFile("tone.wav")
        file.writeBytes(createWavHeader(bytes.toLong(), bytes + 36L, rate, 2, rate * 4L) + pcm.array())
        val region = checkNotNull(SampleRegion.forWindow(0, 72000, 72000, 512))
        val session = WaveformSession(file.path)
        val preview = session.load(region, false)
        assertTrue(preview.stride > 256)
        assertTrue(preview.low[0].all { it.toInt() == -2000 })
        assertTrue(preview.high[1].all { it.toInt() == 4000 })
        assertEquals(1000, preview.high[0][0].toInt())
        val exact = session.load(region, true)
        assertEquals(32767, exact.high[0][0].toInt())
        assertEquals(-32768, exact.low[1][0].toInt())
        assertSame(exact, session.load(region, false))
        val detail = session.load(SampleRegion(71000, 71001, 512), false)
        assertEquals(1, detail.stride)
        assertEquals(16, detail.bins)
        assertEquals(-3000, detail.low[1][0].toInt())
        assertEquals(-2000, detail.high[0][15].toInt())
    }

    @Test fun riffChunksAndLargeTimelines() = runBlocking {
        val file = folder.newFile("tagged.wav")
        val header = createWavHeader(32000, 32048, 16000, 1, 32000)
        file.writeBytes(header.copyOfRange(0, 12) +
            byteArrayOf(74, 85, 78, 75, 3, 0, 0, 0, 1, 2, 3, 0) + header.copyOfRange(12, 44))
        RandomAccessFile(file, "rw").use {
            it.setLength(32056)
            it.seek(32054)
            it.writeShort(0x0080)
        }
        val last = WaveformSession(file.path).load(SampleRegion(999, 1000, 640), true)
        assertEquals(Short.MIN_VALUE, last.low[0].last())
        val region = checkNotNull(SampleRegion.forWindow(0, 86_400_000, 86_400_000, 1080))
        val data = WaveformSamples(region, 48000, 2)
        assertTrue(data.endFrame > Int.MAX_VALUE)
        assertTrue(data.bins in 1080..2161)
        assertEquals(data.endFrame, data.frame(data.bins))
    }

    @Test fun samplingDoesNotLockToOnePhase() {
        val offsets = (0..100).map { sampleOffset(it * 8192L, 2000) }
        assertTrue(offsets.all { it in 0..1999 })
        assertTrue(offsets.distinct().size > 80)
    }
}
