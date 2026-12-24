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

package com.enoogo.materialrecorder.v2.app.settings

import android.os.Build
import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import com.enoogo.materialrecorder.app.tile.RecordingTileState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import com.enoogo.materialrecorder.R
import com.enoogo.materialrecorder.v2.app.ComposableLifecycle
import com.enoogo.materialrecorder.v2.app.ScrollableTitleBar
import com.enoogo.materialrecorder.v2.app.components.AudioSourceSelector
import com.enoogo.materialrecorder.v2.app.components.DISABLED_ALPHA
import com.enoogo.materialrecorder.v2.app.components.MAX_CONTENT_WIDTH_NARROW
import com.enoogo.materialrecorder.v2.data.model.BitRate
import com.enoogo.materialrecorder.v2.data.model.ChannelCount
import com.enoogo.materialrecorder.v2.data.model.NameFormat
import com.enoogo.materialrecorder.v2.data.model.RecordingFormat
import com.enoogo.materialrecorder.v2.data.model.SampleRate
import com.enoogo.materialrecorder.v2.data.model.WaveformMode
import timber.log.Timber

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsScreen(
    onPopBackStack: () -> Unit,
    showDeletedRecordsScreen: () -> Unit,
    showNameFormatConstructorScreen: (description: Boolean) -> Unit,
    uiState: SettingsState,
    onAction: (SettingsScreenAction) -> Unit,
) {
    val context = LocalContext.current
    val status = RecordingTileState.status.collectAsState().value
    val editable = !status.active && !status.buffering

    val openInfoDialog = remember { mutableStateOf(false) }
    val infoText = remember { mutableStateOf("") }
    val infoTextAnnotated = remember { mutableStateOf<AnnotatedString?>(null) }


    val scrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior()

    ComposableLifecycle { _, event ->
        when (event) {
            Lifecycle.Event.ON_CREATE -> {
                Timber.d("SettingsScreen: onCreate")
                onAction(SettingsScreenAction.InitSettingsScreen)
            }
            Lifecycle.Event.ON_START -> {
                Timber.d("SettingsScreen: On Start")
            }

            Lifecycle.Event.ON_RESUME -> {
                Timber.d("SettingsScreen: On Resume")
                //Pick up a format that was just built in the name format constructor.
                onAction(SettingsScreenAction.RefreshNameFormat)
            }

            Lifecycle.Event.ON_PAUSE -> {
                Timber.d("SettingsScreen: On Pause")
            }

            Lifecycle.Event.ON_STOP -> {
                Timber.d("SettingsScreen: On Stop")
            }

            Lifecycle.Event.ON_DESTROY -> {
                Timber.d("SettingsScreen: On Destroy")
            }
            else -> {}
        }
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            ScrollableTitleBar(
                title = stringResource(R.string.settings),
                onBackPressed = { onPopBackStack() },
                scrollBehavior = scrollBehavior
            )
        }
    ) { innerPadding ->
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    // Keep settings content readable on large screens instead of stretching edge-to-edge.
                    .wrapContentWidth(Alignment.CenterHorizontally)
                    .widthIn(max = MAX_CONTENT_WIDTH_NARROW)
                    .fillMaxSize()
                    .padding(3.dp, 0.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Spacer(modifier = Modifier.size(8.dp))
                SettingsItem(stringResource(R.string.trash), R.drawable.ic_delete) {
                    showDeletedRecordsScreen()
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    SettingsItemCheckBox(
                        uiState.isDynamicColors,
                        stringResource(R.string.dynamic_theme_colors),
                        R.drawable.ic_palette_outline,
                        {
                            onAction(SettingsScreenAction.SetDynamicTheme(it))
                        })
                }
                SettingsItemCheckBox(
                    uiState.isDarkTheme,
                    stringResource(R.string.dark_theme),
                    R.drawable.ic_dark_mode,
                    {
                        onAction(SettingsScreenAction.SetDarkTheme(it))
                    })
                SettingsItemCheckBox(
                    uiState.isKeepScreenOn,
                    stringResource(R.string.keep_screen_on),
                    R.drawable.ic_lightbulb_on,
                    {
                        onAction(SettingsScreenAction.SetKeepScreenOn(it))
                    })
                DestinationSettings(uiState, onAction, enabled = !status.active)
                SettingsItemCheckBox(
                    uiState.isShowRenameDialog,
                    stringResource(R.string.ask_to_rename),
                    R.drawable.ic_rename_prompt,
                    {
                        onAction(SettingsScreenAction.SetShowRenamingDialog(it))
                    })
                SettingsItemCheckBox(
                    uiState.autoSelectOnTap,
                    stringResource(R.string.auto_select_on_tap),
                    R.drawable.ic_pencil,
                    { onAction(SettingsScreenAction.SetAutoSelectOnTap(it)) }
                )
                RecordingLabels(uiState, onAction, showNameFormatConstructorScreen)
                AuthorNameSettingRow(
                    currentAuthorName = uiState.recordAuthorName,
                    onAction = onAction,
                )
                ResetRecordingSettingsPanel(
                    sizePerMin = stringResource(id = R.string.size_per_min, uiState.sizePerMin),
                    recordingSettingsText = uiState.recordingSettingsText,
                    onClick = {
                        onAction(SettingsScreenAction.ResetRecordingSettings)
                    },
                    enabled = editable,
                )
                RecordSettingsPanel(
                    recordingSettings = uiState.recordingSettings,
                    enabled = editable,
                    onAction = onAction,
                    onShowInfo = {
                        infoText.value = ""
                        infoTextAnnotated.value = it
                        openInfoDialog.value = true
                    },
                )
                Spacer(modifier = Modifier.size(8.dp))
                val infoAudioSource = htmlStringResource(R.string.info_audio_source_html)
                AudioSourceSelector(
                    selectedSource = uiState.selectedAudioSource,
                    options = uiState.audioSourceOptions,
                    onSourceSelected = { audioSource ->
                        onAction(SettingsScreenAction.SetAudioSource(audioSource))
                    },
                    onInfoClick = {
                        infoText.value = ""
                        infoTextAnnotated.value = infoAudioSource
                        openInfoDialog.value = true
                    },
                    enabled = editable
                )
                Spacer(modifier = Modifier.size(8.dp))
                MaxDurationSettingRow(
                    currentValue = uiState.maxRecordingDurationMinutes,
                    onAction = onAction,
                    enabled = !status.active,
                )
                AutoStopSettings(uiState, onAction, enabled = !status.active)
                PreRecordingSettings(uiState, status, onAction)
                WaveformSettings(uiState.waveformMode, onAction)
                PlaybackSettings(uiState.realtimeWaveform, uiState.seekPrecision, onAction)
                Spacer(modifier = Modifier.size(8.dp))
                InfoTextView(
                    stringResource(
                        id = R.string.total_record_count,
                        (uiState.totalRecordCount)
                    )
                )
                InfoTextView(
                    stringResource(
                        id = R.string.total_duration,
                        formatAvailableRecordingTime(uiState.totalRecordDuration, LocalResources.current)
                    )
                )
                InfoTextView(
                    stringResource(
                        id = R.string.available_space,
                        "${formatAvailableRecordingTime(uiState.availableSpaceMills, LocalResources.current)} (${Formatter.formatShortFileSize(context, uiState.availableSpaceBytes)})"
                    )
                )
                AppInfoView(uiState.appName, uiState.appVersion)
                Spacer(modifier = Modifier.size(8.dp))
            }
            if (openInfoDialog.value) {
                val annotated = infoTextAnnotated.value
                if (annotated != null) {
                    SettingsInfoDialog(openInfoDialog, annotated)
                } else {
                    SettingsInfoDialog(openInfoDialog, infoText.value)
                }
            }
        }
    }
}

