package com.enoogo.materialrecorder.v2.app.settings

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.enoogo.materialrecorder.R
import com.enoogo.materialrecorder.app.tile.RecordingTileState
import com.enoogo.materialrecorder.v2.DefaultValues
import com.enoogo.materialrecorder.v2.audio.AudioRecordingService

@Composable
internal fun PreRecordingSettings(
    state: SettingsState,
    status: RecordingTileState.Status,
    onAction: (SettingsScreenAction) -> Unit,
) {
    val context = LocalContext.current
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == Activity.RESULT_OK && it.data != null) {
            AudioRecordingService.startPreRecording(context, it.resultCode, it.data)
        }
    }
    fun begin() {
        if (state.selectedAudioSource.isSystemAudio) {
            try {
                val manager = checkNotNull(context.getSystemService(MediaProjectionManager::class.java))
                consent.launch(manager.createScreenCaptureIntent())
            } catch (_: RuntimeException) {
                Toast.makeText(context, R.string.pre_record_failed, Toast.LENGTH_LONG).show()
            }
        } else AudioRecordingService.startPreRecording(context)
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) begin()
        else Toast.makeText(context, R.string.msg_permission_microphone_denied, Toast.LENGTH_LONG).show()
    }
    Text(
        stringResource(R.string.pre_record), Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary
    )
    SettingsItemCheckBox(
        status.preRecording, stringResource(R.string.pre_record_enable), R.drawable.ic_tile_pre_record,
        { enable ->
            when {
                !enable -> AudioRecordingService.disablePreRecording(context)
                ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED -> begin()
                else -> permission.launch(Manifest.permission.RECORD_AUDIO)
            }
        },
        enabled = !status.active || status.preRecording,
    )
    NumericSetting(
        title = stringResource(R.string.pre_record_window),
        icon = R.drawable.ic_access_time,
        value = state.preRecordSeconds,
        unit = stringResource(R.string.pre_record_seconds_unit),
        range = DefaultValues.PRE_RECORD_SECONDS_RANGE,
    ) { seconds ->
        onAction(SettingsScreenAction.SetPreRecordSeconds(seconds))
        if (status.buffering) AudioRecordingService.resizePreRecording(context)
    }
    Text(
        stringResource(R.string.pre_record_hint), Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}
