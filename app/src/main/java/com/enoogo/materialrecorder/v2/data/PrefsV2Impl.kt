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

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.enoogo.materialrecorder.AppConstants.PREF_KEY_ACTIVE_RECORD
import com.enoogo.materialrecorder.AppConstants.PREF_KEY_IS_APP_V2
import com.enoogo.materialrecorder.AppConstants.PREF_KEY_IS_FIRST_RUN
import com.enoogo.materialrecorder.AppConstants.PREF_KEY_IS_LEGACY_APP_USER
import com.enoogo.materialrecorder.AppConstants.PREF_KEY_KEEP_SCREEN_ON
import com.enoogo.materialrecorder.AppConstants.PREF_KEY_RECORD_COUNTER
import com.enoogo.materialrecorder.AppConstants.PREF_KEY_SETTING_BITRATE
import com.enoogo.materialrecorder.AppConstants.PREF_KEY_SETTING_CHANNEL_COUNT
import com.enoogo.materialrecorder.AppConstants.PREF_KEY_SETTING_NAMING_FORMAT
import com.enoogo.materialrecorder.AppConstants.PREF_KEY_SETTING_RECORDING_FORMAT
import com.enoogo.materialrecorder.AppConstants.PREF_KEY_SETTING_SAMPLE_RATE
import com.enoogo.materialrecorder.AppConstants.PREF_NAME
import com.enoogo.materialrecorder.AppConstantsV2
import com.enoogo.materialrecorder.v2.DefaultValues
import com.enoogo.materialrecorder.v2.data.model.AudioSource
import com.enoogo.materialrecorder.v2.data.model.BitRate
import com.enoogo.materialrecorder.v2.data.model.ChannelCount
import com.enoogo.materialrecorder.v2.data.model.NameFormat
import com.enoogo.materialrecorder.v2.data.model.NameFormatToken
import com.enoogo.materialrecorder.v2.data.model.RecordingFormat
import com.enoogo.materialrecorder.v2.data.model.SampleRate
import com.enoogo.materialrecorder.v2.data.model.SortOrder
import com.enoogo.materialrecorder.v2.data.model.WaveformMode
import com.enoogo.materialrecorder.v2.data.model.convertToBitRate
import com.enoogo.materialrecorder.v2.data.model.convertToChannelCount
import com.enoogo.materialrecorder.v2.data.model.convertToNameFormat
import com.enoogo.materialrecorder.v2.data.model.convertToNameFormatTokens
import com.enoogo.materialrecorder.v2.data.model.convertToRecordingFormat
import com.enoogo.materialrecorder.v2.data.model.convertToSampleRate
import com.enoogo.materialrecorder.v2.data.model.convertToSortOrder
import com.enoogo.materialrecorder.v2.data.model.serialize
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * App V2 preferences implementation
 */
@Singleton
class PrefsV2Impl @Inject internal constructor(@ApplicationContext context: Context) : PrefsV2 {

    private val sharedPreferences: SharedPreferences =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    private val _isDarkThemeFlow = MutableStateFlow(
        sharedPreferences.getBoolean(PREF_KEY_IS_DARK_THEME, DefaultValues.IS_DARK_THEME)
    )

    override val isDarkThemeFlow: StateFlow<Boolean> = _isDarkThemeFlow.asStateFlow()

    private val _isDynamicThemeFlow = MutableStateFlow(
        sharedPreferences.getBoolean(PREF_KEY_IS_DYNAMIC_THEME, DefaultValues.IS_DYNAMIC_THEME)
    )

    override val isDynamicThemeFlow: StateFlow<Boolean> = _isDynamicThemeFlow.asStateFlow()

    override val isFirstRun: Boolean
        get() = sharedPreferences.getBoolean(PREF_KEY_IS_FIRST_RUN, true)

