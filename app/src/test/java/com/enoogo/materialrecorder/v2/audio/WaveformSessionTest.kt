package com.enoogo.materialrecorder.v2.audio

import com.enoogo.materialrecorder.v2.data.model.WaveformMode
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
        val first = session.initial(region)
        assertTrue(first.bins <= 2 * SampleRegion.OVERVIEW_COLUMNS)
        assertEquals(0L, first.firstFrame)
        assertEquals(frames.toLong(), first.endFrame)
        assertTrue(first.low[0].all { it < 0 })
        val preview = session.load(region, false)
        assertTrue(first.bins < preview.bins)
        assertSame(preview, session.initial(region))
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

    @Test fun intermediateZoomRetainsFrameOrder() {
        for (span in listOf(21L, 30L, 40L, 50L, 62L)) {
            val data = WaveformSamples(SampleRegion(0, span, 824), 48000, 1)
            assertEquals(1, data.stride)
            val frames = ShortArray((span * 48).toInt()) { (it - 1700).toShort() }
            data.addFrames(frames, 0, frames.size)
            assertArrayEquals(frames, data.low[0])
            assertArrayEquals(frames, data.high[0])
        }
    }

    @Test fun codecPreviewUsesDecodedTimestampsWithoutDroppingIntervals() {
        val samples = WaveformSamples(SampleRegion(0, 1000, 100), 8000, 1)
        // Burst timing jitters around the nominal 80 ms interval.
        for (i in listOf(0, 13, 20, 34, 41, 51, 62, 70, 82, 90, 102, 114, 120)) {
            samples.low[0][i] = (-i * 100).toShort()
            samples.high[0][i] = (i * 100).toShort()
        }
        samples.fillPreviewIntervals(80_000)
        for (i in 0 until samples.bins) {
            assertEquals(-minOf(i, 120) * 100, samples.low[0][i].toInt())
            assertEquals(minOf(i, 120) * 100, samples.high[0][i].toInt())
        }
    }

    @Test fun singlePointUsesTheActualFrameOfEveryPixelOnce() = runBlocking {
        val rate = 44100
        val pcm = ByteBuffer.allocate(rate * 4).order(ByteOrder.LITTLE_ENDIAN)
        repeat(rate) { pcm.putShort(it.toShort()).putShort((-it).toShort()) }
        val wav = folder.newFile("ramp.wav")
        wav.writeBytes(createWavHeader(rate * 4L, rate * 4L + 36, rate, 2, rate * 4L) + pcm.array())
        val session = WaveformSession(wav.path, WaveformMode.SINGLE)
        for (region in listOf(SampleRegion(0, 1000, 997), SampleRegion(73, 204, 713), SampleRegion(501, 502, 824))) {
            val points = session.initial(region)
            val start = (region.startMs * rate + 999) / 1000
            val frames = (region.endMs * rate + 999) / 1000 - start
            assertEquals(minOf(frames.toInt(), region.columns), points.bins)
            for (i in 0 until points.bins) {
                val frame = start + i * frames / points.bins
                assertEquals(frame.toShort(), points.low[0][i])
                assertEquals((-frame).toShort(), points.high[1][i])
                assertEquals(points.low[0][i], points.high[0][i])
            }
            assertSame(points, session.load(region, true))
        }
    }

    @Test fun codecPointsRespectPacketOffsetsAndFrameRounding() {
        val points = WaveformSamples(SampleRegion(23, 173, 111), 48000, 1, single = true)
        for (n in 0..8) {
            val buffer = ByteBuffer.allocate(2048).order(ByteOrder.LITTLE_ENDIAN)
            repeat(1024) { buffer.putShort((n * 1024 + it).toShort()) }
            points.append(buffer.apply { flip() }, n * 1024_000_000L / 48000)
        }
        repeat(points.bins) {
            assertEquals(points.frame(it).toShort(), points.low[0][it])
            assertEquals(points.low[0][it], points.high[0][it])
        }
    }

    @Test fun samplingDoesNotLockToOnePhase() {
        val offsets = (0..100).map { sampleOffset(it * 8192L, 2000) }
        assertTrue(offsets.all { it in 0..1999 })
        assertTrue(offsets.distinct().size > 80)
    }
}
