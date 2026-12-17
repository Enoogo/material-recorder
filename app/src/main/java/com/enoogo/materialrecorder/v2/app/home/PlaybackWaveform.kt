package com.enoogo.materialrecorder.v2.app.home

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.res.stringResource
import com.enoogo.materialrecorder.R
import com.enoogo.materialrecorder.v2.audio.SampleRegion
import com.enoogo.materialrecorder.v2.audio.WaveformSamples
import com.enoogo.materialrecorder.v2.audio.loadSamples
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import timber.log.Timber
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.enoogo.materialrecorder.AppConstantsV2
import com.enoogo.materialrecorder.util.TimeUtils
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil

internal fun PlaybackWindow.label(time: Long): String {
    return if (span >= 10_000 && time % 1000 == 0L) TimeUtils.formatTimeIntervalHourMinSec2(time)
    else preciseLabel(time)
}

internal fun PlaybackWindow.preciseLabel(time: Long): String =
    TimeUtils.formatTimeIntervalHourMinSec2(time) + String.format(Locale.getDefault(), ".%03d", time % 1000)


@Composable
internal fun PlaybackWaveform(
    modifier: Modifier,
    state: HomeScreenState,
    window: PlaybackWindow,
    changeWindow: (PlaybackWindow) -> Unit,
    onAction: (HomeScreenAction) -> Unit,
    previewSamples: WaveformSamples? = null,
) {
    val requested = SampleRegion.forWindow(window.start, window.span, window.duration)
        ?.takeIf { state.recordPath.isNotBlank() && (window.span < window.duration || window.span <= 500) }
    var loaded by remember(state.recordPath, requested) { mutableStateOf<WaveformSamples?>(null) }
    var failed by remember(state.recordPath, requested) { mutableStateOf(false) }
    LaunchedEffect(state.recordPath, requested) {
        if (requested == null) return@LaunchedEffect
        try {
            if (!requested.exact) delay(70) // Skip intermediate regions during a pinch.
            loaded = withContext(Dispatchers.IO) { loadSamples(state.recordPath, requested) }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (e: Exception) {
            Timber.w(e, "Could not load waveform samples")
            failed = true
        }
    }
    val samples = previewSamples ?: loaded
    val caption = when {
        failed -> stringResource(R.string.samples_missing)
        requested != null && samples == null -> stringResource(R.string.samples_loading)
        samples != null && samples.stride == 1 && window.span <= 100 -> {
            val n = (window.end * samples.rate + 999) / 1000 - (window.start * samples.rate + 999) / 1000
            stringResource(R.string.samples_info, samples.rate, n)
        }
        else -> null
    }
    val current by rememberUpdatedState(window)
    val position by rememberUpdatedState(state.waveformState.progressMills)
    val colors = MaterialTheme.colorScheme
    val amplitudes = state.waveformState.waveformData
    Canvas(modifier.clipToBounds().pointerInput(window.duration) {
        awaitEachGesture {
            val down = awaitFirstDown()
            var view = current
            val anchor = position
            val initial = view
            var target = anchor
            var pinch = false
            var pinchScale = 1f
            var dragging = false
            do {
                val event = awaitPointerEvent()
                val pressed = event.changes.filter { it.pressed }
                if (pressed.size >= 2) {
                    pinch = true
                    val focus = event.calculateCentroid().x / size.width
                    if (focus.isFinite()) {
                        // Round once from the original span, otherwise a slow pinch stalls below 20 ms.
                        pinchScale = (pinchScale * event.calculateZoom()).coerceIn(
                            initial.span.toFloat() / initial.duration.coerceAtLeast(1),
                            initial.span.coerceAtLeast(1).toFloat()
                        )
                        view = initial.zoom(pinchScale, focus, position)
                        changeWindow(view)
                    }
                    pressed.forEach { it.consume() }
                } else if (!pinch) {
                    val point = event.changes.first()
                    val dx = point.position.x - down.position.x
                    if (!dragging && abs(dx) > viewConfiguration.touchSlop) {
                        dragging = true
                        onAction(HomeScreenAction.OnSeekStart)
                    }
                    if (dragging) {
                        // Drag the enlarged strip under the playhead to reach adjacent sections.
                        if (initial.span < initial.duration) {
                            val delta = (dx / size.width * initial.span).toLong()
                            target = (anchor - delta).coerceIn(0, initial.duration)
                            view = initial.copy(start = (initial.start - delta)
                                .coerceIn(0, initial.duration - initial.span))
                            changeWindow(view)
                        } else {
                            target = view.time(point.position.x / size.width)
                        }
                        onAction(HomeScreenAction.OnSeekProgress(target))
                        point.consume()
                    } else if (pressed.isEmpty() && !point.isConsumed) {
                        target = view.time(point.position.x / size.width)
                        onAction(HomeScreenAction.OnSeekEnd(target))
                    }
                }
            } while (pressed.isNotEmpty())
            if (dragging) onAction(HomeScreenAction.OnSeekEnd(target))
        }
    }) {
        val w = size.width
        val h = size.height
        val mid = h / 2
        val pad = 24.dp.toPx()
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colors.onSurfaceVariant.toArgb()
            textSize = 11.sp.toPx()
            textAlign = Paint.Align.CENTER
        }
        val divisions = (w / 90.dp.toPx()).toInt().coerceIn(2, 10)
        for (i in 1 until divisions) {
            val ratio = i.toFloat() / divisions
            val x = ratio * w
            drawLine(colors.outlineVariant, Offset(x, pad), Offset(x, h - pad))
            val label = if (window.span < 10) {
                String.format(Locale.getDefault(), "+%.2f ms", window.span * ratio)
            } else window.label(window.time(ratio))
            drawContext.canvas.nativeCanvas.drawText(label, x, h - 5.dp.toPx(), textPaint)
        }
        state.markers.range?.let {
            val left = window.fraction(it.first).coerceIn(0f, 1f) * w
            val right = window.fraction(it.last).coerceIn(0f, 1f) * w
            drawRect(colors.tertiary.copy(alpha = if (state.looping) .22f else .10f),
                Offset(left, pad), Size(right - left, h - 2 * pad))
        }
        val head = window.fraction(position).coerceIn(0f, 1f) * w
        if (samples != null) {
            drawSamples(samples, window, pad, head, colors.primary, colors.secondary)
        } else if (requested == null || failed) {
            val step = 1.5.dp.toPx()
            val count = ceil(w / step).toInt().coerceAtLeast(1)
            val samplesPerMs = amplitudes.size.toDouble() / window.duration.coerceAtLeast(1)
            fun index(i: Int) = ((window.start + window.span * (i.toDouble() / count)) * samplesPerMs).toInt()
            for (i in 0 until count) {
                val from = index(i)
                val endExclusive = maxOf(from + 1, index(i + 1)).coerceAtMost(amplitudes.size)
                var peak = 0
                for (j in from until endExclusive) peak = maxOf(peak, amplitudes[j])
                val amp = 1f + peak / AppConstantsV2.WAVEFORM_AMPLITUDE_MAX_VALUE * (mid - pad)
                val x = i * step
                drawLine(if (x <= head) colors.primary else colors.secondary.copy(alpha = .65f),
                    Offset(x, mid - amp), Offset(x, mid + amp), step * .76f)
            }
        }
        if (caption != null) {
            textPaint.textSize = 12.sp.toPx()
            drawContext.canvas.nativeCanvas.drawText(caption, w / 2, pad - 5.dp.toPx(), textPaint)
        }
        textPaint.color = colors.tertiary.toArgb()
        textPaint.isFakeBoldText = true
        listOf(state.markers.first, state.markers.second).forEachIndexed { i, time ->
            if (time != null && time in window.start..window.end) {
                val x = window.fraction(time) * w
                drawLine(colors.tertiary, Offset(x, pad), Offset(x, h - pad), 3.dp.toPx())
                drawContext.canvas.nativeCanvas.drawText(if (i == 0) "A" else "B",
                    x.coerceIn(8.dp.toPx(), w - 8.dp.toPx()), pad - 4.dp.toPx(), textPaint)
            }
        }
        drawLine(Color(0xFFEF4444), Offset(head, pad), Offset(head, h - pad), 2.dp.toPx())
    }
}

