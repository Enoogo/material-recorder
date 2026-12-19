package com.enoogo.materialrecorder.v2.audio

import android.os.Process
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.enoogo.materialrecorder.v2.data.model.WaveformMode
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Opt-in only. Use the same files, device, APK variant and window sequence for both runs. */
@RunWith(AndroidJUnit4::class)
class WaveformBenchmark {
    private val root get() = InstrumentationRegistry.getInstrumentation().targetContext.filesDir
    private val args get() = InstrumentationRegistry.getArguments()
    private fun now() = System.nanoTime() / 1000
    private fun memory() = File("/proc/self/status").useLines { lines ->
        lines.filter { it.startsWith("VmHWM:") || it.startsWith("VmRSS:") }
            .joinToString(" ") { it.substringBefore(":") + "=" + it.substringAfter(":").trim().substringBefore(" ") }
    }

    @Test fun benchmark() = runBlocking {
        val name = args.getString("bench")
        assumeTrue(name != null && name.matches(Regex("[a-zA-Z0-9]+")))
        val log = File(root, "$name.txt")
        log.writeText("")
        fun report(line: String) {
            Log.i("WaveBench", line)
            log.appendText(line + "\n")
        }
        val seconds = args.getString("durations", "60,600,3600,7200").split(",").map { it.toLong() }
        for (phase in args.getString("phases", "browse,single,exact").split(",")) {
            for (sec in seconds) for (ext in listOf("wav", "m4a")) {
                val file = File(root, "$sec.$ext")
                check(file.isFile)
                val stats = WaveformStats(platformOnly = args.getString("platform") == "true")
                val mode = when (phase) {
                    "single" -> WaveformMode.SINGLE
                    "exact" -> WaveformMode.DETAILED
                    else -> WaveformMode.CLASSIC
                }
                val full = SampleRegion(0, sec * 1000, 1080)
                val session = WaveformSession(file.path, mode, stats)
                val cpu = Process.getElapsedCpuTime()
                val start = now()
                fun result(stage: String, extra: String) {
                    report("file=$sec.$ext phase=$stage $extra wallUs=${now()-start} cpuMs=${Process.getElapsedCpuTime()-cpu} ${memory()} $stats")
                }
                try {
                    if (phase == "exact") {
                        val exact = withTimeoutOrNull(300_000) { session.load(full, true) }
                        result(phase, "exactUs=${if (exact == null) -1 else now()-start} hash=${exact?.low?.contentDeepHashCode()}_${exact?.high?.contentDeepHashCode()}")
                        continue
                    }
                    val initial = session.initial(full)
                    val first = now() - start
                    val middle = session.intermediate(full)?.let { session.load(it, false) }
                    val mid = now() - start
                    val fine = session.load(full, false)
                    val ready = now() - start
                    fun filled(data: WaveformSamples) = data.low[0].indices.count { data.low[0][it] <= data.high[0][it] }
                    result(phase, "firstUs=$first midUs=$mid midBins=${middle?.bins ?: 0} fineUs=$ready filled=${filled(initial)}/${initial.bins},${filled(fine)}/${fine.bins}")
                    if (phase == "single") continue
                    val center = sec * 500
                    val zoom = now()
                    val deep = session.load(SampleRegion(center, center + 1, 1080), false)
                    val zoomUs = now() - zoom
                    check(deep.hasData())
                    val begin = now()
                    val windows = List(12) { i ->
                        val left = center + i * 125L
                        SampleRegion(left, left + 2000, 1080)
                    }
                    windows.forEach { check(session.load(it, false).hasData()) }
                    val pans = now() - begin
                    val hit = now()
                    repeat(10) { windows.forEach { session.load(it, false) } }
                    result("pan", "zoomUs=$zoomUs panUs=$pans cache120Us=${now()-hit}")
                } finally {
                    session.close()
                }
            }
        }
    }
}
