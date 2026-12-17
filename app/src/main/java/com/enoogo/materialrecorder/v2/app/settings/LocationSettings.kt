package com.enoogo.materialrecorder.v2.app.settings

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.widget.Toast
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.enoogo.materialrecorder.v2.audio.locationIssue
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.enoogo.materialrecorder.R

@Composable
internal fun LocationSettings(
    state: SettingsState,
    supported: Boolean,
    onAction: (SettingsScreenAction) -> Unit,
) {
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val granted = it.values.any { allowed -> allowed }
        onAction(SettingsScreenAction.SetAutoLocation(granted))
        if (!granted) Toast.makeText(context, R.string.location_permission_needed, Toast.LENGTH_LONG).show()
    }
    SettingsItemCheckBox(
        state.autoLocation, stringResource(R.string.auto_location), R.drawable.ic_location_on,
        { enabled ->
            if (enabled && context.checkSelfPermission(ACCESS_COARSE_LOCATION) != PERMISSION_GRANTED) {
                permission.launch(arrayOf(ACCESS_COARSE_LOCATION, ACCESS_FINE_LOCATION))
            } else onAction(SettingsScreenAction.SetAutoLocation(enabled))
        }
    )
    val hint = when {
        state.autoLocation -> context.locationIssue()
        context.checkSelfPermission(ACCESS_COARSE_LOCATION) == PERMISSION_GRANTED -> R.string.location_opt_in
        else -> null
    }
    if (hint != null) {
        Text(stringResource(hint), Modifier.padding(start = 56.dp, end = 16.dp, bottom = 8.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    }
    if (state.autoLocation) {
        SettingsItemCheckBox(
            supported && state.saveLocationToFile,
            stringResource(if (supported) R.string.embed_address else R.string.address_app_only),
            R.drawable.ic_save_alt,
            { onAction(SettingsScreenAction.SetWriteLocation(it)) },
            enabled = supported
        )
    }
}
