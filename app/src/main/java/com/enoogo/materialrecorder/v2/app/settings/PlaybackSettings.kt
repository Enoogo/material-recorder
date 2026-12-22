package com.enoogo.materialrecorder.v2.app.settings

import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import com.enoogo.materialrecorder.R
import com.enoogo.materialrecorder.v2.DefaultValues
import com.enoogo.materialrecorder.v2.app.EditableText
import com.enoogo.materialrecorder.v2.app.editable

@Composable
internal fun PlaybackSettings(
    realtime: Boolean,
    precision: Int,
    onAction: (SettingsScreenAction) -> Unit,
) {
    SettingsItemCheckBox(
        realtime, stringResource(R.string.waveform_realtime), R.drawable.ic_audiotrack,
        { onAction(SettingsScreenAction.SetRealtimeWaveform(it)) },
        supportingText = stringResource(R.string.waveform_realtime_hint),
    )
    NumericSetting(
        title = stringResource(R.string.seek_precision),
        icon = R.drawable.ic_seek_precision,
        value = precision,
        unit = "×",
        range = DefaultValues.SEEK_PRECISION_RANGE,
        hint = stringResource(R.string.seek_precision_hint, precision),
    ) { onAction(SettingsScreenAction.SetSeekPrecision(it)) }
}

@Composable
internal fun NumericSetting(
    title: String,
    @DrawableRes icon: Int,
    value: Int,
    unit: String,
    range: IntRange,
    hint: String? = null,
    onConfirm: (Int) -> Unit,
) {
    var editing by rememberSaveable { mutableStateOf(false) }
    ListItem(
        modifier = Modifier.clickable { editing = true },
        leadingContent = { Icon(painterResource(icon), null) },
        headlineContent = { Text(title) },
        supportingContent = hint?.let { { Text(it) } },
        trailingContent = { Text("$value $unit") },
    )
    if (!editing) return

    val input = remember(value) { EditableText(value.toString()) }
    val number = input.text.toIntOrNull()?.takeIf { it in range }
    fun save() {
        if (number != null) {
            if (number != value) onConfirm(number)
            editing = false
        }
    }
    AlertDialog(
        onDismissRequest = { editing = false },
        title = { Text(title) },
        text = {
            OutlinedTextField(
                modifier = Modifier.fillMaxWidth().editable(input, autoFocus = true),
                value = input.value,
                onValueChange = { if (it.text.all(Char::isDigit)) input.update(it) },
                suffix = { Text(unit) },
                supportingText = { Text(stringResource(R.string.numeric_range, range.first, range.last)) },
                singleLine = true,
                isError = number == null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { save() }),
            )
        },
        confirmButton = {
            TextButton(onClick = ::save, enabled = number != null) { Text(stringResource(R.string.btn_save)) }
        },
        dismissButton = {
            TextButton(onClick = { editing = false }) { Text(stringResource(R.string.btn_cancel)) }
        },
    )
}