/** Draw signed samples independently. Never mirror the positive peak into the negative half. */
private fun DrawScope.drawSamples(
    data: WaveformSamples,
    window: PlaybackWindow,
    pad: Float,
    head: Float,
    played: Color,
    pending: Color,
) {
    val start = (window.start * data.rate / 1000.0 - data.firstFrame) / data.stride
    val span = window.span * data.rate / 1000.0 / data.stride
    val dx = (size.width / span).toFloat()
    val height = (size.height - 2 * pad) / data.channels
    for (channel in 0 until data.channels) {
        val center = pad + height * (channel + .5f)
        val scale = height * .47f / 32768f
        val low = data.low[channel]
        val high = data.high[channel]
        drawLine(pending.copy(alpha = .28f), Offset(0f, center), Offset(size.width, center), 1.dp.toPx())
        if (data.stride == 1 && dx >= 1f) {
            var previous: Offset? = null
            val radius = minOf(2.25.dp.toPx(), dx * .23f)
            for (i in start.toInt()..minOf(ceil(start + span).toInt(), data.bins - 1)) {
                if (low[i] > high[i]) {
                    previous = null
                    continue
                }
                val point = Offset(((i - start) * dx).toFloat(), center - low[i] * scale)
                val color = if (point.x <= head) played else pending
                previous?.let { drawLine(color, it, point, 1.2.dp.toPx()) }
                if (dx >= 3f && point.x >= 0f && point.x < size.width) drawCircle(color, radius, point)
                previous = point
            }
        } else {
            // A pixel may cover many frames. Keep extrema of both signs, including narrow transients.
            for (pixel in 0 until ceil(size.width).toInt()) {
                val first = (start + pixel / dx).toInt()
                val end = minOf(data.bins, maxOf(first + 1, (start + (pixel + 1) / dx).toInt()))
                var min = Short.MAX_VALUE
                var max = Short.MIN_VALUE
                for (i in first until end) {
                    if (low[i] < min) min = low[i]
                    if (high[i] > max) max = high[i]
                }
                if (min <= max) {
                    val x = pixel + .5f
                    drawLine(if (x <= head) played else pending,
                        Offset(x, center - max * scale - .5f), Offset(x, center - min * scale + .5f), 1.1f)
                }
            }
        }
    }
}