    override fun confirmFirstRunExecuted() {
        sharedPreferences.edit {
            putBoolean(PREF_KEY_IS_FIRST_RUN, false) //Set to False, because next app start won't be first
        }
    }

    override var isLocalStorageInfoShown: Boolean
        get() = sharedPreferences.getBoolean(PREF_KEY_IS_LOCAL_STORAGE_INFO_SHOWN, false)
        set(value) {
            sharedPreferences.edit {
                putBoolean(PREF_KEY_IS_LOCAL_STORAGE_INFO_SHOWN, value)
            }
        }

    override var saveToFolder: Boolean
        get() = sharedPreferences.getBoolean("save_to_folder", true)
        set(value) = sharedPreferences.edit { putBoolean("save_to_folder", value) }

    override var recordingTree: String?
        get() = sharedPreferences.getString("recording_tree", null)
        set(value) = sharedPreferences.edit { putString("recording_tree", value) }

    override var askToRenameAfterRecordingStopped: Boolean
        get() = sharedPreferences.getBoolean(
            PREF_KEY_ASK_TO_RENAME_AFTER_RECORDING_STOPPED, DefaultValues.IS_ASK_TO_RENAME
        )
        set(value) {
            sharedPreferences.edit {
                putBoolean(PREF_KEY_ASK_TO_RENAME_AFTER_RECORDING_STOPPED, value)
            }
        }

    override var customDescriptionFormat: List<NameFormatToken>
        get() = sharedPreferences.getString("description_tokens", null)?.convertToNameFormatTokens().orEmpty()
        set(value) = sharedPreferences.edit { putString("description_tokens", value.serialize()) }

    override var autoLocation: Boolean
        get() = sharedPreferences.getBoolean("auto_location", false)
        set(value) = sharedPreferences.edit { putBoolean("auto_location", value) }

    override var saveLocationToFile: Boolean
        get() = sharedPreferences.getBoolean("embed_location", true)
        set(value) = sharedPreferences.edit { putBoolean("embed_location", value) }

    override var autoDescription: Boolean
        get() = sharedPreferences.getBoolean("auto_description", true)
        set(value) = sharedPreferences.edit { putBoolean("auto_description", value) }

    override var descriptionFormat: NameFormat?
        get() = sharedPreferences.getString("description_format", null)?.convertToNameFormat()
        set(value) = sharedPreferences.edit { putString("description_format", value?.name) }

    override var saveDescriptionToFile: Boolean
        get() = sharedPreferences.getBoolean(
            PREF_KEY_SAVE_DESCRIPTION_TO_FILE, DefaultValues.IS_SAVE_DESCRIPTION_TO_FILE
        )
        set(value) {
            sharedPreferences.edit {
                putBoolean(PREF_KEY_SAVE_DESCRIPTION_TO_FILE, value)
            }
        }

    override var alwaysUseBluetoothMic: Boolean
        get() = sharedPreferences.getBoolean(
            PREF_KEY_ALWAYS_USE_BLUETOOTH_MIC, DefaultValues.IS_ALWAYS_USE_BLUETOOTH_MIC
        )
        set(value) {
            sharedPreferences.edit {
                putBoolean(PREF_KEY_ALWAYS_USE_BLUETOOTH_MIC, value)
            }
        }

    override var activeRecordId: Long
        get() = sharedPreferences.getLong(PREF_KEY_ACTIVE_RECORD, -1)
        set(value) {
            sharedPreferences.edit {
                putLong(PREF_KEY_ACTIVE_RECORD, value)
            }
        }

    override var recordedRecordId: Long
        get() = sharedPreferences.getLong(PREF_KEY_RECORDED_RECORD_ID, -1)
        set(value) {
            sharedPreferences.edit {
                putLong(PREF_KEY_RECORDED_RECORD_ID, value)
            }
        }

    override var recordedRecordPartCounter: Int
        get() = sharedPreferences.getInt(PREF_KEY_RECORDED_RECORD_PART_COUNTER, 0)
        set(value) {
            sharedPreferences.edit {
                putInt(PREF_KEY_RECORDED_RECORD_PART_COUNTER, value)
            }
        }

