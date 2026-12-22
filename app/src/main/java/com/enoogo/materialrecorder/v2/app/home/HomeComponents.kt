/*
 * Copyright 2024 Dmytro Ponomarenko
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.enoogo.materialrecorder.v2.app.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import com.enoogo.materialrecorder.R
import com.enoogo.materialrecorder.v2.DefaultValues
import com.enoogo.materialrecorder.v2.app.RecordsDropDownMenu
import com.enoogo.materialrecorder.v2.app.components.onDebounceClick
import com.enoogo.materialrecorder.v2.data.model.PlaybackSpeed
import com.enoogo.materialrecorder.v2.data.model.formatValue
import kotlin.math.abs

private const val ANIMATION_DURATION = 300

// The play controls and the rate menu share one row, which on a narrow screen also holds the
// prev/next buttons, so the gap and the menu button are kept tight on purpose.
private val SPEED_MENU_GAP = 10.dp

// Fixed so the menu button does not resize as rates of different label lengths are picked, and so
// the row can reserve the same width on the other side of the play controls, see [PlayPanel].
private val SPEED_MENU_WIDTH = 64.dp

private val PLAY_BUTTON_SIZE = 48.dp
private val STOP_BUTTON_GAP = 4.dp

// The play and stop buttons sit in an area wide enough for both, whether or not stop is on screen.
// That way only the play button moves when stop appears, and the rate menu beside the area keeps
// its place.
private val PLAY_CONTROLS_WIDTH = PLAY_BUTTON_SIZE * 2 + STOP_BUTTON_GAP

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TopAppBar(
    onImportClick: () -> Unit,
    onHomeMenuItemClick: (HomeDropDownMenuItemId) -> Unit,
    showImportButton: Boolean = true,
    showMenuButton: Boolean = true
) {
    val expanded = remember { mutableStateOf(false) }

    CenterAlignedTopAppBar(
        windowInsets = WindowInsets(0, 0, 0, 0),
        title = {
            Text(stringResource(R.string.app_name), maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        navigationIcon = {
            if (showImportButton) {
                IconButton(onClick = onImportClick) {
                    Icon(painterResource(R.drawable.ic_import), stringResource(R.string.btn_import))
                }
            }
        },
        actions = {
            if (showMenuButton) {
                Box {
                    IconButton(onClick = { expanded.value = true }) {
                        Icon(painterResource(R.drawable.ic_more_vert), stringResource(R.string.dropdown_menu))
                    }
                    RecordsDropDownMenu(
                        items = remember { getHomeDroDownMenuItems() },
                        onItemClick = onHomeMenuItemClick,
                        expanded = expanded
                    )
                }
            }
        }
    )
}

@Preview(showBackground = true)
@Composable
fun TopAppBarPreview() {
    TopAppBar({}, {})
}

/**
 * Play controls with the playback rate menu after them, i.e. to the right of the stop button in an
 * LTR layout and to its left in an RTL one, as the row mirrors. The same width the menu takes is
 * reserved on the other side of the play controls, which keeps them centered in the row whether or
 * not the menu is on screen. The menu shares [showStop] with the stop button, so it is only on
 * screen while a record is playing or paused; it fades in and out without moving, while the play
 * button slides aside to make room for the stop button.
 */
