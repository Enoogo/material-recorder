package com.enoogo.materialrecorder.v2.app.home

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.enoogo.materialrecorder.R
import com.enoogo.materialrecorder.util.TimeUtils
import com.enoogo.materialrecorder.v2.audio.SampleRegion
import com.enoogo.materialrecorder.v2.audio.WaveformSamples
import com.enoogo.materialrecorder.v2.audio.WaveformSession
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext
import timber.log.Timber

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
    onTouch: (Boolean) -> Unit = {},
) {
    var width by remember { mutableStateOf(0) }
    var touching by remember(state.recordPath) { mutableStateOf(false) }
    val session = remember(state.recordPath, state.recordId) { WaveformSession(state.recordPath) }
    val requested = SampleRegion.forWindow(window.start, window.span, window.duration, width)
        ?.takeIf { state.recordPath.isNotBlank() && previewSamples == null }
    var loaded by remember(session) { mutableStateOf<WaveformSamples?>(null) }
    var failed by remember(session) { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val latest by rememberUpdatedState(requested)

    // Keep drawing the previous bins in the new coordinates while IO catches up. During a
    // gesture let one preview finish and drop intermediate requests instead of restarting a
    // codec on every frame. Idle refinement is cancellable immediately on touch or navigation.
    LaunchedEffect(session, lifecycle, touching, if (touching) null else requested) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            snapshotFlow { latest }.conflate().collect { region ->
                if (region == null) return@collect
                failed = false
                try {
                    loaded = withContext(Dispatchers.IO) { session.load(region, precise = false) }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (e: Exception) {
                    Timber.w(e, "Waveform preview unavailable")
                }
                if (!touching) {
                    delay(140)
                    try {
                        loaded = withContext(Dispatchers.IO) {
                            val context = currentCoroutineContext()
                            session.load(region, precise = true) {
                                context.ensureActive()
                                loaded = it
                            }
                        }
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (e: Exception) {
                        Timber.w(e, "Could not load waveform samples")
                        failed = true
                    }
                }
            }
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
    val touchCallback by rememberUpdatedState(onTouch)
    val lines = remember(width, previewSamples) {
        FloatArray(maxOf(width, previewSamples?.region?.columns ?: 0) * 4)
    }
    val stroke = remember { Paint().apply { strokeWidth = 1.1f } }
    Canvas(modifier.clipToBounds().onSizeChanged { width = it.width }.pointerInput(session, window.duration) {
        awaitEachGesture {
            val down = awaitFirstDown()
            var view = current
            val anchor = position.coerceIn(view.start, view.end)
            var initial = view
            var target = anchor
            var pinch = false
            var baseline = 0f
            var focus = 0f
            var dragging = false
            touching = true
            touchCallback(true)
            try {
                do {
                    val event = awaitPointerEvent()
                    val pressed = event.changes.filter { it.pressed }
                    if (pressed.size >= 2) {
                        val a = pressed[0].position
                        val b = pressed[1].position
                        val distance = (b - a).getDistance()
                        if (baseline == 0f) {
                            // Lock both time and screen fraction on second-finger down.
                            pinch = true
                            initial = view
                            focus = ((a.x + b.x) / (2f * size.width)).coerceIn(0f, 1f)
                            baseline = distance.coerceAtLeast(1f)
                        } else {
                            view = initial.zoom(distance / baseline, focus)
                            changeWindow(view)
                        }
                        pressed.forEach { it.consume() }
                    } else if (pinch) {
                        baseline = 0f
                    } else {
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
            } finally {
                touching = false
                touchCallback(false)
            }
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
        val head = window.fraction(position) * w
        if (samples != null) {
            drawSamples(samples, window, pad, head, colors.primary, colors.secondary, lines, stroke)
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
        if (head in 0f..w) {
            drawLine(Color(0xFFEF4444), Offset(head, pad), Offset(head, h - pad), 2.dp.toPx())
        }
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
    lines: FloatArray,
    stroke: Paint,
) {
    if (window.span <= 0 || window.end <= data.region.startMs || window.start >= data.region.endMs) return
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
            for (i in maxOf(0, start.toInt())..minOf(ceil(start + span).toInt(), data.bins - 1)) {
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
            var length = 0
            var playedLength = 0
            for (pixel in 0 until minOf(ceil(size.width).toInt(), lines.size / 4)) {
                val first = kotlin.math.floor(start + pixel / dx).toInt()
                if (first !in 0 until data.bins) continue
                val end = minOf(data.bins, maxOf(first + 1, (start + (pixel + 1) / dx).toInt()))
                var min = Short.MAX_VALUE
                var max = Short.MIN_VALUE
                for (i in first until end) {
                    if (low[i] < min) min = low[i]
                    if (high[i] > max) max = high[i]
                }
                if (min <= max) {
                    val x = pixel + .5f
                    lines[length++] = x
                    lines[length++] = center - max * scale - .5f
                    lines[length++] = x
                    lines[length++] = center - min * scale + .5f
                    if (x <= head) playedLength = length
                }
            }
            val canvas = drawContext.canvas.nativeCanvas
            stroke.color = played.toArgb()
            canvas.drawLines(lines, 0, playedLength, stroke)
            stroke.color = pending.toArgb()
            canvas.drawLines(lines, playedLength, length - playedLength, stroke)
        }
    }
}
