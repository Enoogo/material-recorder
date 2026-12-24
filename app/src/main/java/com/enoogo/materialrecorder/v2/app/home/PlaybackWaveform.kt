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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalResources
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
import com.enoogo.materialrecorder.v2.data.model.WaveformMode
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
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
    compact: Boolean = false,
) {
    val resolver = LocalContext.current.contentResolver
    var width by remember { mutableStateOf(0) }
    var touching by remember(state.recordPath, state.recordId) { mutableStateOf(false) }
    val mode = state.waveformMode
    val realtime = !compact && state.realtimeWaveform
    val sessionKey = remember(state.recordPath, state.recordId, mode) { Any() }
    val requested = remember(window, width, sessionKey, previewSamples) {
        when {
            state.recordPath.isBlank() || previewSamples != null || width <= 0 || window.span <= 0 -> null
            else -> SampleRegion.forWindow(window.start, window.span, window.duration, width)
        }
    }
    val views = remember(sessionKey, window.duration) { WaveformViews(window.duration) }
    var failed by remember(views) { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val latest by rememberUpdatedState(requested)
    val current by rememberUpdatedState(window)

    // One stable owner for the full-width fallback. The first read survives finger
    // movement. A new gesture cancels stale detail work, never the full overview.
    LaunchedEffect(views, lifecycle, width, requested != null, realtime) {
        if (requested == null) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val reader = WaveformSession(state.recordPath, mode, resolver = resolver)
            try {
                val full = SampleRegion(0, window.duration, width)
                if (!views.hasOverview) {
                    try {
                        views.publish(withContext(Dispatchers.IO) { reader.initial(full) })
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (e: Exception) {
                        Timber.w(e, "Overview unavailable")
                    }
                }
                // A debounce alone starves a continuous pinch. Read a bounded, wider
                // WAV view ahead of the next gesture, skipping superseded requests.
                val prefetch = !compact && withContext(Dispatchers.IO) { reader.canPrefetch() }
                if (prefetch) launch {
                    snapshotFlow {
                        if (touching && !realtime) null else current.surround(width)
                    }.conflate().collect { area ->
                        if (area == null || area == views.surround?.region) return@collect
                        try {
                            val data = withContext(Dispatchers.IO) { reader.load(area, precise = false) }
                            if ((!touching || realtime) && data.region == current.surround(width)) {
                                views.surround = data
                            }
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (e: Exception) {
                            Timber.w(e, "Adjacent WAV samples unavailable")
                        }
                    }
                }
                if (prefetch) launch {
                    // Only warm intermediate zoom levels while idle. A new touch cancels
                    // these optional reads before they compete with the visible region.
                    snapshotFlow { if (touching) null else current.zoomOutPreviews(width) }
                        .collectLatest { levels ->
                            if (levels == null || levels.isEmpty() && views.contains(full)) return@collectLatest
                            delay(50)
                            // Zooming during the first full-width read may leave just the
                            // 64-column overview. Finish that level too, even away from 1×.
                            for (area in levels + full) {
                                if (views.contains(area)) continue
                                try {
                                    val data = withContext(Dispatchers.IO) { reader.load(area, precise = false) }
                                    if (!touching) views.publish(data)
                                } catch (cancel: CancellationException) {
                                    throw cancel
                                } catch (e: Exception) {
                                    Timber.w(e, "Wider WAV samples unavailable")
                                    break
                                }
                            }
                        }
                }
                if (realtime) launch {
                    // Finish one preview while the fingers move, then skip straight to the
                    // newest viewport. Cancelling every frame can starve a slower decoder.
                    snapshotFlow { touching }.collectLatest { pressed ->
                        if (!pressed) return@collectLatest
                        snapshotFlow { latest }.conflate().collect { region ->
                            if (region == null || views.contains(region)) return@collect
                            try {
                                val data = withContext(Dispatchers.IO) {
                                    if (prefetch) reader.load(region, precise = false)
                                    else reader.initial(region)
                                }
                                // The last result can still cover the new view or part of it.
                                if (touching && region.startMs < current.end && region.endMs > current.start) {
                                    views.publish(data)
                                }
                            } catch (cancel: CancellationException) {
                                throw cancel
                            } catch (e: Exception) {
                                Timber.w(e, "Gesture preview unavailable")
                            }
                        }
                    }
                }
                // Refine a steady viewport even while the fingers are still down. In
                // release-only mode keep transforming the cached geometry until lift.
                snapshotFlow { latest to touching }.collectLatest { (region, moving) ->
                    if (region == null || moving && !realtime) return@collectLatest
                    failed = false
                    if (moving) delay(90)
                    try {
                        suspend fun publish(read: suspend () -> WaveformSamples) {
                            val result = withContext(Dispatchers.IO) { read() }
                            // A gesture may have advanced before snapshotFlow dispatched.
                            if (region == latest && moving == touching) views.publish(result)
                        }
                        if (!prefetch && region != full && region.endMs - region.startMs > 10_000 &&
                            !views.contains(region)) {
                            publish { reader.initial(region) }
                        }
                        if (region == latest && !views.contains(region)) {
                            reader.intermediate(region)?.let { level ->
                                if (!views.contains(level)) publish { reader.load(level, precise = false) }
                            }
                            publish { reader.load(region, precise = false) }
                        }
                        if (mode.refine(current.span, compact)) {
                            delay(if (mode == WaveformMode.CLASSIC) 320 else 180)
                            if (touching == moving && region == latest) publish { reader.load(region, precise = true) }
                        }
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (e: Exception) {
                        Timber.w(e, "Could not load waveform samples")
                        failed = views.covering(current) == null
                    }
                }
            } finally {
                reader.close()
            }
        }
    }
    val samples = previewSamples ?: views.covering(window)
    val detail = if (previewSamples == null && samples != null && !compact)
        views.detail(window, samples, width) else null
    val rate = samples?.rate ?: state.recordSampleRate
    val resources = LocalResources.current
    val missing = resources.getString(R.string.samples_missing)
    val caption = remember(resources, rate, window, failed, requested != null) {
        when {
            rate > 0 && window.span > 0 -> resources.getString(R.string.samples_info, rate, window.samplesPerChannel(rate))
            failed -> missing
            requested != null -> resources.getString(R.string.samples_loading)
            else -> null
        }
    }
    val position by rememberUpdatedState(state.waveformState.progressMills)
    val colors = MaterialTheme.colorScheme
    val touchCallback by rememberUpdatedState(onTouch)
    val trace = remember(sessionKey) { PlaybackTrace() }
    val detailTrace = remember(sessionKey) { PlaybackTrace() }
    val textPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER } }
    Canvas(modifier.clipToBounds().onSizeChanged { width = it.width }.pointerInput(sessionKey, window.duration) {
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
                    if (pressed.size >= 2 && !compact) {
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
                    } else if (pinch || pressed.size >= 2) {
                        pinch = true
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
        val pad = if (compact) 2.dp.toPx() else 24.dp.toPx()
        val head = window.fraction(position) * w
        textPaint.color = colors.onSurfaceVariant.toArgb()
        textPaint.textSize = 12.sp.toPx()
        textPaint.isFakeBoldText = false
        if (caption != null) {
            val limit = w - 12.dp.toPx()
            val captionWidth = textPaint.measureText(caption)
            if (captionWidth > limit && limit > 0) textPaint.textSize *= limit / captionWidth
            val baseline = if (compact) 13.dp.toPx() else pad - 5.dp.toPx()
            drawContext.canvas.nativeCanvas.drawText(caption, w / 2, baseline, textPaint)
        }
        textPaint.textSize = 11.sp.toPx()
        if (compact) {
            inset(0f, 16.dp.toPx(), 0f, 0f) {
                if (samples != null) trace.draw(this, samples, window, pad, head, colors.primary, colors.secondary)
                else if (failed && rate > 0) drawContext.canvas.nativeCanvas.drawText(missing, w / 2, size.height / 2, textPaint)
                drawLine(colors.error, Offset(head, pad), Offset(head, size.height - pad), 2.dp.toPx())
            }
            return@Canvas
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
        if (samples != null) {
            if (detail == null) {
                trace.draw(this, samples, window, pad, head, colors.primary, colors.secondary)
            } else {
                val left = window.fraction(detail.region.startMs).coerceAtLeast(0f) * w
                val right = window.fraction(detail.region.endMs).coerceAtMost(1f) * w
                val canvas = drawContext.canvas.nativeCanvas
                canvas.save()
                canvas.clipOutRect(left, 0f, right, h)
                trace.draw(this, samples, window, pad, head, colors.primary, colors.secondary)
                canvas.restore()
                canvas.save()
                canvas.clipRect(left, 0f, right, h)
                detailTrace.draw(this, detail, window, pad, head, colors.primary, colors.secondary)
                canvas.restore()
            }
        } else if (failed && rate > 0) {
            drawContext.canvas.nativeCanvas.drawText(missing, w / 2, h / 2, textPaint)
        }
        textPaint.isFakeBoldText = true
        listOf(state.markers.first, state.markers.second).forEachIndexed { i, time ->
            if (time != null && time in window.start..window.end) {
                val x = window.fraction(time) * w
                drawLine(colors.tertiary, Offset(x, pad), Offset(x, h - pad), 3.dp.toPx())
                val labelX = x.coerceIn(9.dp.toPx(), w - 9.dp.toPx())
                drawCircle(colors.tertiary, 9.dp.toPx(), Offset(labelX, pad + 9.dp.toPx()))
                textPaint.color = colors.onTertiary.toArgb()
                drawContext.canvas.nativeCanvas.drawText(if (i == 0) "A" else "B",
                    labelX, pad + 13.dp.toPx(), textPaint)
            }
        }
        if (head in 0f..w) {
            drawLine(Color(0xFFEF4444), Offset(head, pad), Offset(head, h - pad), 2.dp.toPx())
        }
    }
}
