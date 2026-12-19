package com.enoogo.materialrecorder.v2.app.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.enoogo.materialrecorder.v2.audio.SampleRegion
import com.enoogo.materialrecorder.v2.audio.WaveformSamples
import com.enoogo.materialrecorder.v2.data.model.WaveformMode

internal fun WaveformMode.refine(span: Long, compact: Boolean) =
    this != WaveformMode.SINGLE && (span <= 60_000 || this == WaveformMode.DETAILED && !compact)

/** Keep enough PCM on both sides to survive the first frames of a pinch out.
 * Snap to a power of two so a stream of pointer events rarely needs another read. */
internal fun PlaybackWindow.surround(width: Int): SampleRegion? {
    if (span <= 0 || width <= 0) return null
    val step = java.lang.Long.highestOneBit(span) * 2
    val center = (start + span / 2) / step * step
    val left = maxOf(0, center - step)
    val right = minOf(duration, center + 2 * step)
    if (left == 0L && right == duration) return null
    return SampleRegion(left, right, width.coerceAtMost(384))
}

/** The base covers the whole screen. Finer cached data can replace just its own
 * interval while the new viewport is being read. All arrays are immutable. */
internal class WaveformViews(private val duration: Long) {
    private var overview by mutableStateOf<WaveformSamples?>(null)
    private var recent by mutableStateOf<List<WaveformSamples>>(emptyList())
    var surround by mutableStateOf<WaveformSamples?>(null)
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
        surround?.let {
            if (it.region.startMs <= window.start && it.region.endMs >= window.end &&
                it.framesPerBin < (overview?.framesPerBin ?: Double.MAX_VALUE)) best = it
        }
        for (data in recent) {
            if (data.region.startMs > window.start || data.region.endMs < window.end) continue
            if (data.single && data.region.startMs == window.start && data.region.endMs == window.end) return data
            val prior = best
            if (prior == null || data.framesPerBin < prior.framesPerBin ||
                data.framesPerBin == prior.framesPerBin &&
                data.region.endMs - data.region.startMs < prior.region.endMs - prior.region.startMs) {
                best = data
            }
        }
        return best
    }

    fun detail(window: PlaybackWindow, base: WaveformSamples, width: Int): WaveformSamples? {
        if (base.single || base.stride == 1 || base.stride * width.toDouble() <= window.span * base.rate / 1000.0)
            return null
        return recent.filter { it.framesPerBin < base.framesPerBin &&
            it.region.startMs < window.end && it.region.endMs > window.start }
            .maxByOrNull { minOf(it.region.endMs, window.end) - maxOf(it.region.startMs, window.start) }
    }
}
