package com.enoogo.materialrecorder.v2.audio

import android.util.Log
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Surface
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Time to the end of the first Canvas draw with a recording-wide preview. Excludes navigation,
 * display scanout and library queries. Both readers share the same Compose surface and file. */
@RunWith(AndroidJUnit4::class)
class WaveformDrawBenchmark {
    private data class Render(val samples: WaveformSamples?, val drawn: CountDownLatch = CountDownLatch(1))
    @Test fun drawOverview() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("drawBench") == "true")
        val dir = InstrumentationRegistry.getInstrumentation().targetContext.filesDir
        val log = File(dir, "draw.txt")
        log.writeText("")
        val content = mutableStateOf(Render(null))
        ActivityScenario.launch(HomeActivity::class.java).use { activity ->
            activity.onActivity { host ->
                host.setContent {
                    AppTheme(darkTheme = false) {
                        Surface {
                            val state = content.value
                            val samples = state.samples
                            PlaybackWaveform(
                                Modifier.fillMaxWidth().height(180.dp).drawWithContent {
                                    drawContent()
                                    state.drawn.countDown()
                                },
                                HomeScreenState(), PlaybackWindow(samples?.region?.endMs ?: 1000L),
                                {}, {}, previewSamples = samples
                            )
                        }
                    }
                }
            }
            assertTrue(content.value.drawn.await(8, TimeUnit.SECONDS))
            for (round in 1..3) for (seconds in listOf(60L, 600L, 3600L, 7200L)) {
                for (source in if (round == 2) listOf("wav", "direct", "platform") else listOf("platform", "direct", "wav")) {
                    val file = File(dir, "$seconds." + if (source == "wav") "wav" else "m4a")
                    val reader = WaveformSession(file.path, stats = WaveformStats(platformOnly = source == "platform"))
                    val region = SampleRegion(0, seconds * 1000, 1080)
                    val blank = Render(null)
                    activity.onActivity { content.value = blank }
                    assertTrue(blank.drawn.await(5, TimeUnit.SECONDS))
                    val start = System.nanoTime()
                    val first = runBlocking(Dispatchers.IO) { reader.initial(region) }
                    val render = Render(first)
                    activity.onActivity { content.value = render }
                    assertTrue(render.drawn.await(5, TimeUnit.SECONDS))
                    val us = (System.nanoTime() - start) / 1000
                    runBlocking { reader.close() }
                    val line = "round=$round seconds=$seconds reader=$source drawUs=$us"
                    log.appendText(line + "\n")
                    Log.i("WaveDraw", line)
                }
            }
        }
    }
}
