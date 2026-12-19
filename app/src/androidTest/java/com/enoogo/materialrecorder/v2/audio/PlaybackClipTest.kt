package com.enoogo.materialrecorder.v2.audio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.toArgb
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.enoogo.materialrecorder.R
import com.enoogo.materialrecorder.audio.player.ExoAudioPlayer
import com.enoogo.materialrecorder.audio.player.PlayerContractNew
import com.enoogo.materialrecorder.exception.AppException
import com.enoogo.materialrecorder.v2.analytics.NoOpAnalyticsTracker
import com.enoogo.materialrecorder.v2.app.HomeActivity
import com.enoogo.materialrecorder.v2.app.home.HomeScreenState
import com.enoogo.materialrecorder.v2.app.home.PlaybackWaveform
import com.enoogo.materialrecorder.v2.app.home.PlaybackWindow
import com.enoogo.materialrecorder.v2.app.settings.SettingsScreenAction
import com.enoogo.materialrecorder.v2.app.settings.WaveformSettings
import com.enoogo.materialrecorder.v2.data.model.WaveformMode
import com.enoogo.materialrecorder.v2.theme.AppTheme
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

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

    @Test fun infoButtonsExplainEachChoiceWithoutSelectingIt() {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val selected = mutableStateOf(WaveformMode.CLASSIC)
        fun match(node: AccessibilityNodeInfo, label: String): AccessibilityNodeInfo? {
            if (node.text?.toString() == label || node.contentDescription?.toString() == label) return node
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                match(child, label)?.let { return it }
            }
            return null
        }
        fun find(label: String): AccessibilityNodeInfo {
            for (i in 0..80) {
                Thread.sleep(50)
                val root = automation.rootInActiveWindow ?: continue
                match(root, label)?.let { return it }
            }
            error("No node for $label")
        }
        fun click(label: String) {
            var node = find(label)
            while (!node.isClickable) node = checkNotNull(node.parent)
            assertTrue(node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        }
        ActivityScenario.launch(HomeActivity::class.java).use { activity ->
            activity.onActivity { host ->
                host.setContent {
                    AppTheme(darkTheme = false) {
                        Surface {
                            Column {
                                WaveformSettings(selected.value) { action ->
                                    selected.value = (action as SettingsScreenAction.SetWaveformMode).mode
                                }
                            }
                        }
                    }
                }
            }
            val rows = listOf(
                Triple(WaveformMode.DETAILED, R.string.waveform_detailed, R.string.waveform_detailed_info),
                Triple(WaveformMode.SINGLE, R.string.waveform_single, R.string.waveform_single_info),
                Triple(WaveformMode.CLASSIC, R.string.waveform_classic, R.string.waveform_classic_info),
            )
            for ((mode, label, help) in rows) {
                val was = selected.value
                val text = context.getString(label)
                click(context.getString(R.string.waveform_mode_info, text))
                find(context.getString(help))
                assertEquals(was, selected.value)
                click(context.getString(R.string.btn_got_it))
                find(context.getString(R.string.waveform_mode_info, text))
                click(text)
                InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                assertEquals(mode, selected.value)
            }
        }
    }

    /** A tiny viewport must never leave empty margins on the first outward frame.
     * Exercise both the actual IO effect and the Compose canvas, not just the decoder. */
    @Test fun outwardZoomCoversBothEdges() {
        val wav = java.io.File(context.filesDir, "hour.wav")
        org.junit.Assume.assumeTrue(wav.isFile)
        val full = PlaybackWindow(3_600_000)
        val viewport = mutableStateOf(full)
        val state = HomeScreenState(recordPath = wav.path, recordSampleRate = 48000)
        val drawn = AtomicLong()
        var waveColor = 0
        ActivityScenario.launch(HomeActivity::class.java).use { activity ->
            activity.onActivity { host ->
                host.setContent {
                    AppTheme(darkTheme = false) {
                        Surface {
                            val window = viewport.value
                            waveColor = MaterialTheme.colorScheme.secondary.toArgb()
                            PlaybackWaveform(Modifier.fillMaxSize().drawWithContent {
                                drawContent()
                                drawn.set(window.span)
                            }, state, window, { viewport.value = it }, {})
                        }
                    }
                }
            }
            fun filled(): Boolean {
                var covered = false
                activity.onActivity { host ->
                    val view = host.findViewById<View>(android.R.id.content)
                    val w = view.width
                    val h = view.height
                    if (w < 10 || h < 10 || drawn.get() != viewport.value.span) return@onActivity
                    val image = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    view.draw(Canvas(image))
                    val y = h / 2 - h / 20
                    covered = listOf(1, 3, 7, 9).all { x ->
                        image.getPixel(w * x / 10, y) == waveColor
                    }
                    image.recycle()
                }
                return covered
            }
            assertTrue("No recording-wide waveform", (0..60).any {
                Thread.sleep(50)
                filled()
            })
            // Allow the cropped view to finish, then expand to a wider uncached region.
            activity.onActivity { viewport.value = PlaybackWindow(full.duration, 1_800_000, 50) }
            Thread.sleep(500)
            for (span in listOf(12_000L, 120_000L, 1_300_000L, full.duration)) {
                activity.onActivity { viewport.value = PlaybackWindow(full.duration, (full.duration - span) / 2, span) }
                assertTrue("Missing draw at $span", (0..100).any {
                    Thread.sleep(10)
                    drawn.get() == span
                })
                assertTrue("Incomplete outward waveform at $span ms", filled())
            }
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
            session.close()
        }
    }

    @Test fun hourLongModesAndOutwardZoom() = runBlocking {
        val region = SampleRegion(0, 3_600_000, 1080)
        val fixtures = listOf("wav", "m4a").map { java.io.File(context.filesDir, "hour.$it") }
        org.junit.Assume.assumeTrue(fixtures.all { it.isFile })
        for (file in fixtures) for (mode in WaveformMode.entries) {
            val session = WaveformSession(file.path, mode)
            val start = android.os.SystemClock.elapsedRealtime()
            val first = session.initial(region)
            val firstMs = android.os.SystemClock.elapsedRealtime() - start
            val view = session.load(region, false)
            val elapsed = android.os.SystemClock.elapsedRealtime() - start
            val filled = view.low[0].indices.count { view.low[0][it] <= view.high[0][it] }
            android.util.Log.i("WaveformTest", "${file.name} $mode first=${firstMs}ms preview=${elapsed}ms filled=$filled/${view.bins}")
            assertTrue("$mode $file has only $filled bins", filled >= view.bins * .99)
            if (mode == WaveformMode.SINGLE) {
                if (file.extension == "wav") assertSame(first, view) else {
                    assertTrue(first.partialPoints)
                    assertTrue(first.high[0].indices.count { first.low[0][it] <= first.high[0][it] } in 30..35)
                    assertEquals(first.low[0].first(), first.high[0].first())
                    assertEquals(first.low[0].last(), first.high[0].last())
                    first.low[0].indices.filter { first.low[0][it] == first.high[0][it] }.forEach {
                        assertEquals(first.low[0][it], view.low[0][it])
                    }
                }
                assertEquals(1080, view.bins)
                assertSame(view, session.load(region, true))
            }
            val detail = session.load(SampleRegion(1_789_053, 1_789_103, 1080), false)
            assertTrue(detail.hasData())
            assertSame(view, session.load(region, false))
            session.close()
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
                val single = WaveformSession(input.path, WaveformMode.SINGLE)
                val points = single.load(SampleRegion(250, duration - 1000, 211), false)
                single.close()
                assertTrue("Missing $extension single points", points.low[0].indices.count {
                    points.low[0][it] == points.high[0][it]
                } >= 209)
                val exact = session.load(overview, true)
                val filled = (0 until preview.bins).count { preview.high[0][it] >= preview.low[0][it] }
                assertTrue("$extension preview covers only $filled of ${preview.bins} bins", filled > preview.bins * .8)
                assertTrue(exact.high[0].takeLast(16).any { it > 0 })
                assertTrue(exact.high[0].take(16).any { it > 0 })
                assertSame(exact, session.load(overview, false))
                session.close()
            }
            val clip = files.newFile("clip-$extension.wav")
            decodeSelection(input.path, 100L..300L, clip)
            assertTrue(clip.length() > 44)
            val reader = WaveformSession(input.path)
            val samples = reader.load(SampleRegion(100, 300, 48000), precise = true)
            val head = reader.load(SampleRegion(0, 500, 48000), precise = true)
            reader.close()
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
