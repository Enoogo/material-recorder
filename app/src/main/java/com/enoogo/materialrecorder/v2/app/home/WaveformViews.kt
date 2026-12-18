package com.enoogo.materialrecorder.v2.app.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.enoogo.materialrecorder.v2.audio.SampleRegion
import com.enoogo.materialrecorder.v2.audio.WaveformSamples
import com.enoogo.materialrecorder.v2.data.model.WaveformMode

internal fun WaveformMode.refine(span: Long, compact: Boolean) =
    this != WaveformMode.SINGLE && (span <= 60_000 || this == WaveformMode.DETAILED && !compact)

/** Main-thread display cache. Only ever present a view that covers the WHOLE screen.
 * A pinched-in region cannot replace the recording-wide fallback on a zoom out.
 * Entries share the immutable arrays produced by WaveformSession. */
internal class WaveformViews(private val duration: Long) {
    private var overview by mutableStateOf<WaveformSamples?>(null)
    private var recent by mutableStateOf<List<WaveformSamples>>(emptyList())
    val hasOverview get() = overview != null

    fun contains(region: SampleRegion) =
        overview?.let { it.region == region && !it.partialPoints } == true ||
            recent.any { it.region == region && !it.partialPoints }

    fun publish(data: WaveformSamples) {
        val region = data.region
        if (region.startMs == 0L && region.endMs == duration) {
            val previous = overview
            if (previous == null || region.columns >= previous.region.columns || data.single) overview = data
        } else {
            val rest = recent.filter { it.region != region }
            recent = listOf(data) + rest.take(7)
        }
    }

    fun covering(window: PlaybackWindow): WaveformSamples? {
        var best = overview
        for (data in recent) {
            if (data.region.startMs > window.start || data.region.endMs < window.end) continue
            if (data.region.startMs == window.start && data.region.endMs == window.end) return data
            if (best == null || data.framesPerBin < best.framesPerBin ||
                data.framesPerBin == best.framesPerBin &&
                data.region.endMs - data.region.startMs < best.region.endMs - best.region.startMs) {
                best = data
            }
        }
        return best
    }
}