    override var recordedRecordBaseName: String?
        get() = sharedPreferences.getString(PREF_KEY_RECORDED_RECORD_BASE_NAME, null)
        set(value) {
            sharedPreferences.edit {
                putString(PREF_KEY_RECORDED_RECORD_BASE_NAME, value)
            }
        }

    override val recordCounter: Long
        get() = sharedPreferences.getLong(PREF_KEY_RECORD_COUNTER, 1)

    override fun incrementRecordCounter() {
        sharedPreferences.edit {
            putLong(PREF_KEY_RECORD_COUNTER, recordCounter + 1)
        }
    }

    override var isKeepScreenOn: Boolean
        get() = sharedPreferences.getBoolean(PREF_KEY_KEEP_SCREEN_ON, DefaultValues.IS_KEEP_SCREEN_ON)
        set(value) {
            sharedPreferences.edit {
                putBoolean(PREF_KEY_KEEP_SCREEN_ON, value)
            }
        }

    override var recordsSortOrder: SortOrder
        get() = sharedPreferences.getString(
            PREF_KEY_RECORDS_SORT_ORDER,
            SortOrder.DateAsc.toString()
        )?.convertToSortOrder() ?: SortOrder.DateAsc
        set(value) {
            sharedPreferences.edit {
                putString(PREF_KEY_RECORDS_SORT_ORDER, value.toString())
            }
        }

    override var isDynamicTheme: Boolean
        get() = sharedPreferences.getBoolean(PREF_KEY_IS_DYNAMIC_THEME, DefaultValues.IS_DYNAMIC_THEME)
        set(value) {
            sharedPreferences.edit {
                putBoolean(PREF_KEY_IS_DYNAMIC_THEME, value)
            }
            _isDynamicThemeFlow.value = value
        }

    override var isDarkTheme: Boolean
        get() = sharedPreferences.getBoolean(PREF_KEY_IS_DARK_THEME, DefaultValues.IS_DARK_THEME)
        set(value) {
            sharedPreferences.edit {
                putBoolean(PREF_KEY_IS_DARK_THEME, value)
            }
            _isDarkThemeFlow.value = value
        }

    override var isAppV2: Boolean
        get() = sharedPreferences.getBoolean(PREF_KEY_IS_APP_V2, DefaultValues.IS_APP_V2)
        set(value) {
            sharedPreferences.edit {
                putBoolean(PREF_KEY_IS_APP_V2, value)
            }
        }

    override var isLegacyAppUser: Boolean
        get() = sharedPreferences.getBoolean(PREF_KEY_IS_LEGACY_APP_USER, DefaultValues.IS_LEGACY_APP_USER)
        set(value) {
            sharedPreferences.edit {
                putBoolean(PREF_KEY_IS_LEGACY_APP_USER, value)
            }
        }

    override var settingNamingFormat: NameFormat
        get() = sharedPreferences.getString(
            PREF_KEY_SETTING_NAMING_FORMAT,
            DefaultValues.DefaultNameFormat.name
        )?.convertToNameFormat() ?: DefaultValues.DefaultNameFormat
        set(value) {
            sharedPreferences.edit {
                putString(PREF_KEY_SETTING_NAMING_FORMAT, value.name)
            }
        }

    override var customNameFormat: List<NameFormatToken>
        get() = sharedPreferences.getString(PREF_KEY_CUSTOM_NAME_FORMAT, null)
            ?.convertToNameFormatTokens() ?: emptyList()
        set(value) {
            sharedPreferences.edit {
                putString(PREF_KEY_CUSTOM_NAME_FORMAT, value.serialize())
            }
        }

