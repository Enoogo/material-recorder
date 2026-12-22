package com.enoogo.materialrecorder.v2.audio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Surface
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.enoogo.materialrecorder.v2.app.HomeActivity
import com.enoogo.materialrecorder.v2.app.home.HomeScreenState
import com.enoogo.materialrecorder.v2.app.home.PlaybackWaveform
import com.enoogo.materialrecorder.v2.app.home.PlaybackWindow
import com.enoogo.materialrecorder.v2.theme.AppTheme
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.ceil
import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Opt in with -e gestureBench true and the 60 s fixtures described in benchmarks/1.3.1.
 * Measure successive changed viewport draws, not the decoder alone or display scanout. */
@RunWith(AndroidJUnit4::class)
class WaveformGestureBenchmark {
    private data class Trial(val round: Int, val format: String, val live: Boolean)

    @Test fun pinch() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("gestureBench") == "true")
        val wide = args.getString("wideZoom") == "true"
        val dir = InstrumentationRegistry.getInstrumentation().targetContext.filesDir
        val log = File(dir, "gesture.txt").apply { writeText("") }
        val initial = if (wide) PlaybackWindow(60_000) else PlaybackWindow(60_000, 29_520, 960)
        val window = mutableStateOf(initial)
        val trial = mutableStateOf(Trial(0, "wav", false))
        val times = mutableListOf<Long>()
        var lastSpan = 0L
        var height = 0
        var measuring = false
        ActivityScenario.launch(HomeActivity::class.java).use { activity ->
            lateinit var view: View
            activity.onActivity { host ->
                view = host.findViewById(android.R.id.content)
                host.setContent {
                    AppTheme(darkTheme = false) {
                        Surface {
                            val run = trial.value
                            key(run) {
                                val state = HomeScreenState(
                                    recordPath = File(dir, "zoom.${run.format}").path,
                                    realtimeWaveform = run.live,
                                )
                                val area = window.value
                                PlaybackWaveform(
                                    Modifier.fillMaxWidth().height(200.dp).drawWithContent {
                                        drawContent()
                                        height = size.height.toInt()
                                        if (measuring && area.span != lastSpan) times.add(System.nanoTime())
                                        lastSpan = area.span
                                    },
                                    state, area, { window.value = it }, {},
                                )
                            }
                        }
                    }
                }
            }
            fun snapshot(): Bitmap {
                lateinit var image: Bitmap
                activity.onActivity {
                    image = Bitmap.createBitmap(view.width, height, Bitmap.Config.ARGB_8888)
                    view.draw(Canvas(image))
                }
                return image
            }
            // Warm up both paths, then alternate their order to reduce compilation bias.
            for (round in 0..4) for (format in listOf("wav", "m4a")) {
                for (live in listOf(round % 2 == 1, round % 2 == 0)) {
                    val run = Trial(round, format, live)
                    activity.onActivity {
                        window.value = initial
                        trial.value = run
                    }
                    Thread.sleep(if (round == 0) 1800 else 1100)
                    val done = CountDownLatch(1)
                    val start = SystemClock.uptimeMillis()
                    fun touch(action: Int, distance: Float, count: Int = 2) {
                        val props = Array(count) { i -> MotionEvent.PointerProperties().apply {
                            id = i
                            toolType = MotionEvent.TOOL_TYPE_FINGER
                        } }
                        val coords = Array(count) { i -> MotionEvent.PointerCoords().apply {
                            x = view.width * (.5f + (i - .5f) * distance)
                            y = height / 2f
                            pressure = 1f
                        } }
                        val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action,
                            count, props, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
                        view.dispatchTouchEvent(event)
                        event.recycle()
                    }
                    activity.onActivity {
                        assertEquals(initial.span, lastSpan)
                        times.clear()
                        measuring = true
                        touch(MotionEvent.ACTION_DOWN, .05f, 1)
                        touch(MotionEvent.ACTION_POINTER_DOWN or (1 shl 8), .05f)
                        view.postOnAnimation(object : Runnable {
                            override fun run() {
                                val fraction = ((SystemClock.uptimeMillis() - start) / 2000f).coerceAtMost(1f)
                                touch(MotionEvent.ACTION_MOVE, .05f * 16f.pow(fraction))
                                if (fraction < 1f) view.postOnAnimation(this) else done.countDown()
                            }
                        })
                    }
                    assertTrue(done.await(8, TimeUnit.SECONDS))
                    Thread.sleep(100)
                    activity.onActivity {
                        measuring = false
                        assertEquals(initial.span / 16, lastSpan)
                    }
                    val gaps = times.zipWithNext { a, b -> (b - a) / 1000 }.sorted()
                    assertTrue(gaps.isNotEmpty())
                    // Compare the actual drawn pixels with the final image for this exact
                    // window. Neither software capture is part of the frame measurements.
                    Thread.sleep(600)
                    val held = snapshot()
                    activity.onActivity {
                        touch(MotionEvent.ACTION_POINTER_UP or (1 shl 8), .8f)
                        touch(MotionEvent.ACTION_UP, .8f, 1)
                    }
                    Thread.sleep(850)
                    val released = snapshot()
                    val same = held.sameAs(released)
                    held.recycle()
                    released.recycle()
                    val p95 = gaps[ceil(gaps.size * .95).toInt() - 1]
                    val line = "round=$round format=$format live=$live draws=${times.size} " +
                        "medianUs=${gaps[gaps.size / 2]} p95Us=$p95 gapsOver25ms=${gaps.count { it > 25000 }} heldMatches=$same"
                    log.appendText(line + "\n")
                    Log.i("WaveGesture", line)
                    assertEquals(line, live, same)
                }
            }
        }
    }
}
