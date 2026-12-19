package com.enoogo.materialrecorder.v2.app.home

import android.graphics.Paint
import android.graphics.Path
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import com.enoogo.materialrecorder.v2.audio.WaveformSamples
import kotlin.math.ceil
import kotlin.math.floor

/** Geometry depends on audio and viewport, never on the advancing playhead. */
internal class PlaybackTrace {
    private val paint = Paint()
    private val path = Path()
    private var lines = FloatArray(0)
    private var count = 0
    private var pointRadius = 0f
    private var polyline = false

    private var lastData: WaveformSamples? = null
    private var lastWindow: PlaybackWindow? = null
    private var lastWidth = 0
    private var lastHeight = 0f
    private var lastDensity = 0f

    private fun build(data: WaveformSamples, window: PlaybackWindow, width: Int, height: Float, pad: Float, density: Float) {
        if (data === lastData && window == lastWindow && width == lastWidth &&
            height == lastHeight && density == lastDensity) return
        lastData = data
        lastWindow = window
        lastWidth = width
        lastHeight = height
        lastDensity = density
        count = 0
        path.rewind()
        pointRadius = 0f
        if (width == 0 || window.span <= 0 || window.end <= data.region.startMs ||
            window.start >= data.region.endMs) return
        val start = (window.start * data.rate / 1000.0 - data.firstFrame) / data.framesPerBin
        val span = window.span * data.rate / 1000.0 / data.framesPerBin
        val dx = width / span
        val channelHeight = (height - 2 * pad) / data.channels
        val scale = channelHeight * .47f / 32768f
        polyline = data.stride == 1
        val capacity = (width + 2) * data.channels * 4
        if (lines.size < capacity) lines = FloatArray(capacity)

        for (channel in 0 until data.channels) {
            val center = pad + channelHeight * (channel + .5f)
            val low = data.low[channel]
            val high = data.high[channel]
            if (polyline) {
                // Preserve order even when two or three frames share a pixel. One path per
                // image avoids thousands of separate draw calls for the individual segments.
                var connected = false
                if (dx >= 3 && data.framesPerBin == 1.0) pointRadius = minOf(2.25f * density, dx.toFloat() * .23f)
                var from = maxOf(0, floor(start).toInt()).coerceAtMost(data.bins - 1)
                var last = minOf(ceil(start + span).toInt(), data.bins - 1)
                var lastX = 0f
                var lastY = 0f
                // Compressed packets can be rounded to adjacent frame times. Connect
                // the surrounding real points, without substituting zero-valued audio.
                if (data.single) {
                    while (from > 0 && low[from] > high[from]) from--
                    while (last < data.bins - 1 && low[last] > high[last]) last++
                }
                for (i in from..last) {
                    if (low[i] > high[i]) {
                        if (!data.single) connected = false
                        continue
                    }
                    val x = ((i - start) * dx).toFloat()
                    val y = center - low[i] * scale
                    if (!connected && data.single && x > 0f) {
                        path.moveTo(0f, y)
                        connected = true
                    }
                    if (connected) path.lineTo(x, y) else path.moveTo(x, y)
                    connected = true
                    lastX = x
                    lastY = y
                    if (pointRadius > 0 && x >= 0f && x < width) {
                        lines[count++] = x
                        lines[count++] = y
                    }
                }
                if (data.single && connected && lastX < width) path.lineTo(width.toFloat(), lastY)
            } else {
                var previousLow = Short.MIN_VALUE
                var previousHigh = Short.MAX_VALUE
                for (pixel in 0 until width) {
                    val first = floor(start + pixel / dx).toInt()
                    if (first !in 0 until data.bins) continue
                    val end = minOf(data.bins, maxOf(first + 1, floor(start + (pixel + 1) / dx).toInt()))
                    var min = Short.MAX_VALUE
                    var max = Short.MIN_VALUE
                    for (i in first until end) {
                        min = minOf(min, low[i])
                        max = maxOf(max, high[i])
                    }
                    // Zoom can stretch one preview bin across many columns. Interpolate
                    // between bin centres instead of stamping a solid rectangle per bin.
                    if (dx > 1 && min <= max) {
                        val offset = start + (pixel + .5) / dx - first - .5
                        val next = first + if (offset < 0) -1 else 1
                        if (next in low.indices && low[next] <= high[next]) {
                            val weight = kotlin.math.abs(offset).coerceAtMost(1.0)
                            min = (min + (low[next] - min) * weight).toInt().toShort()
                            max = (max + (high[next] - max) * weight).toInt().toShort()
                        }
                    }
                    if (min <= max) {
                        // Bridge only the gap between adjacent envelopes. Never invent a
                        // zero crossing, and never connect across unavailable audio.
                        val x = pixel + .5f
                        lines[count++] = x
                        lines[count++] = center - maxOf(max, previousLow) * scale - .5f
                        lines[count++] = x
                        lines[count++] = center - minOf(min, previousHigh) * scale + .5f
                    }
                    previousLow = if (min <= max) min else Short.MIN_VALUE
                    previousHigh = if (min <= max) max else Short.MAX_VALUE
                }
            }
        }
    }

    fun draw(
        scope: DrawScope, data: WaveformSamples, window: PlaybackWindow,
        pad: Float, head: Float, played: Color, pending: Color,
    ) = with(scope) {
        build(data, window, size.width.toInt(), size.height, pad, density)
        val channels = data.channels
        val height = (size.height - 2 * pad) / channels
        for (channel in 0 until channels) {
            val center = pad + height * (channel + .5f)
            drawLine(pending.copy(alpha = .28f), Offset(0f, center), Offset(size.width, center), 1.dp.toPx())
        }
        // With only a handful of overview bins in view even interpolation can
        // paint a solid block. Fade out that layer, leaving the finer cache and
        // centre line intact until the surrounding PCM arrives.
        val visibleBins = window.span * data.rate / (1000.0 * data.framesPerBin)
        val opacity = if (polyline) 1f else
            ((visibleBins - 4) / maxOf(1.0, size.width / 20.0 - 4)).toFloat().coerceIn(0f, 1f)
        if (opacity == 0f) return@with
        val canvas = drawContext.canvas.nativeCanvas
        fun drawRange(left: Float, right: Float, color: Color) {
            if (left >= right) return
            canvas.save()
            canvas.clipRect(left, pad, right, size.height - pad)
            paint.color = color.copy(alpha = color.alpha * opacity).toArgb()
            paint.style = Paint.Style.STROKE
            paint.isAntiAlias = polyline
            if (polyline) {
                paint.strokeWidth = 1.2f * density
                paint.strokeJoin = Paint.Join.ROUND
                paint.strokeCap = Paint.Cap.ROUND
                canvas.drawPath(path, paint)
                if (count > 0) {
                    paint.strokeWidth = pointRadius * 2
                    canvas.drawPoints(lines, 0, count, paint)
                }
            } else if (count > 0) {
                paint.strokeWidth = 1.1f
                paint.strokeCap = Paint.Cap.BUTT
                canvas.drawLines(lines, 0, count, paint)
            }
            canvas.restore()
        }
        val split = head.coerceIn(0f, size.width)
        drawRange(0f, split, played)
        drawRange(split, size.width, pending)
    }
}