    override var settingRecordingFormat: RecordingFormat
        get() = sharedPreferences.getString(
            PREF_KEY_SETTING_RECORDING_FORMAT,
            DefaultValues.DefaultRecordingFormat.value
        )?.convertToRecordingFormat() ?: DefaultValues.DefaultRecordingFormat
        set(value) {
            sharedPreferences.edit {
                putString(PREF_KEY_SETTING_RECORDING_FORMAT, value.value)
            }
        }

    override var settingSampleRate: SampleRate
        get() = sharedPreferences.getInt(
            PREF_KEY_SETTING_SAMPLE_RATE,
            DefaultValues.DefaultSampleRate.value
        ).convertToSampleRate() ?: DefaultValues.DefaultSampleRate
        set(value) {
            sharedPreferences.edit {
                putInt(PREF_KEY_SETTING_SAMPLE_RATE, value.value)
            }
        }

    override var settingBitrate: BitRate
        get() = sharedPreferences.getInt(
            PREF_KEY_SETTING_BITRATE,
            DefaultValues.DefaultBitRate.value
        ).convertToBitRate() ?: DefaultValues.DefaultBitRate
        set(value) {
            sharedPreferences.edit {
                putInt(PREF_KEY_SETTING_BITRATE, value.value)
            }
        }

    override var settingChannelCount: ChannelCount
        get() = sharedPreferences.getInt(
            PREF_KEY_SETTING_CHANNEL_COUNT,
            DefaultValues.DefaultChannelCount.value
        ).convertToChannelCount() ?: DefaultValues.DefaultChannelCount
        set(value) {
            sharedPreferences.edit {
                putInt(PREF_KEY_SETTING_CHANNEL_COUNT, value.value)
            }
        }

    override var settingAudioSource: AudioSource
        get() = sharedPreferences.getInt(
            PREF_KEY_SETTING_AUDIO_SOURCE,
            DefaultValues.DefaultAudioSource.value
        ).let { AudioSource.fromValue(it) }
        set(value) {
            sharedPreferences.edit {
                putInt(PREF_KEY_SETTING_AUDIO_SOURCE, value.value)
            }
        }

    private val autoSelect = MutableStateFlow(sharedPreferences.getBoolean("auto_select_on_tap", true))
    override val autoSelectOnTapFlow = autoSelect.asStateFlow()
    override var autoSelectOnTap: Boolean
        get() = autoSelect.value
        set(value) {
            sharedPreferences.edit { putBoolean("auto_select_on_tap", value) }
            autoSelect.value = value
        }

    override var preRecordSeconds: Int
        get() {
            // Only an explicit selection was stored in 1.3.0. Leave untouched installs on the new default.
            val oldMinutes = sharedPreferences.getInt("pre_record_minutes", 0)
            val fallback = if (oldMinutes in 1..5) oldMinutes * 60 else DefaultValues.PRE_RECORD_SECONDS
            return sharedPreferences.getInt("pre_record_seconds", fallback)
                .coerceIn(DefaultValues.PRE_RECORD_SECONDS_RANGE)
        }
        set(value) {
            sharedPreferences.edit {
                putInt("pre_record_seconds", value.coerceIn(DefaultValues.PRE_RECORD_SECONDS_RANGE))
                remove("pre_record_minutes")
            }
        }

    override var seekPrecision: Int
        get() = sharedPreferences.getInt("seek_precision", DefaultValues.SEEK_PRECISION)
            .coerceIn(DefaultValues.SEEK_PRECISION_RANGE)
        set(value) {
            sharedPreferences.edit { putInt("seek_precision", value.coerceIn(DefaultValues.SEEK_PRECISION_RANGE)) }
        }

    override var realtimeWaveform: Boolean
        get() = sharedPreferences.getBoolean("realtime_waveform", DefaultValues.REALTIME_WAVEFORM)
        set(value) { sharedPreferences.edit { putBoolean("realtime_waveform", value) } }

