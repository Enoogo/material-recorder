package com.enoogo.materialrecorder.v2.app.home

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconToggleButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.enoogo.materialrecorder.R

@Composable
internal fun HomePlaybackControls(state: HomeScreenState, onAction: (HomeScreenAction) -> Unit) {
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/wav")) {
        if (it != null) onAction(HomeScreenAction.ExportClip(it))
    }
    Row(
        modifier = Modifier.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        FilledTonalIconButton(
            onClick = { onAction(if (state.showPause) HomeScreenAction.OnPauseClick else HomeScreenAction.OnPlayClick) },
            modifier = Modifier.size(52.dp)
        ) {
            Icon(painterResource(if (state.showPause) R.drawable.ic_pause else R.drawable.ic_play),
                stringResource(if (state.showPause) R.string.button_pause else R.string.btn_play),
                Modifier.size(28.dp))
        }
        if (state.showStop || state.markers.first != null) {
            IconButton(onClick = { onAction(HomeScreenAction.MarkPosition) }) {
                Icon(painterResource(R.drawable.ic_bookmark_add), stringResource(R.string.mark_position))
            }
            val range = state.markers.range
            if (state.markers.second != null) {
                FilledIconToggleButton(
                    checked = state.looping,
                    enabled = range != null,
                    onCheckedChange = { onAction(HomeScreenAction.ToggleLoop) }
                ) {
                    Icon(painterResource(R.drawable.ic_repeat), stringResource(R.string.repeat_selection))
                }
                IconButton(
                    enabled = range != null && !state.exporting,
                    onClick = { export.launch("${state.recordName}_${range?.first}-${range?.last}.wav") }
                ) {
                    if (state.exporting) CircularProgressIndicator(Modifier.size(22.dp))
                    else Icon(painterResource(R.drawable.ic_save_alt), stringResource(R.string.export_selection))
                }
            }
            PlaybackSpeedMenu(state.playbackSpeed, { onAction(HomeScreenAction.OnPlaybackSpeedClick(it)) }, 1f, true)
        }
    }
}
