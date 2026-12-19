package com.enoogo.materialrecorder.v2.audio

import android.graphics.Bitmap
import android.media.MediaFormat
import android.util.Log
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.enoogo.materialrecorder.v2.app.home.PlaybackTrace
import com.enoogo.materialrecorder.v2.app.home.PlaybackWindow
import com.enoogo.materialrecorder.v2.data.model.WaveformMode
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class AacWaveformTest {
    private val dir get() = InstrumentationRegistry.getInstrumentation().targetContext.filesDir

    private fun saveTrace(name: String, data: WaveformSamples) {
        val bitmap = Bitmap.createBitmap(1080, 180, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap.asImageBitmap())
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, canvas, Size(1080f, 180f)) {
            drawRect(Color(0xfff8f9ff))
            val ink = Color(0xff405f86)
            PlaybackTrace().draw(this, data, PlaybackWindow(3_600_000), 0f, 0f, ink, ink)
        }
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun hourOverviewStaysAlignedWithPcmAndZoom() = runBlocking<Unit> {
        // Opt in with matching one-hour files that include sound and silence.
        assumeTrue(InstrumentationRegistry.getArguments().getString("compareHour") == "true")
        val stats = WaveformStats()
        val aac = WaveformSession(File(dir, "3600.m4a").path, stats = stats)
        val wav = WaveformSession(File(dir, "3600.wav").path)
        try {
            val region = SampleRegion(0, 3_600_000, 1080)
            aac.initial(region)
            aac.intermediate(region)?.let { aac.load(it, false) }
            val full = aac.load(region, false)
            val reads = stats.reads
            val reference = wav.load(region, false)
            saveTrace("aac-overview", full)
            saveTrace("wav-overview", reference)
            assertEquals(reference.stride, full.stride)
            assertTrue(stats.indexBytes > 0 && reads in 256..1537)
            val prior = stats.reusedFrames
            val zoom = aac.load(SampleRegion(900_000, 2_700_000, 1080), false)
            assertTrue(stats.reusedFrames > prior)
            var error = 0.0
            var zoomError = 0.0
            var n = 0
            for (i in 0 until zoom.bins) {
                val frame = zoom.frame(i)
                val bin = (frame / full.stride).toInt()
                assertTrue(full.low[0][bin] <= full.high[0][bin])
                assertTrue(zoom.low[0][i] <= zoom.high[0][i])
                error += abs(full.high[0][bin] - reference.high[0][bin]) / 32768.0
                zoomError += abs(full.high[0][bin] - zoom.high[0][i]) / 32768.0
                n++
            }
            Log.i("WaveCheck", "hour reads=$reads pcmError=${error/n} zoomError=${zoomError/n} $stats")
            assertTrue("WAV mean difference ${error/n}", error / n < .08)
            assertTrue("Zoom mean difference ${zoomError/n}", zoomError / n < .08)
        } finally {
            aac.close()
            wav.close()
        }
    }

    @Test fun compareWithAndroidContinuousDecode() = runBlocking<Unit> {
        val file = File(dir, "stereo.m4a")
        assumeTrue(file.isFile)
        val rate = 44100
        val ref = ShortArray(rate * 36 * 2)
        readPcm(file.path, 0L..36_000L, object : PcmSink {
            override fun configure(format: MediaFormat) {
                assertEquals(rate, format.getInteger(MediaFormat.KEY_SAMPLE_RATE))
                assertEquals(2, format.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
            }
            override fun write(data: ByteBuffer, timeUs: Long) {
                val frame = Math.round(timeUs * rate / 1_000_000.0).toInt()
                val pcm = data.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                val start = maxOf(0, -2 * frame)
                val dst = maxOf(0, 2 * frame)
                val n = minOf(pcm.remaining() - start, ref.size - dst)
                if (n > 0) {
                    pcm.position(start)
                    pcm.get(ref, dst, n)
                }
            }
        })
        val errors = mutableListOf<Int>()
        for (mode in WaveformMode.entries) {
            val stats = WaveformStats()
            val session = WaveformSession(file.path, mode, stats)
            var maxError = 0
            var different = 0
            var checked = 0
            try {
                val full = SampleRegion(0, 36_000, 1080)
                session.initial(full)
                session.load(full, false)
                val regions = listOf(SampleRegion(0, 1, 824), SampleRegion(18107, 18108, 824),
                    SampleRegion(18106, 18147, 824), SampleRegion(17985, 18333, 1080),
                    SampleRegion(24011, 26011, 1080), SampleRegion(24136, 26136, 1080),
                    SampleRegion(35999, 36000, 1080), full, SampleRegion(0, 36000, 120))
                for (region in regions) {
                    val prior = different
                    val samples = session.load(region, true)
                    assertEquals(2, samples.channels)
                    for (bin in 0 until samples.bins) for (channel in 0..1) {
                        val first = samples.frame(bin).toInt()
                        val end = if (samples.single) first + 1 else samples.frame(bin + 1).toInt()
                        var lo = Short.MAX_VALUE
                        var hi = Short.MIN_VALUE
                        for (frame in first until end) {
                            val value = ref[2 * frame + channel]
                            lo = minOf(lo, value)
                            hi = maxOf(hi, value)
                        }
                        val error = maxOf(abs(lo - samples.low[channel][bin]), abs(hi - samples.high[channel][bin]))
                        if (error > 0) {
                            different++
                            if (different <= 8) Log.w("WaveCheck", "$mode bin=$bin channel=$channel frame=$first error=$error reference=$lo got=${samples.low[channel][bin]}")
                        }
                        if (error > maxError) {
                            maxError = error
                            if (error > 2) Log.w("WaveCheck", "$mode $region frame=$first error=$error expected=$lo got=${samples.low[channel][bin]}")
                        }
                        checked++
                    }
                    if (different > prior) Log.w("WaveCheck", "$mode $region differences=${different-prior}")
                }
                Log.i("WaveCheck", "$mode checked=$checked different=$different maxError=$maxError $stats")
                assertTrue("No direct reader", stats.indexBytes > 0)
                assertTrue(stats.codecs in 1..4)
                errors.add(maxError)
                assertTrue(stats.peakBytes <= 4 * 1024 * 1024)
            } finally {
                session.close()
            }
        }
        assertEquals(listOf(0, 0, 0), errors)
    }

    @Test fun androidMuxedTrackUsesTheIndex() = runBlocking<Unit> {
        val file = File(dir, "60.m4a")
        assumeTrue(file.isFile)
        val target = File.createTempFile("aac-mux", ".m4a", dir)
        val source = android.media.MediaExtractor()
        val muxer = android.media.MediaMuxer(target.path, android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        try {
            source.setDataSource(file.path)
            source.selectTrack(0)
            val track = muxer.addTrack(source.getTrackFormat(0))
            muxer.start()
            val packet = ByteBuffer.allocateDirect(8192)
            val info = android.media.MediaCodec.BufferInfo()
            repeat(640) { id ->
                packet.clear()
                info.set(0, source.readSampleData(packet, 0), aacPtsUs(id.toLong(), 48000),
                    android.media.MediaCodec.BUFFER_FLAG_KEY_FRAME)
                muxer.writeSampleData(track, packet, info)
                source.advance()
            }
            muxer.stop()
        } finally {
            muxer.release()
            source.release()
        }
        val stats = WaveformStats()
        val session = WaveformSession(target.path, WaveformMode.CLASSIC, stats)
        try {
            session.initial(SampleRegion(0, 13500, 1080))
            val detail = session.load(SampleRegion(5000, 5001, 1080), true)
            assertEquals(48, detail.bins)
            assertTrue(detail.hasData())
            assertTrue(stats.indexBytes > 0)
            assertEquals(1, stats.opens)
            assertEquals(0, stats.seeks)
        } finally {
            session.close()
            target.delete()
        }
    }

    @Test fun singlePointPanningReusesPacketsAndBoundsMemory() = runBlocking<Unit> {
        val file = File(dir, "3600.m4a")
        assumeTrue(file.isFile)
        val stats = WaveformStats()
        val reader = WaveformSession(file.path, WaveformMode.SINGLE, stats)
        try {
            val left = SampleRegion(0, 1_080_000, 1080)
            val first = reader.load(left, false)
            val queued = stats.queued
            val right = reader.load(SampleRegion(1000, 1_081_000, 1080), false)
            assertTrue(stats.queued - queued <= 2)
            for (i in 1 until first.bins) assertEquals(first.low[0][i], right.low[0][i - 1])
            reader.load(SampleRegion(1_100_000, 2_180_000, 1080), false)
            assertTrue(stats.peakBytes in 1..4 * 1024 * 1024)
            Log.i("WaveCheck", "pointPanExtra=${stats.queued - 2 * queued} $stats")
        } finally {
            reader.close()
        }
    }

    @Test fun cancelThenZoom() = runBlocking<Unit> {
        val file = File(dir, "3600.m4a")
        assumeTrue(file.isFile)
        val stats = WaveformStats()
        val session = WaveformSession(file.path, WaveformMode.DETAILED, stats)
        try {
            val full = SampleRegion(0, 3_600_000, 1080)
            val first = session.initial(full)
            val worker = launch(Dispatchers.IO) { session.load(full, true) }
            delay(120)
            val start = System.nanoTime()
            withTimeout(3000) { worker.cancelAndJoin() }
            val elapsed = (System.nanoTime() - start) / 1000
            assertTrue(worker.isCancelled)
            val detail = session.load(SampleRegion(1_234_567, 1_234_568, 1080), true)
            assertEquals(48, detail.bins)
            assertTrue(detail.low[0].indices.all { detail.low[0][it] == detail.high[0][it] })
            assertSame(first, session.initial(full))
            assertEquals(1, stats.opens)
            Log.i("WaveCheck", "cancelUs=$elapsed $stats")
        } finally {
            session.close()
        }
    }
}