@Composable
fun PlayPanel(
    modifier: Modifier,
    showStop: Boolean,
    showPause: Boolean,
    selectedSpeed: PlaybackSpeed,
    onPlayClick: () -> Unit,
    onStopClick: () -> Unit,
    onPauseClick: () -> Unit,
    onPlaybackSpeedClick: (PlaybackSpeed) -> Unit,
) {
    // The menu keeps its slot even while hidden, so nothing around it shifts.
    val speedMenuAlpha by animateFloatAsState(
        targetValue = if (showStop) 1f else 0f,
        animationSpec = tween(ANIMATION_DURATION),
        label = "playbackSpeedMenuAlpha",
    )
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Spacer(modifier = Modifier.width(SPEED_MENU_WIDTH + SPEED_MENU_GAP))
        Box(
            modifier = Modifier.width(PLAY_CONTROLS_WIDTH),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                modifier = Modifier.animateContentSize(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilledTonalIconButton(
                    onClick = if (showPause) onPauseClick else onPlayClick,
                    modifier = Modifier
                        .size(PLAY_BUTTON_SIZE)
                        .align(Alignment.CenterVertically),
                ) {
                    val imageResourceId = if (showPause) {
                        R.drawable.ic_pause
                    } else {
                        R.drawable.ic_play
                    }
                    Icon(
                        modifier = Modifier.size(28.dp),
                        painter = painterResource(id = imageResourceId),
                        contentDescription = stringResource(if (showPause) R.string.button_pause else R.string.btn_play),
                    )
                }
                AnimatedVisibility(
                    visible = showStop,
                    enter = fadeIn(animationSpec = tween(ANIMATION_DURATION)),
                    exit = fadeOut(animationSpec = tween(ANIMATION_DURATION)),
                ) {
                    Row {
                        Spacer(modifier = Modifier.size(STOP_BUTTON_GAP))
                        IconButton(
                            onClick = onStopClick,
                            modifier = Modifier
                                .size(PLAY_BUTTON_SIZE)
                                .align(Alignment.CenterVertically),
                        ) {
                            Icon(
                                painter = painterResource(id = R.drawable.ic_stop),
                                contentDescription = stringResource(id = R.string.button_stop),
                            )
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.size(SPEED_MENU_GAP))
        PlaybackSpeedMenu(
            selectedSpeed = selectedSpeed,
            onSpeedClick = onPlaybackSpeedClick,
            alpha = speedMenuAlpha,
            isShown = showStop,
        )
    }
}

@Preview(showBackground = true)
@Composable
fun PlayPanelPreview() {
    PlayPanel(
        modifier = Modifier
            .wrapContentSize()
            .padding(8.dp, 8.dp),
        showPause = false,
        showStop = true,
        selectedSpeed = PlaybackSpeed.X1_5,
        onPlayClick = {},
        onStopClick = {},
        onPauseClick = {},
        onPlaybackSpeedClick = {},
    )
}

/**
 * Drop down menu listing every playback rate, with the selected one both on the button that opens
 * it and check marked in the list. The picked rate applies to the current playback as well as to
 * the tracks played later. The button takes the same space at any [alpha]; while [isShown] is false
 * it is faded out and takes no clicks and no accessibility focus.
 */
@Composable
internal fun PlaybackSpeedMenu(
    selectedSpeed: PlaybackSpeed,
    onSpeedClick: (PlaybackSpeed) -> Unit,
    alpha: Float,
    isShown: Boolean,
) {
    var expanded by remember { mutableStateOf(false) }
    // Playback can stop while the menu is open — from the notification, or by reaching the end of
    // the record. The button it hangs off is gone by then, so close it rather than leave it
    // floating over the panel.
    LaunchedEffect(isShown) {
        if (!isShown) expanded = false
    }
    val selectedLabel = stringResource(
        id = R.string.playback_speed_value,
        selectedSpeed.formatValue()
    )
    // "1x" on its own says nothing to a screen reader, so the button carries the full phrase.
    val description = stringResource(id = R.string.playback_speed_value_description, selectedLabel)
    Box(
        modifier = Modifier
            .alpha(alpha)
            .then(if (isShown) Modifier else Modifier.clearAndSetSemantics { }),
    ) {
        Row(
            modifier = Modifier
                .width(SPEED_MENU_WIDTH)
                .clip(CircleShape)
                .border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant,
                    shape = CircleShape
                )
                .clickable(
                    enabled = isShown,
                    onClick = { expanded = true },
                    role = Role.DropdownList,
                )
                .semantics { contentDescription = description }
                .padding(start = 8.dp, end = 2.dp, top = 6.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = selectedLabel,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                maxLines = 1,
            )
            Icon(
                modifier = Modifier.size(16.dp),
                painter = painterResource(id = R.drawable.ic_arrow_down),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            PlaybackSpeed.entries.forEach { speed ->
                val isSelected = speed == selectedSpeed
                val label = stringResource(id = R.string.playback_speed_value, speed.formatValue())
                DropdownMenuItem(
                    modifier = Modifier.semantics { selected = isSelected },
                    text = {
                        Text(
                            text = label,
                            fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                        )
                    },
                    trailingIcon = {
                        if (isSelected) {
                            Icon(
                                painter = painterResource(R.drawable.ic_check),
                                contentDescription = null,
                            )
                        }
                    },
                    onClick = {
                        expanded = false
                        onSpeedClick(speed)
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaybackSlider(
    //Progress is value between 0 - 1f
    progress: Float = 0f,
    onProgressChange: (Float) -> Unit,
    enabled: Boolean = true,
    onDragStart: () -> Unit = {},
    onDragProgress: (Float) -> Unit = onProgressChange,
    seekPrecision: Int = DefaultValues.SEEK_PRECISION,
) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var trackWidth by remember { mutableIntStateOf(0) }
    val current by rememberUpdatedState(progress.coerceIn(0f, 1f))
    val start by rememberUpdatedState(onDragStart)
    val preview by rememberUpdatedState(onDragProgress)
    val commit by rememberUpdatedState(onProgressChange)
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        // Keep Material's keyboard and accessibility actions underneath the touch layer.
        Slider(
            modifier = Modifier.fillMaxWidth(),
            value = current,
            enabled = enabled,
            onValueChange = onProgressChange,
            track = { state ->
                SliderDefaults.Track(state, Modifier.onSizeChanged { trackWidth = it.width })
            }
        )
        if (enabled) Box(Modifier.matchParentSize().pointerInput(rtl, seekPrecision) {
            awaitEachGesture {
                val down = awaitFirstDown()
                val width = trackWidth.coerceAtLeast(1)
                val anchor = current
                val trackLeft = (size.width - width) / 2f
                val thumbX = trackLeft + width * (if (rtl) 1f - anchor else anchor)
                // The thin Material handle needs a finger-sized hit area. Lock the ratio on
                // down, including when a fine drag later crosses the moving thumb.
                val onThumb = abs(down.position.x - thumbX) <= 20.dp.toPx()
                val scale = if (onThumb) 1 else seekPrecision.coerceAtLeast(1)
                var dragging = false
                var target = anchor
                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        val point = event.changes.singleOrNull() ?: break
                        if (point.isConsumed || point.id != down.id) break
                        val delta = point.position - down.position
                        if (!dragging) {
                            // Let the list panel handle vertical swipes. Include the initial
                            // pixels in the drag, even for a movement shorter than touch slop.
                            if (abs(delta.y) > maxOf(viewConfiguration.touchSlop, abs(delta.x))) break
                            if (abs(delta.x) >= 3f && abs(delta.x) > abs(delta.y)) {
                                dragging = true
                                start()
                            }
                        }
                        if (dragging) {
                            val dx = if (rtl) -delta.x else delta.x
                            target = (anchor + dx / width / scale).coerceIn(0f, 1f)
                            preview(target)
                            point.consume()
                        } else if (!point.pressed) {
                            val x = (down.position.x - trackLeft) / width
                            commit((if (rtl) 1f - x else x).coerceIn(0f, 1f))
                            point.consume()
                        }
                        if (!point.pressed) break
                    }
                } finally {
                    if (dragging) commit(target)
                }
            }
        })
    }
}

@Preview(showBackground = true)
@Composable
fun PlaybackSliderPreview() {
    PlaybackSlider(
        progress = 0.5f,
        onProgressChange = {}
    )
}

@Composable
fun BottomBar(
    onSettingsClick: () -> Unit,
    onRecordsListClick: () -> Unit,
    onStartRecordingClick: () -> Unit,
    onPauseRecordingClick: () -> Unit,
    onResumeRecordingClick: () -> Unit,
    onStopRecordingClick: () -> Unit,
    onDeleteRecordingClick: () -> Unit,
    bottomBarState: BottomBarState
) {
    val idle = bottomBarState == BottomBarState.READY_TO_START_RECORDING
    val paused = bottomBarState == BottomBarState.PAUSED
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            IconButton(onClick = onDebounceClick(onSettingsClick)) {
                Icon(painterResource(R.drawable.ic_settings), stringResource(R.string.settings))
            }
            if (paused) {
                IconButton(onClick = onDebounceClick(onDeleteRecordingClick)) {
                    Icon(painterResource(R.drawable.ic_delete), stringResource(R.string.delete),
                        tint = MaterialTheme.colorScheme.error)
                }
            } else {
                Spacer(Modifier.size(48.dp))
            }
            val (icon, label, action) = when (bottomBarState) {
                BottomBarState.READY_TO_START_RECORDING ->
                    Triple(R.drawable.ic_mic, R.string.button_record, onStartRecordingClick)
                BottomBarState.RECORDING ->
                    Triple(R.drawable.ic_pause, R.string.button_pause, onPauseRecordingClick)
                BottomBarState.PAUSED ->
                    Triple(R.drawable.ic_play, R.string.button_resume, onResumeRecordingClick)
            }
            FilledIconButton(
                modifier = Modifier.size(72.dp),
                shape = if (idle) CircleShape else MaterialTheme.shapes.large,
                onClick = onDebounceClick(action)
            ) {
                Icon(painterResource(icon), stringResource(label), Modifier.size(36.dp))
            }
            if (idle) {
                Spacer(Modifier.size(48.dp))
            } else {
                FilledTonalIconButton(onClick = onDebounceClick(onStopRecordingClick)) {
                    Icon(painterResource(R.drawable.ic_stop), stringResource(R.string.button_stop),
                        Modifier.size(26.dp))
                }
            }
            IconButton(onClick = onDebounceClick(onRecordsListClick)) {
                Icon(painterResource(R.drawable.ic_list), stringResource(R.string.records))
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
fun BottomBarReadyPreview() {
    BottomBar({}, {}, {}, {}, {}, {}, {}, BottomBarState.READY_TO_START_RECORDING)
}

@Preview(showBackground = true)
@Composable
fun BottomBarRecordingPreview() {
    BottomBar({}, {}, {}, {}, {}, {}, {}, BottomBarState.RECORDING)
}

@Preview(showBackground = true)
@Composable
fun BottomBarPausedPreview() {
    BottomBar({}, {}, {}, {}, {}, {}, {}, BottomBarState.PAUSED)
}

@Composable
fun TimePanel(
    recordName: String,
    recordDescription: String,
    recordInfo: String,
    recordDuration: String,
    timeStart: String,
    timeEnd: String,
    progress: Float,
    isSliderEnabled: Boolean,
    isRenameAvailable: Boolean,
    onRenameClick: () -> Unit,
    onDescriptionClick: () -> Unit,
    onProgressChange: (Float) -> Unit,
    onDragStart: () -> Unit = {},
    onDragProgress: (Float) -> Unit = onProgressChange,
    seekPrecision: Int = DefaultValues.SEEK_PRECISION,
) {
    Column(
        modifier = Modifier
            .wrapContentHeight()
            .fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            modifier = Modifier
                .wrapContentSize(),
            textAlign = TextAlign.Center,
            text = recordDuration,
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.displayLarge.copy(fontFeatureSettings = "tnum"),
            maxLines = 1,
            autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(28.sp, 57.sp)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .wrapContentSize()
                .clip(RoundedCornerShape(8.dp))
                .clickable(enabled = isRenameAvailable) { onRenameClick() }
                .padding(8.dp, 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                modifier = Modifier.weight(1f, fill = false),
                textAlign = TextAlign.Center,
                text = recordName,
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.titleLarge,
                fontSize = 22.sp,
                lineHeight = 24.sp,
                overflow = TextOverflow.Ellipsis
            )
            if (isRenameAvailable) {
                Spacer(modifier = Modifier.width(4.dp))
                Icon(
                    painter = painterResource(id = R.drawable.ic_pencil_small),
                    contentDescription = stringResource(id = R.string.rename),
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (recordDescription.isNotEmpty() && isRenameAvailable) {
            Text(
                modifier = Modifier
                    .wrapContentSize()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onDescriptionClick() }
                    .padding(horizontal = 16.dp, vertical = 2.dp),
                textAlign = TextAlign.Center,
                text = recordDescription,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row {
            Text(
                modifier = Modifier
                    .wrapContentSize()
                    .padding(start = 12.dp),
                textAlign = TextAlign.Start,
                text = timeStart,
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.bodyMedium,
                fontSize = 16.sp,
            )
            Spacer(modifier = Modifier.weight(1f))
            Text(
                modifier = Modifier.weight(8f, fill = false),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                text = recordInfo,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Light
            )
            Spacer(modifier = Modifier.weight(1f))
            Text(
                modifier = Modifier
                    .wrapContentSize()
                    .padding(end = 12.dp),
                textAlign = TextAlign.Start,
                text = timeEnd,
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.bodyMedium,
                fontSize = 16.sp,
                fontWeight = FontWeight.Normal
            )
        }
        if (isSliderEnabled) {
            PlaybackSlider(
                progress, onProgressChange, onDragStart = onDragStart,
                onDragProgress = onDragProgress, seekPrecision = seekPrecision,
            )
        } else {
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Preview(showBackground = true)
@Composable
fun TimePanelPreview() {
    TimePanel(
        recordName = "Record-14",
        recordDescription = "Some description text",
        recordInfo = "1.2Mb, M4a, 44.1kHz",
        recordDuration = "02:23",
        timeStart = "00:00",
        timeEnd = "05:32",
        progress = 0.3f,
        isSliderEnabled = true,
        isRenameAvailable = true,
        onRenameClick = {},
        onDescriptionClick = {},
        onProgressChange = {},
    )
}

@Preview(showBackground = true)
@Composable
fun TimePanelRecordingProgressPreview() {
    TimePanel(
        recordName = "Recording...",
        recordDescription = "",
        recordInfo = "1.2Mb, M4a, 44.1kHz",
        recordDuration = "02:23",
        timeStart = "",
        timeEnd = "",
        progress = 0.0f,
        isSliderEnabled = false,
        isRenameAvailable = true,
        onRenameClick = {},
        onDescriptionClick = {},
        onProgressChange = {},
    )
}