    override var waveformMode: WaveformMode
        get() = WaveformMode.fromKey(sharedPreferences.getString("waveform_mode", null))
        set(value) { sharedPreferences.edit { putString("waveform_mode", value.key) } }

    override var autoStopEnabled: Boolean
        get() = sharedPreferences.getBoolean("auto_stop_enabled", false)
        set(value) { sharedPreferences.edit { putBoolean("auto_stop_enabled", value) } }

    override var autoStopMinutes: Int
        get() = sharedPreferences.getInt("auto_stop_minutes", 60).coerceIn(1, 1439)
        set(value) { sharedPreferences.edit { putInt("auto_stop_minutes", value.coerceIn(1, 1439)) } }

    override var maxRecordingDurationMills: Int
        get() = sharedPreferences.getInt(
            PREF_KEY_MAX_RECORDING_DURATION_MILLS,
            AppConstantsV2.DEFAULT_MAX_RECORDING_DURATION_MS
        )
        set(value) {
            sharedPreferences.edit {
                putInt(PREF_KEY_MAX_RECORDING_DURATION_MILLS, value)
            }
        }

    override var recordAuthorName: String
        get() = sharedPreferences.getString(
            PREF_KEY_RECORD_AUTHOR_NAME,
            DefaultValues.DEFAULT_RECORD_AUTHOR_NAME
        ) ?: DefaultValues.DEFAULT_RECORD_AUTHOR_NAME
        set(value) {
            sharedPreferences.edit {
                putString(PREF_KEY_RECORD_AUTHOR_NAME, value)
            }
        }

    override fun resetRecordingSettings() {
        sharedPreferences.edit {
            putString(
                PREF_KEY_SETTING_RECORDING_FORMAT,
                DefaultValues.DefaultRecordingFormat.value
            )
            putInt(
                PREF_KEY_SETTING_SAMPLE_RATE,
                DefaultValues.DefaultSampleRate.value
            )
            putInt(
                PREF_KEY_SETTING_BITRATE,
                DefaultValues.DefaultBitRate.value
            )
            putInt(
                PREF_KEY_SETTING_CHANNEL_COUNT,
                DefaultValues.DefaultChannelCount.value
            )
        }
    }

    override fun fullPreferenceReset() {
        autoSelect.value = true
        sharedPreferences.edit {
            clear()
        }
    }

    companion object {
        private const val PREF_KEY_ASK_TO_RENAME_AFTER_RECORDING_STOPPED =
            "ask_to_rename_after_recording_stopped"
        private const val PREF_KEY_RECORDED_RECORD_ID = "recorded_record_id"
        private const val PREF_KEY_RECORDED_RECORD_PART_COUNTER = "recorded_record_part_counter"
        private const val PREF_KEY_RECORDED_RECORD_BASE_NAME = "recorded_record_base_name"
        private const val PREF_KEY_RECORDS_SORT_ORDER = "pref_records_sort_order"
        private const val PREF_KEY_IS_DYNAMIC_THEME = "pref_is_dynamic_theme"
        private const val PREF_KEY_IS_DARK_THEME = "pref_is_dark_theme"
        private const val PREF_KEY_MAX_RECORDING_DURATION_MILLS = "pref_key_max_recording_duration_mills"
        private const val PREF_KEY_SETTING_AUDIO_SOURCE = "pref_key_setting_audio_source"
        private const val PREF_KEY_RECORD_AUTHOR_NAME = "pref_key_record_author_name"
        private const val PREF_KEY_SAVE_DESCRIPTION_TO_FILE = "pref_key_save_description_to_file"
        private const val PREF_KEY_IS_LOCAL_STORAGE_INFO_SHOWN = "pref_key_is_local_storage_info_shown"
        private const val PREF_KEY_CUSTOM_NAME_FORMAT = "pref_key_custom_name_format"
        private const val PREF_KEY_ALWAYS_USE_BLUETOOTH_MIC = "pref_key_always_use_bluetooth_mic"
    }
}