@Composable
internal fun WaveformSettings(selected: WaveformMode, onAction: (SettingsScreenAction) -> Unit) {
    Text(
        stringResource(R.string.waveform_mode), Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary
    )
    Column(Modifier.selectableGroup()) {
        for (mode in WaveformMode.entries) {
            val (labelId, descriptionId) = when (mode) {
                WaveformMode.CLASSIC -> R.string.waveform_classic to R.string.waveform_classic_info
                WaveformMode.DETAILED -> R.string.waveform_detailed to R.string.waveform_detailed_info
            }
            val label = stringResource(labelId)
            val explain = remember { mutableStateOf(false) }
            Row(Modifier.padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.weight(1f).selectable(
                        selected = mode == selected, role = Role.RadioButton,
                        onClick = { onAction(SettingsScreenAction.SetWaveformMode(mode)) }
                    ).padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = mode == selected, onClick = null)
                    Text(label, Modifier.padding(start = 16.dp), style = MaterialTheme.typography.bodyLarge)
                }
                IconButton(onClick = { explain.value = true }) {
                    Icon(painterResource(R.drawable.ic_info), stringResource(R.string.waveform_mode_info, label))
                }
            }
            if (explain.value) {
                SettingsInfoDialog(explain, AnnotatedString(stringResource(descriptionId)), title = label)
            }
        }
    }
}

