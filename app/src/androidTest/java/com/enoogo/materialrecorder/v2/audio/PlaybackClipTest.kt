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

    @Test fun compressedClip() = runBlocking {
        // Optional codec fixtures installed on the test device.
        for (extension in listOf("m4a", "3gp")) {
            val input = java.io.File(context.filesDir, "test.$extension")
            if (!input.isFile) continue
            val clip = files.newFile("clip-$extension.wav")
            decodeSelection(input.path, 100L..300L, clip)
            assertTrue(clip.length() > 44)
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
