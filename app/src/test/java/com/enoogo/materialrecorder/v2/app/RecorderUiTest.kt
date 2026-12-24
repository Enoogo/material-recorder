package com.enoogo.materialrecorder.v2.app

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import com.enoogo.materialrecorder.v2.app.components.RecordPlaybackPanel
import com.enoogo.materialrecorder.v2.app.home.*
import com.enoogo.materialrecorder.v2.app.info.RecordInfoScreen
import com.enoogo.materialrecorder.v2.app.info.RecordInfoState
import com.enoogo.materialrecorder.v2.app.records.*
import com.enoogo.materialrecorder.v2.app.settings.*
import com.enoogo.materialrecorder.v2.audio.SampleRegion
import com.enoogo.materialrecorder.v2.audio.WaveformSamples
import com.enoogo.materialrecorder.v2.audio.createWavHeader
import com.enoogo.materialrecorder.v2.data.PrefsV2Impl
import com.enoogo.materialrecorder.v2.data.model.WaveformMode
import com.enoogo.materialrecorder.v2.theme.AppTheme
import io.mockk.mockk
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [37], qualifiers = "zh-rCN-w412dp-h892dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RecorderUiTest {
    private val name = "2026-12-15_16-41-52"

    @Test fun thumbFollowsFingerAndTrackUsesConfiguredPrecision() {
        for (precision in listOf(1, 10, 37)) checkSlider(precision)
    }

    private fun checkSlider(precision: Int) {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val commits = mutableListOf<Float>()
            val previews = mutableListOf<Float>()
            var starts = 0
            activity.setContent {
                PlaybackSlider(.5f, { commits.add(it) }, onDragStart = { starts++ },
                    onDragProgress = { previews.add(it) }, seekPrecision = precision)
            }
            shadowOf(Looper.getMainLooper()).idle()
            val view = activity.findViewById<View>(android.R.id.content)
            var time = android.os.SystemClock.uptimeMillis()
            fun gesture(x: Float, dx: Float) {
                val down = time
                for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP)) {
                    val event = MotionEvent.obtain(down, time, action,
                        if (action == MotionEvent.ACTION_DOWN) x else x + dx, 44f, 0)
                    view.dispatchTouchEvent(event)
                    event.recycle()
                    time += 16
                    if (action == MotionEvent.ACTION_DOWN) check(previews.isEmpty())
                }
            }
            // Calibrate using two absolute taps on the same Material track.
            gesture(120f, 0f)
            gesture(620f, 0f)
            check(commits.size == 2 && commits[0] < .2f && commits[1] > .7f)
            val px = (commits[1] - commits[0]) / 500
            val center = view.width / 2f
            for ((x, dx, divisor) in listOf(
                Triple(120f, 100f, precision),
                Triple(720f, -10f, precision),
                Triple(120f, 420f, precision), // Cross the thumb without switching modes.
                Triple(center, 80f, 1),
                Triple(center + 9f, -42f, 1),
                Triple(center, -500f, 1),
                Triple(center, 500f, 1),
            )) {
                previews.clear()
                gesture(x, dx)
                val expected = (.5f + dx * px / divisor).coerceIn(0f, 1f)
                check(previews.isNotEmpty() && previews.all { kotlin.math.abs(it - expected) < .00001f })
                check(kotlin.math.abs(commits.last() - expected) < .00001f)
            }
            check(starts == 7 && commits.size == 9)
        }
    }

    @Test fun pinchChangesWindowWithoutSeeking() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            var window = PlaybackWindow(60000)
            val actions = mutableListOf<HomeScreenAction>()
            activity.setContent {
                AppTheme(darkTheme = false) {
                    PlaybackWaveform(Modifier.fillMaxSize(), HomeScreenState(
                        waveformState = getTestWaveformData(30000)
                    ), window, { window = it }, { actions.add(it) })
                }
            }
            shadowOf(Looper.getMainLooper()).idle()
            val view = activity.findViewById<View>(android.R.id.content)
            val start = android.os.SystemClock.uptimeMillis()
            var time = start
            fun touch(action: Int, vararg xs: Float) {
                val props = Array(xs.size) { i -> MotionEvent.PointerProperties().apply {
                    id = i
                    toolType = MotionEvent.TOOL_TYPE_FINGER
                } }
                val coords = Array(xs.size) { i -> MotionEvent.PointerCoords().apply {
                    x = xs[i]
                    y = 300f
                    pressure = 1f
                } }
                val event = MotionEvent.obtain(start, time, action, xs.size, props, coords,
                    0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
                view.dispatchTouchEvent(event)
                event.recycle()
                time += 16
            }
            touch(MotionEvent.ACTION_DOWN, 300f)
            touch(MotionEvent.ACTION_POINTER_DOWN or (1 shl 8), 300f, 500f)
            // Midpoint moves from 400 to 300. The initial midpoint stays fixed on the timeline.
            touch(MotionEvent.ACTION_MOVE, 100f, 500f)
            val expectedStart = Math.round(30000f * 400 / view.width)
            check(window.start == expectedStart.toLong()) { window.toString() }
            check(window.span == 30000L) { window.toString() }
            touch(MotionEvent.ACTION_MOVE, 300f, 500f)
            touch(MotionEvent.ACTION_POINTER_UP or (1 shl 8), 300f, 500f)
            touch(MotionEvent.ACTION_UP, 300f)
            check(window.span == 60000L)
            check(actions.isEmpty())
        }
    }

    @Test fun waveformModes() = render("waveform-modes", false, 670) {
        Surface(Modifier.fillMaxSize()) {
            androidx.compose.foundation.layout.Column {
                WaveformSettings(WaveformMode.CLASSIC) {}
                PlaybackSettings(realtime = true, precision = 10) {}
            }
        }
    }

    @Test fun zoomOutDoesNotTurnOneOverviewPeakIntoASolidRectangle() {
        // An hour at 48 kHz has multi-second bins. During a pinch, a 100 ms
        // window can fall entirely inside a single loud bin before IO finishes.
        val duration = 3_600_000L
        val samples = WaveformSamples(SampleRegion(0, duration, 1080), 48000, 1)
        samples.low[0].fill(-30000)
        samples.high[0].fill(30000)
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            activity.setContent {
                AppTheme(darkTheme = false) {
                    Surface {
                        PlaybackWaveform(Modifier.fillMaxSize(), HomeScreenState(),
                            PlaybackWindow(duration, 1000, 100), {}, {}, previewSamples = samples)
                    }
                }
            }
            val image = capture(activity, "zoom-out-fallback", 400)
            // The area below the caption should match the same column inside
            // the would-be rectangle. A translucent block is still a flash.
            val changed = (20..800).count { x -> image.getPixel(x, 52) != image.getPixel(x, 120) }
            check(changed < 10) { "Overview peak filled $changed columns" }
        }
    }

    @Test fun intermediateTraceIsConnected() {
        // Exercise both sides of the polyline/envelope boundary on an 824 px canvas.
        for (ms in listOf(21L, 40L, 62L, 84L)) {
            val samples = WaveformSamples(SampleRegion(0, ms, 824), 48000, 1)
            val pcm = ShortArray((48 * ms).toInt()) { (24000 * sin(2 * PI * it / 88)).toInt().toShort() }
            samples.addFrames(pcm, 0, pcm.size)
            Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
                val activity = controller.get()
                activity.setContent {
                    AppTheme(darkTheme = false) {
                        Surface {
                            PlaybackWaveform(Modifier.fillMaxSize(), HomeScreenState(),
                                PlaybackWindow(ms), {}, {}, previewSamples = samples)
                        }
                    }
                }
                val image = capture(activity, "trace-$ms", 400)
                // A steep adjacent slope must touch the previous column, including on the
                // envelope path. Ignore the horizontal grid line and the three grid ticks.
                var gaps = 0
                var previous = emptyList<Int>()
                for (x in 8 until 816) {
                    val ys = (70..330).filter { y ->
                        val rgb = image.getPixel(x, y)
                        android.graphics.Color.red(rgb) < 150 && android.graphics.Color.green(rgb) < 170
                    }
                    if (ys.isEmpty() || (previous.isNotEmpty() &&
                            (ys.first() > previous.last() + 1 || previous.first() > ys.last() + 1))) gaps++
                    previous = ys
                }
                check(gaps <= 2) { "$ms ms has $gaps gaps" }
            }
        }
    }

    @Test fun listPlayerDrawsFromFileWithoutStoredAmplitudes() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val pcm = ByteBuffer.allocate(96000).order(ByteOrder.LITTLE_ENDIAN)
            repeat(48000) {
                val peak = 16000 + 10500 * sin(it * .001) * sin(it * .00048)
                pcm.putShort((peak * sin(it * .2)).toInt().toShort())
            }
            val wav = File(activity.cacheDir, "list.wav")
            wav.writeBytes(createWavHeader(96000, 96036, 48000, 1, 96000) + pcm.array())
            val state = HomeScreenState(recordId = 7, recordPath = wav.path, recordSampleRate = 48000,
                waveformState = getTestWaveformData(500).copy(durationMills = 1000, durationSample = 0,
                    waveformData = intArrayOf()), time = "00:00", recordName = name, startTime = "00:00",
                progress = .5f, endTime = "00:01")
            // Use a local frame clock. Robolectric resets the Choreographer between
            // activities, while the shared AndroidUiDispatcher can retain stale callbacks.
            val clock = BroadcastFrameClock()
            val recomposer = Recomposer(Dispatchers.Main.immediate)
            val runner = CoroutineScope(Dispatchers.Main.immediate + clock).launch {
                recomposer.runRecomposeAndApplyChanges()
            }
            activity.setContent(parent = recomposer) {
                AppTheme(darkTheme = false) {
                    Surface {
                        RecordPlaybackPanel(Modifier.fillMaxSize(), state,
                            onSeekStart = {}, onSeekProgress = {}, onSeekEnd = {}, onPlayClick = {},
                            onStopClick = {}, onPauseClick = {})
                    }
                }
            }
            try {
                // Require dense audio across the strip, not just the playhead or baseline.
                for (attempt in 1..90) {
                    Snapshot.sendApplyNotifications()
                    clock.sendFrame(attempt * 16_000_000L)
                    val image = capture(activity, "list-player", 640)
                    val rows = (168..243).count { y ->
                        (24..800 step 8).count { x -> android.graphics.Color.red(image.getPixel(x, y)) < 150 } > 75
                    }
                    if (rows > 20) return
                    Thread.sleep(10)
                }
                error("List waveform did not render")
            } finally {
                recomposer.cancel()
                runner.cancel()
            }
        }
    }

    @Test fun sampleDetail() = render("samples", false, 400) {
        val samples = androidx.compose.runtime.remember {
            val pcm = ByteBuffer.allocate(48 * 2).order(ByteOrder.LITTLE_ENDIAN)
            repeat(48) {
                val phase = 2 * PI * it / 48
                pcm.putShort((21000 * sin(phase * 2) + 6900 * sin(phase * 5)).toInt().toShort())
            }
            pcm.flip()
            WaveformSamples(SampleRegion(23000, 23001, 1024), 48000, 1).apply { append(pcm, 23000000) }
        }
        Surface {
            PlaybackWaveform(Modifier.fillMaxSize(), HomeScreenState(waveformState = getTestWaveformData(23000)),
                PlaybackWindow(60000, 23000, 1), {}, {}, previewSamples = samples)
        }
    }

    @Test fun address() = render("address", false) {
        RecordInfoScreen({}, RecordInfoState(
            id = 1, name = name, format = "wav", duration = 58728, size = 5637888,
            location = "Music/records/$name.wav", created = 1797324112000, sampleRate = 48000,
            channelCount = 1, bitrate = 0, amps = TEST_WAVEFORM_DATA, authorName = "Material Recorder",
            description = "午后练琴", address = "上海市黄浦区人民大道"
        ))
    }

    @Test fun playback() = render("playback", false) {
        val samples = androidx.compose.runtime.remember {
            WaveformSamples(SampleRegion(0, TEST_WAVEFORM_DATA_DURATION_MILLS, 824), 48000, 1).apply {
                for (i in 0 until bins) {
                    val peak = TEST_WAVEFORM_DATA[i * TEST_WAVEFORM_DATA.size / bins]
                    high[0][i] = peak.toShort()
                    low[0][i] = (-peak * .85).toInt().toShort()
                }
            }
        }
        HomeScreen({}, {}, {}, {}, HomeScreenState(
            waveformState = getTestWaveformData(23000), isShowWaveform = true,
            startTime = "00:00", endTime = "00:59", time = "00:23", progress = 23f / 59,
            recordName = name, recordDescription = name, recordFormat = "wav",
            recordInfo = "5.6 MB · WAV · 48 kHz", showPause = true, showStop = true,
            markers = com.enoogo.materialrecorder.v2.app.home.ClipMarkers(12500, 37500), looping = true
        ), MutableSharedFlow(), {}, previewSamples = samples)
    }

    @Test fun recording() = render("recording", true) {
        HomeScreen({}, {}, {}, {}, HomeScreenState(
            waveformState = getTestRecordingWaveformData(15000).copy(
                waveformData = TEST_WAVEFORM_DATA, waveformDataOffset = 0
            ), isShowWaveform = true,
            bottomBarState = BottomBarState.RECORDING, time = "00:15",
            recordName = androidx.compose.ui.res.stringResource(com.enoogo.materialrecorder.R.string.recording_progress),
            recordInfo = "WAV · 48 kHz"
        ), MutableSharedFlow(), {})
    }

    @Test fun library() = render("library", false) {
        val entries = listOf(
            RecordListItem(1, name, "5.6 MB · WAV · 48 kHz", "00:59", 3, true, name, "wav"),
            RecordListItem(2, "项目会议", "23 MB · WAV · 48 kHz", "04:00", 2, false, "下周录音计划", "wav"),
            RecordListItem(3, "钢琴练习", "12 MB · WAV · 48 kHz", "02:05", 1, true, "慢速练习", "wav"),
            RecordListItem(4, "清晨的鸟鸣", "4.8 MB · WAV · 48 kHz", "00:50", 0, false, "", "wav")
        )
        RecordsScreen({}, {}, {}, {}, RecordsScreenState(
            recordsMap = linkedMapOf("今天" to entries.take(2), "昨天" to entries.drop(2))
        ), null, {}, HomeScreenState(), {})
    }

    @Test fun durations() = render("durations", false, 440) { activity ->
        val model = androidx.compose.runtime.remember {
            SettingsViewModel(
                PrefsV2Impl(activity), mockk(relaxed = true), mockk(relaxed = true),
                mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
                Dispatchers.Unconfined, Dispatchers.Unconfined, activity
            ).apply {
                for (mode in WaveformMode.entries) {
                    onAction(SettingsScreenAction.SetWaveformMode(mode))
                    check(state.value.waveformMode == mode && PrefsV2Impl(activity).waveformMode == mode)
                }
                onAction(SettingsScreenAction.SetSeekPrecision(17))
                onAction(SettingsScreenAction.SetRealtimeWaveform(false))
                onAction(SettingsScreenAction.SetPreRecordSeconds(23))
                val saved = PrefsV2Impl(activity)
                check(state.value.seekPrecision == 17 && saved.seekPrecision == 17)
                check(!state.value.realtimeWaveform && !saved.realtimeWaveform)
                check(state.value.preRecordSeconds == 23 && saved.preRecordSeconds == 23)
                onAction(SettingsScreenAction.SetAutoStop(true))
                onAction(SettingsScreenAction.SetAutoStopMinutes(150))
            }
        }
        val state = model.state.value
        check(state.autoStopEnabled && state.autoStopMinutes == 150)
        check(state.maxRecordingDurationMinutes == 120)
        Surface(Modifier.fillMaxSize()) {
            androidx.compose.foundation.layout.Column {
                MaxDurationSettingRow(state.maxRecordingDurationMinutes, model::onAction)
                AutoStopSettings(state, model::onAction)
            }
        }
    }

    @Test fun preRecording() = render("pre-recording", false, 442) { activity ->
        val model = androidx.compose.runtime.remember {
            SettingsViewModel(
                PrefsV2Impl(activity), mockk(relaxed = true), mockk(relaxed = true),
                mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
                Dispatchers.Unconfined, Dispatchers.Unconfined, activity
            )
        }
        Surface(Modifier.fillMaxSize()) {
            androidx.compose.foundation.layout.Column {
                PreRecordingSettings(model.state.value,
                    com.enoogo.materialrecorder.app.tile.RecordingTileState.Status(preRecording = true), model::onAction)
            }
        }
    }

    @Test fun destination() = render("destination", false, 494) { activity ->
        val state = androidx.compose.runtime.remember {
            SettingsViewModel(
                PrefsV2Impl(activity), mockk(relaxed = true), mockk(relaxed = true),
                mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
                Dispatchers.Unconfined, Dispatchers.Unconfined, activity
            ).state.value
        }
        Surface(Modifier.fillMaxSize()) {
            DestinationSettings(state, {})
        }
    }

    @Test fun settings() = render("settings", true) { activity ->
        val state = androidx.compose.runtime.remember {
            SettingsViewModel(
                PrefsV2Impl(activity), mockk(relaxed = true), mockk(relaxed = true),
                mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
                Dispatchers.Unconfined, Dispatchers.Unconfined, activity
            ).state.value
        }
        SettingsScreen({}, {}, {}, state, {})
    }

    @Test
    @Config(application = com.enoogo.materialrecorder.ARApplication::class)
    fun welcome() {
        Robolectric.buildActivity(HomeActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            check(activity.prefs.isFirstRun)
            check(activity.getString(com.enoogo.materialrecorder.R.string.app_name) == "Material Recorder")
            capture(activity, "welcome")
        }
    }

    private fun render(name: String, dark: Boolean, height: Int = 1784, content: @Composable (ComponentActivity) -> Unit) {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            activity.setContent {
                AppTheme(darkTheme = dark) { content(activity) }
            }
            capture(activity, name, height)
        }
    }

    private fun capture(activity: ComponentActivity, name: String, height: Int = 1784): Bitmap {
        shadowOf(Looper.getMainLooper()).idle()
        val view = activity.findViewById<View>(android.R.id.content)
        fun exact(px: Int) = View.MeasureSpec.makeMeasureSpec(px, View.MeasureSpec.EXACTLY)
        view.measure(exact(824), exact(height))
        view.layout(0, 0, 824, height)
        val bitmap = Bitmap.createBitmap(824, height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val background = bitmap.getPixel(0, 0)
        assertNotEquals(0, background)
        check((0 until height step 2).any { y ->
            (12 until 812 step 8).any { x -> bitmap.getPixel(x, y) != background }
        })
        System.getenv("RECORDER_PREVIEW_DIR")?.let { dir ->
            File(dir, "$name.png").outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        return bitmap
    }
}
