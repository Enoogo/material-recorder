package com.enoogo.materialrecorder.v2.app.settings

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.enoogo.materialrecorder.R
import com.enoogo.materialrecorder.app.tile.RecordingTileState
import com.enoogo.materialrecorder.v2.audio.AudioRecordingService

@Composable
internal fun PreRecordingSettings(
    state: SettingsState,
    status: RecordingTileState.Status,
    onAction: (SettingsScreenAction) -> Unit,
) {
    val context = LocalContext.current
    var choosing by remember { mutableStateOf(false) }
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
    ListItem(
        modifier = Modifier.clickable { choosing = true },
        leadingContent = { Icon(painterResource(R.drawable.ic_access_time), null) },
        headlineContent = { Text(stringResource(R.string.pre_record_window)) },
        trailingContent = { Text(stringResource(R.string.pre_record_minutes, state.preRecordMinutes)) },
    )
    Text(
        stringResource(R.string.pre_record_hint), Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    if (choosing) AlertDialog(
        onDismissRequest = { choosing = false },
        title = { Text(stringResource(R.string.pre_record_window)) },
        text = {
            Column(Modifier.selectableGroup()) {
                for (minutes in 1..5) {
                    val selected = minutes == state.preRecordMinutes
                    ListItem(
                        modifier = Modifier.selectable(selected, role = Role.RadioButton) {
                            onAction(SettingsScreenAction.SetPreRecordMinutes(minutes))
                            if (status.buffering) AudioRecordingService.resizePreRecording(context)
                            choosing = false
                        },
                        leadingContent = { RadioButton(selected, onClick = null) },
                        headlineContent = { Text(stringResource(R.string.pre_record_minutes, minutes)) },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { choosing = false }) { Text(stringResource(R.string.btn_cancel)) }
        },
    )
}
