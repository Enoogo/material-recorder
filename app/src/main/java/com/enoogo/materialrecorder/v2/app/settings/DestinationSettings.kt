package com.enoogo.materialrecorder.v2.app.settings

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.enoogo.materialrecorder.R
import com.enoogo.materialrecorder.v2.data.DEFAULT_RECORDING_FOLDER
import com.enoogo.materialrecorder.v2.data.folderLabel

private class LocalFolder : ActivityResultContracts.OpenDocumentTree() {
    override fun createIntent(context: Context, input: Uri?): Intent =
        super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
}

@Composable
internal fun DestinationSettings(
    state: SettingsState,
    onAction: (SettingsScreenAction) -> Unit,
    enabled: Boolean = true,
) {
    val context = LocalContext.current
    val tree = state.recordingTree?.let(Uri::parse)
    fun select(folder: Boolean, uri: Uri? = tree) {
        onAction(SettingsScreenAction.SetDestination(folder, uri?.toString()))
    }
    fun failed() = Toast.makeText(context, R.string.folder_inaccessible, Toast.LENGTH_LONG).show()
    val picker = rememberLauncherForActivityResult(LocalFolder()) { uri ->
        if (uri != null) {
            try {
                // Previous grants remain necessary to play recordings from earlier folders.
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
                select(true, uri)
            } catch (_: RuntimeException) {
                failed()
            }
        }
    }
    var needsPermission by remember {
        mutableStateOf(Build.VERSION.SDK_INT < 29 && context.checkSelfPermission(
            Manifest.permission.WRITE_EXTERNAL_STORAGE
        ) != PackageManager.PERMISSION_GRANTED)
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        needsPermission = !it
        if (it) select(true, null) else failed()
    }
    fun useDefault() {
        if (needsPermission) permission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        else select(true, null)
    }

    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(stringResource(R.string.record_destination), style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(bottom = 4.dp))
        Column(Modifier.selectableGroup()) {
            DestinationRow(state.saveToFolder, enabled, stringResource(R.string.phone_folder),
                tree?.let(::folderLabel) ?: DEFAULT_RECORDING_FOLDER) {
                if (tree == null) useDefault() else select(true)
            }
            if (state.saveToFolder) {
                Row(Modifier.padding(start = 32.dp)) {
                    TextButton(enabled = enabled, onClick = {
                        try {
                            picker.launch(tree?.let {
                                DocumentsContract.buildDocumentUriUsingTree(it, DocumentsContract.getTreeDocumentId(it))
                            })
                        } catch (_: RuntimeException) { failed() }
                    }) { Text(stringResource(R.string.choose_folder)) }
                    if (tree != null || needsPermission) {
                        TextButton(enabled = enabled, onClick = ::useDefault) {
                            Text(stringResource(if (tree != null) R.string.default_folder else R.string.allow_folder))
                        }
                    }
                }
            }
            DestinationRow(!state.saveToFolder, enabled, stringResource(R.string.app_storage),
                stringResource(R.string.app_storage_hint)) { select(false) }
        }
        Text(stringResource(R.string.destination_hint), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun DestinationRow(selected: Boolean, enabled: Boolean, title: String, detail: String, select: () -> Unit) {
    Row(Modifier.fillMaxWidth().selectable(selected, enabled, Role.RadioButton, onClick = select)
        .padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick = null, enabled = enabled)
        Column(Modifier.padding(start = 16.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