@Composable
internal fun AutoStopSettings(
    state: SettingsState,
    onAction: (SettingsScreenAction) -> Unit,
    enabled: Boolean = state.isRecordingSettingEditable,
) {
    SettingsItemCheckBox(
        state.autoStopEnabled, stringResource(R.string.auto_stop), R.drawable.ic_tile_stop,
        { onAction(SettingsScreenAction.SetAutoStop(it)) },
        enabled = enabled
    )
    if (state.autoStopEnabled) {
        MaxDurationSettingRow(
            currentValue = state.autoStopMinutes,
            onAction = onAction,
            enabled = enabled,
            autoStop = true,
        )
    }
}

@Composable
internal fun MaxDurationSettingRow(
    currentValue: Int,
    onAction: (SettingsScreenAction) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    autoStop: Boolean = false,
) {
    val showDialog = remember { mutableStateOf(false) }

    // Convert minutes to hours and minutes for display and dialog
    val hours = currentValue / 60
    val minutes = currentValue % 60

    MaxDurationSettingItem(
        autoStop = autoStop,
        currentHours = hours,
        currentMinutes = minutes,
        onClick = { showDialog.value = true },
        modifier = modifier,
        enabled = enabled,
    )

    if (showDialog.value) {
        DurationPickerDialog(
            autoStop = autoStop,
            currentHours = hours,
            currentMinutes = minutes,
            onDismiss = { showDialog.value = false },
            onConfirm = { newHours, newMinutes ->
                val totalMinutes = (newHours * 60) + newMinutes
                onAction(if (autoStop) SettingsScreenAction.SetAutoStopMinutes(totalMinutes)
                    else SettingsScreenAction.SetMaxRecordingDuration(totalMinutes))
                showDialog.value = false
            }
        )
    }
}

