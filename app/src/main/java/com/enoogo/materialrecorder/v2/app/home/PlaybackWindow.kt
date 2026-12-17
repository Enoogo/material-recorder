package com.enoogo.materialrecorder.v2.app.home

import kotlin.math.roundToLong

/** All controls share this interval in absolute recording milliseconds. */
internal data class PlaybackWindow(val duration: Long, val start: Long = 0, val span: Long = duration) {
    val end get() = start + span

    fun fraction(time: Long) = (time - start) / span.coerceAtLeast(1).toFloat()

    fun time(fraction: Float) = start + (span * fraction.coerceIn(0f, 1f).toDouble()).roundToLong()

    fun zoom(scale: Float, focus: Float, position: Long): PlaybackWindow {
        if (duration <= 0 || scale <= 0 || !scale.isFinite()) return this
        val width = (span / scale.toDouble()).roundToLong().coerceIn(minOf(100L, duration), duration)
        val left = start + ((span - width) * focus.coerceIn(0f, 1f)).roundToLong()
        // Keep the red playhead in view even if the pinch is near an edge.
        return copy(span = width, start = left.coerceIn(position - width, position).coerceIn(0, duration - width))
    }

    fun follow(position: Long): PlaybackWindow {
        if (position in start..end) return this
        return copy(start = (position - span / 4).coerceIn(0, duration - span))
    }
}

data class ClipMarkers(val first: Long? = null, val second: Long? = null) {
    fun add(position: Long) = ClipMarkers(second ?: first ?: position, if (first == null) null else position)

    // Insertion order decides which point expires. Time order decides what plays.
    val range: LongRange? get() {
        if (first == null || second == null || first == second) return null
        return minOf(first, second)..maxOf(first, second)
    }
}
