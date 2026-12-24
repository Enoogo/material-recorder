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

package com.enoogo.materialrecorder.v2.data

import com.enoogo.materialrecorder.v2.data.model.AudioSource
import com.enoogo.materialrecorder.v2.data.model.BitRate
import com.enoogo.materialrecorder.v2.data.model.ChannelCount
import com.enoogo.materialrecorder.v2.data.model.NameFormat
import com.enoogo.materialrecorder.v2.data.model.NameFormatToken
import com.enoogo.materialrecorder.v2.data.model.RecordingFormat
import com.enoogo.materialrecorder.v2.data.model.SampleRate
import com.enoogo.materialrecorder.v2.data.model.SortOrder
import com.enoogo.materialrecorder.v2.data.model.WaveformMode
import kotlinx.coroutines.flow.StateFlow

interface PrefsV2 {
    val isFirstRun: Boolean
    fun confirmFirstRunExecuted()

    /** Whether the "records are stored locally" info dialog has already been shown on Home screen. */
    var isLocalStorageInfoShown: Boolean

    var saveToFolder: Boolean
    var recordingTree: String?

    var askToRenameAfterRecordingStopped: Boolean

    /** Last chosen state of the "Also save to audio file" checkbox in the description dialog. */
    var customDescriptionFormat: List<NameFormatToken>
    var autoLocation: Boolean
    var saveLocationToFile: Boolean
    var autoDescription: Boolean
    /** Null follows the final file name, including collision and segment suffixes. */
    var descriptionFormat: NameFormat?
    var saveDescriptionToFile: Boolean

    /** When true, Bluetooth microphone routing is enabled automatically when a device is available. */
    var alwaysUseBluetoothMic: Boolean

    var activeRecordId: Long
    //Stores the last recorded record id. It is not gets cleared after recording stops.
    // It gets overwritten after new recording starts.
    var recordedRecordId: Long
    var recordedRecordPartCounter: Int
    var recordedRecordBaseName: String?

    val recordCounter: Long
    fun incrementRecordCounter()

    var isKeepScreenOn: Boolean

    var recordsSortOrder: SortOrder

    var isDynamicTheme: Boolean
    val isDynamicThemeFlow: StateFlow<Boolean>
    var isDarkTheme: Boolean
    val isDarkThemeFlow: StateFlow<Boolean>
    var isAppV2: Boolean

    /**
     * Flag indicates that the user previously used the legacy V1 app and intentionally switched to V2.
     * Read-only in V2 — set by V1's SettingsPresenter.confirmSwitchAppV2().
     */
    var isLegacyAppUser: Boolean

    var settingNamingFormat: NameFormat

    /**
     * Tokens of the format built in the name format constructor. Only used for record naming while
     * [settingNamingFormat] is [NameFormat.Custom], but kept stored regardless so that switching to
     * a preset and back does not lose the user's work.
     */
    var customNameFormat: List<NameFormatToken>
    var settingRecordingFormat: RecordingFormat
    var settingSampleRate: SampleRate
    var settingBitrate: BitRate
    var settingChannelCount: ChannelCount
    var settingAudioSource: AudioSource

    var maxRecordingDurationMills: Int
    var autoSelectOnTap: Boolean
    val autoSelectOnTapFlow: StateFlow<Boolean>
    var preRecordSeconds: Int
    var seekPrecision: Int
    var realtimeWaveform: Boolean
    var waveformMode: WaveformMode
    var autoStopEnabled: Boolean
    var autoStopMinutes: Int

    var recordAuthorName: String

    fun resetRecordingSettings()

    fun fullPreferenceReset()
}