@Composable
internal fun AuthorNameSettingRow(
    currentAuthorName: String,
    onAction: (SettingsScreenAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val showDialog = remember { mutableStateOf(false) }
    val showInfoDialog = remember { mutableStateOf(false) }

    AuthorNameSettingItem(
        currentAuthorName = currentAuthorName,
        onClick = { showDialog.value = true },
        onClickInfo = { showInfoDialog.value = true },
        modifier = modifier,
    )

    if (showDialog.value) {
        AuthorNameEditDialog(
            currentName = currentAuthorName,
            onDismiss = { showDialog.value = false },
            onConfirm = { newName ->
                onAction(SettingsScreenAction.SetRecordAuthorName(newName))
                showDialog.value = false
            }
        )
    }

    if (showInfoDialog.value) {
        SettingsInfoDialog(showInfoDialog, stringResource(R.string.info_record_author_name))
    }
}

@Composable
fun MaxDurationSettingItem(
    currentHours: Int,
    currentMinutes: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    autoStop: Boolean = false,
) {
    androidx.compose.material3.ListItem(
        modifier = modifier.clickable(enabled = enabled, onClick = onClick)
            .alpha(if (enabled) 1f else DISABLED_ALPHA),
        leadingContent = { Icon(painterResource(R.drawable.ic_access_time), null) },
        headlineContent = { Text(stringResource(if (autoStop) R.string.auto_stop_after else R.string.recording_duration)) },
        supportingContent = { Text(stringResource(if (autoStop) R.string.auto_stop_hint else R.string.recording_duration_subtitle)) },
        trailingContent = {
            Text(formatDurationDisplay(currentHours, currentMinutes),
                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
    )
}

/**
 * Formats a duration specified in hours and minutes into a human-readable string.
 *
 * @param hours The number of hours (0-23)
 * @param minutes The number of minutes (0-59)
 * @return A formatted string like "2h 30m", "5h 0m", "45m", or "0m"
 *
 * Examples:
 * - formatDurationDisplay(2, 30) returns "2h 30m"
 * - formatDurationDisplay(5, 0) returns "5h 0m"
 * - formatDurationDisplay(0, 45) returns "45m"
 * - formatDurationDisplay(0, 0) returns "0m"
 */
@Composable
fun formatDurationDisplay(hours: Int, minutes: Int): String {
    return when {
        hours > 0 && minutes > 0 -> {
            stringResource(R.string.duration_hours_and_minutes, hours, minutes)
        }
        hours > 0 -> {
            stringResource(R.string.duration_hours_and_minutes, hours, minutes)
        }
        minutes > 0 -> {
            stringResource(R.string.duration_minutes, minutes)
        }
        else -> {
            stringResource(R.string.duration_minutes, 0)
        }
    }
}

@Preview
@Composable
fun SettingsScreenPreview() {
    SettingsScreen({}, {}, {}, uiState = SettingsState(
        isDynamicColors = true,
        isDarkTheme = false,
        isKeepScreenOn = false,
        isShowRenameDialog = true,
        isRecordingSettingEditable = true,
        nameFormats = listOf(NameFormatItem(NameFormat.Record, "Name text")),
        selectedNameFormat = NameFormatItem(NameFormat.Record, "Name text"),
        recordingSettings = listOf(RecordingSetting(
                recordingFormat = ChipItem(id = 0, value = RecordingFormat.M4a, name = "M4a", isSelected = true),
                sampleRates = listOf(
                    ChipItem(id = 0, value = SampleRate.SR16000, name = "16 kHz", isSelected = false),
                    ChipItem(id = 0, value = SampleRate.SR22050, name = "22.05 kHz", isSelected = false),
                    ChipItem(id = 0, value = SampleRate.SR32000, name = "32 kHz", isSelected = false),
                    ChipItem(id = 1, value = SampleRate.SR44100, name = "44.1 kHz", isSelected = true),
                    ChipItem(id = 1, value = SampleRate.SR48000, name = "48 kHz", isSelected = false),
                ),
                bitRates = listOf(
                    ChipItem(id = 0, value = BitRate.BR48, name = "48 kbps", isSelected = false),
                    ChipItem(id = 0, value = BitRate.BR96, name = "96 kbps", isSelected = false),
                    ChipItem(id = 1, value = BitRate.BR128, name = "128 kbps", isSelected = true),
                    ChipItem(id = 1, value = BitRate.BR192, name = "192 kbps", isSelected = false),
                ),
                channelCounts = listOf(
                    ChipItem(id = 0, value = ChannelCount.Mono, name = "Mono", isSelected = false),
                    ChipItem(id = 1, value = ChannelCount.Stereo, name = "Stereo", isSelected = true),
                )
            ),
        ),
        sizePerMin = "10",
        recordingSettingsText = "recordingSettingsText",
        totalRecordCount = 10,
        totalRecordDuration = 1000500,
        availableSpaceMills = 1010101010,
        availableSpaceBytes = 2020202020,
        appName = "App Name",
        appVersion = "1.0.0",
        maxRecordingDurationMinutes = 120,
        recordAuthorName = "Author name",
    ), {})
}
