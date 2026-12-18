package com.enoogo.materialrecorder.v2.audio

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.enoogo.materialrecorder.audio.player.ExoAudioPlayer
import com.enoogo.materialrecorder.audio.player.PlayerContractNew
import com.enoogo.materialrecorder.exception.AppException
import com.enoogo.materialrecorder.v2.analytics.NoOpAnalyticsTracker
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

@RunWith(AndroidJUnit4::class)
class PlaybackClipTest {
    @get:Rule val files = TemporaryFolder()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val pcm = ByteArray(96000) { (it % 113).toByte() }

    private fun source() = files.newFile("source.wav").apply {
        writeBytes(createWavHeader(96000, 96036, 16000, 1, 32000) + pcm)
    }

    @Test fun exportReadsExactFrames() = runBlocking {
        val clip = files.newFile("clip.wav")
        decodeSelection(source().path, 751L..1257L, clip)
        assertArrayEquals(pcm.copyOfRange(751 * 32, 1257 * 32), clip.readBytes().drop(44).toByteArray())
    }

    @Test fun zoomReadsSignedStereoSamplesFromNonzeroOffset() = runBlocking {
        val signal = java.nio.ByteBuffer.allocate(48000 * 4 * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        repeat(96000) { frame ->
            signal.putShort((frame % 32768).toShort())
            signal.putShort((-frame % 32768).toShort())
        }
        val file = files.newFile("stereo.wav")
        file.writeBytes(createWavHeader(384000, 384036, 48000, 2, 192000) + signal.array())
        val region = checkNotNull(SampleRegion.forWindow(1351, 1, 2000))
        val samples = WaveformSession(file.path).load(region, precise = true)
        assertEquals(1, samples.stride)
        assertEquals(2, samples.channels)
        assertEquals(48000, samples.rate)
        for (i in 0 until 48) {
            val frame = 1351 * 48 + i
            val index = frame - samples.firstFrame.toInt()
            assertEquals(frame % 32768, samples.low[0][index].toInt())
            assertEquals(-frame % 32768, samples.high[1][index].toInt())
        }
    }

    @Test fun hourLongOverview() = runBlocking {
        val fixtures = listOf("wav", "m4a").map { java.io.File(context.filesDir, "hour.$it") }
        org.junit.Assume.assumeTrue(fixtures.all { it.isFile })
        val region = SampleRegion(0, 3_600_000, 1080)
        for (file in fixtures) {
            val session = WaveformSession(file.path)
            val start = android.os.SystemClock.elapsedRealtime()
            val first = session.initial(region)
            val firstMs = android.os.SystemClock.elapsedRealtime() - start
            val fine = session.load(region, false)
            val fineMs = android.os.SystemClock.elapsedRealtime() - start
            android.util.Log.i("WaveformTest", "${file.name} first=${firstMs}ms fine=${fineMs}ms")
            assertTrue(first.bins < fine.bins)
            for (data in listOf(first, fine)) {
                assertEquals(172_800_000L, data.endFrame)
                val bins = data.high[0]
                assertTrue("Missing beginning", bins.take(data.bins / 8).any { it > 0 })
                assertTrue("Missing middle", bins.drop(data.bins / 2).take(data.bins / 8).any { it > 0 })
                assertTrue("Missing end", bins.takeLast(data.bins / 8).any { it > 0 })
            }
            assertSame(fine, session.initial(region))
            if (file.extension == "wav") {
                val exact = session.load(region, true)
                assertTrue(exact.high[0].all { it > 0 })
                assertTrue(exact.low[0].all { it < 0 })
                android.util.Log.i("WaveformTest", "WAV exact=${android.os.SystemClock.elapsedRealtime() - start}ms")
            }
        }
    }

    @Test fun compressedClip() = runBlocking {
        // Optional codec fixtures installed on the test device.
        for (extension in listOf("m4a", "3gp")) {
            val input = java.io.File(context.filesDir, "test.$extension")
            if (!input.isFile) continue
            val duration = com.enoogo.materialrecorder.audio.AudioDecoder.readRecordInfo(input).duration / 1000
            if (duration > 12_000) {
                val session = WaveformSession(input.path)
                val overview = SampleRegion(0, duration, 640)
                val preview = session.load(overview, false)
                val exact = session.load(overview, true)
                val filled = (0 until preview.bins).count { preview.high[0][it] >= preview.low[0][it] }
                assertTrue("$extension preview covers only $filled of ${preview.bins} bins", filled > preview.bins * .8)
                assertTrue(exact.high[0].takeLast(16).any { it > 0 })
                assertTrue(exact.high[0].take(16).any { it > 0 })
                assertSame(exact, session.load(overview, false))
            }
            val clip = files.newFile("clip-$extension.wav")
            decodeSelection(input.path, 100L..300L, clip)
            assertTrue(clip.length() > 44)
            val samples = WaveformSession(input.path).load(SampleRegion(100, 300, 48000), precise = true)
            val head = WaveformSession(input.path).load(SampleRegion(0, 500, 48000), precise = true)
            assertTrue("$extension missing samples at the beginning", head.low[0].take(500).any { it < 0 })
            assertTrue("$extension missing PCM frames", (0 until head.bins).all {
                head.low[0][it] <= head.high[0][it]
            })
            assertEquals(1, samples.stride)
            assertTrue(samples.low.first().any { it < 0 })
            assertTrue(samples.high.first().any { it > 0 })
            if (extension == "m4a") {
                val tagged = input.copyTo(files.newFile("meta.m4a"), overwrite = true)
                tagged.writeTags("record", description = "note", address = "上海市")
                assertEquals("上海市", tagged.readRecordingAddress())
                assertEquals("note", tagged.readDescription())
            }
        }
    }

    @Test fun repeatsAndReturnsToWholeTrack() {
        lateinit var player: ExoAudioPlayer
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            player = ExoAudioPlayer(context, NoOpAnalyticsTracker())
        }
        val repeats = CountDownLatch(2)
        val beyond = CountDownLatch(1)
        val last = AtomicLong()
        player.addPlayerCallback(object : PlayerContractNew.PlayerCallback {
            override fun onPlayProgress(mills: Long) {
                if (last.getAndSet(mills) > mills + 100) repeats.countDown()
                if (mills > 1450) beyond.countDown()
            }
            override fun onStartPlay() {}
            override fun onPausePlay() {}
            override fun onStopPlay() {}
            override fun onSeek(mills: Long) {}
            override fun onError(throwable: AppException) { throw throwable }
        })
        try {
            player.setLoop(500L..1200L)
            player.play(source().path)
            assertTrue(repeats.await(12, TimeUnit.SECONDS))
            assertEquals(1L, beyond.count)
            player.setLoop(null)
            assertTrue(beyond.await(8, TimeUnit.SECONDS))
        } finally {
            player.release()
        }
    }
}
