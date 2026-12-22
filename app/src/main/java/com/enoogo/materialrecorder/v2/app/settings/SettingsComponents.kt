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

import com.enoogo.materialrecorder.v2.app.EditableText
import com.enoogo.materialrecorder.v2.app.editable

import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.platform.LocalUriHandler
import com.enoogo.materialrecorder.v2.data.model.RecordingFormat
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItem
import androidx.compose.ui.semantics.Role
import android.os.Parcelable
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.enoogo.materialrecorder.R
import com.enoogo.materialrecorder.v2.app.InfoAlertDialog
import com.enoogo.materialrecorder.v2.app.components.DISABLED_ALPHA
import com.enoogo.materialrecorder.v2.data.model.SampleRate
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.Dialog

@Composable
fun SettingsItem(
    label: String,
    iconRes: Int,
    onClick: () -> Unit,
) {
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        headlineContent = { Text(label) },
        leadingContent = { Icon(painterResource(iconRes), contentDescription = null) }
    )
}

@Composable
fun SettingsItemText(text: String) {
    Text(
        modifier = Modifier
            .padding(0.dp, 12.dp, 0.dp, 12.dp)
            .fillMaxWidth()
            .wrapContentHeight(),
        text = text,
        style = MaterialTheme.typography.bodyLarge,
    )
}

@Preview(showBackground = true)
@Composable
fun SettingsItemPreview() {
    SettingsItem("Label", R.drawable.ic_color_lens, {})
}

@Composable
fun SettingsItemCheckBox(
    checked: Boolean,
    label: String,
    iconRes: Int,
    onCheckedChange: ((Boolean) -> Unit),
    enabled: Boolean = true,
    supportingText: String? = null,
) {
    ListItem(
        modifier = Modifier.toggleable(
            value = checked,
            enabled = enabled,
            role = Role.Switch,
            onValueChange = onCheckedChange
        ),
        headlineContent = { Text(label) },
        supportingContent = supportingText?.let { { Text(it) } },
        leadingContent = { Icon(painterResource(iconRes), contentDescription = null) },
        trailingContent = { Switch(checked = checked, onCheckedChange = null, enabled = enabled) }
    )
}

@Preview(showBackground = true)
@Composable
fun SettingsItemCheckBoxPreview() {
    SettingsItemCheckBox(true,"Label", R.drawable.ic_color_lens, {})
}

@Composable
fun AppInfoView(appName: String, version: String) {
    val uriHandler = LocalUriHandler.current
    val context = androidx.compose.ui.platform.LocalContext.current
    Column(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("$appName · $version", style = MaterialTheme.typography.titleMedium)
        TextButton(onClick = {
            try {
                uriHandler.openUri("https://github.com/Enoogo/material-recorder")
            } catch (_: IllegalArgumentException) {
                android.widget.Toast.makeText(context, "https://github.com/Enoogo/material-recorder",
                    android.widget.Toast.LENGTH_LONG).show()
            }
        }) {
            Text(stringResource(R.string.project_repository))
            Icon(painterResource(R.drawable.ic_open_in_new), null, Modifier.padding(start = 8.dp).size(18.dp))
        }
        Text("© 2026 Enoogo", style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Preview(showBackground = true)
@Composable
fun AppInfoViewPreview() {
    AppInfoView("App Name", "App Version")
}

@Composable
fun InfoTextView(value: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp, 0.dp, 16.dp, 0.dp),
    ) {
        Text(
            modifier = Modifier
                .fillMaxWidth()
                .wrapContentHeight(),
            text = value,
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.bodyMedium
        )
    }
}

@Preview(showBackground = true)
@Composable
fun InfoTextViewPreview() {
    InfoTextView("InfoTextView")
}

@Composable
fun ResetRecordingSettingsPanel(
    sizePerMin: String,
    recordingSettingsText: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .wrapContentHeight()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .alpha(if (enabled) 1f else DISABLED_ALPHA),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .wrapContentHeight()
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .size(24.dp),
                painter = painterResource(id = R.drawable.ic_settings),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp),
            ) {
                Text(
                    text = stringResource(id = R.string.recording_settings),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
                Text(
                    text = sizePerMin,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = recordingSettingsText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            OutlinedButton(
                onClick = onClick,
                enabled = enabled,
                modifier = Modifier
                    .wrapContentSize(),
            ) {
                Text(
                    text = stringResource(id = R.string.btn_reset),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
fun ResetRecordingSettingsPanelPreview() {
    ResetRecordingSettingsPanel("ResetRecordingSettingsPanel", "m4a, mono", {})
}

@Composable
fun <T: Parcelable> SettingSelector(
    name: String,
    chips: List<ChipItem<T>>,
    onSelect: (ChipItem<T>) -> Unit,
    onClickInfo: () -> Unit,
    enabled: Boolean = true,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize()
            .padding(horizontal = 16.dp)
            .wrapContentHeight()
            .alpha(if (enabled) 1f else DISABLED_ALPHA)
    ) {
        Row(
            modifier = Modifier
                .wrapContentHeight()
                .fillMaxWidth(),
            verticalAlignment = Alignment.Bottom
        ) {
            Text(
                modifier = Modifier
                    .wrapContentHeight()
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(4.dp),
                textAlign = TextAlign.Start,
                text = name,
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.titleSmall
            )
            IconButton(
                onClick = onClickInfo,
                enabled = enabled,
                modifier = Modifier
                    .align(Alignment.CenterVertically),
            ) {
                Icon(
                    modifier = Modifier.size(20.dp),
                    painter = painterResource(id = R.drawable.ic_info),
                    contentDescription = name,
                )
            }
        }

        ChipsPanel(
            modifier = Modifier.wrapContentSize(),
            chips = chips,
            onSelect = onSelect,
            enabled = enabled
        )
    }
}

@Composable
fun <T: Parcelable> ChipComponent(
    modifier: Modifier = Modifier,
    item: ChipItem<T>,
    onSelect: (ChipItem<T>) -> Unit,
    enabled: Boolean = true,
) {
    FilterChip(
        modifier = modifier,
        selected = item.isSelected,
        onClick = { onSelect(item) },
        enabled = enabled,
        label = { Text(item.name) },
        leadingIcon = if (item.isSelected) {
            { Icon(painterResource(R.drawable.ic_check), null, Modifier.size(18.dp)) }
        } else null
    )
}

@Preview(showBackground = true)
@Composable
fun ChipComponentPreview() {
    ChipComponent(
        Modifier.wrapContentSize(),
        item = ChipItem(id = 0, value = SampleRate.SR8000, name = "8000", false),
        onSelect = {},
    )
}

//@Composable
//fun calculateChipsPositions(chips: List<ChipItem>, screenWidth: Float): Map<Int, Int> {
//    val map = mutableMapOf<Int, Int>()
//    var row = 0
//    var col = 0
//    var cumulativeWidth = 0f
//    val textStyle = TextStyle(
//        fontSize = 17.sp,
//        fontWeight = FontWeight.Normal,
//        textAlign = TextAlign.Start
//    )
//    chips.forEach { chip ->
//        val chipWidthExtra = 58 //Dp
//        val chipWidth = measureTextWidth(chip.name, textStyle).value + chipWidthExtra.dp.value
//        cumulativeWidth += chipWidth
//        if (cumulativeWidth > screenWidth) {
//            map[row] = col
//            row++
//            col = 1
//            cumulativeWidth = chipWidth
//        } else {
//            col++
//            map[row] = col
//        }
//    }
//    return map
//}

@Composable
fun measureTextWidth(text: String, style: TextStyle): Dp {
    val textMeasurer = rememberTextMeasurer()
    val widthInPixels = textMeasurer.measure(text, style).size.width
    return with(LocalDensity.current) { widthInPixels.toDp() }
}

@Preview(showBackground = true)
@Composable
fun SettingSelectorPreview() {
    SettingSelector("SettingsSelector", chips = getTestChips(), {}, {})
}

@Composable
fun <T: Parcelable> ChipsPanel(
    modifier: Modifier = Modifier,
    chips: List<ChipItem<T>>,
    onSelect: (ChipItem<T>) -> Unit,
    enabled: Boolean = true,
) {
    FlowRow(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        chips.forEach { ChipComponent(item = it, onSelect = onSelect, enabled = enabled) }
    }
}

@Preview(showBackground = true)
@Composable
fun ChipsPanelPreview() {
    ChipsPanel(Modifier.wrapContentSize(), getTestChips(), {})
}

@Composable
internal fun RecordingLabels(
    state: SettingsState,
    onAction: (SettingsScreenAction) -> Unit,
    editFormat: (Boolean) -> Unit
) {
    val format = state.recordingSettings.firstOrNull { it.recordingFormat.isSelected }?.recordingFormat?.value
    val extension = format?.value?.let { ".$it" }.orEmpty()
    FormatSetting(
        title = stringResource(R.string.record_name_format),
        icon = R.drawable.ic_title,
        value = state.selectedNameFormat.nameText + extension,
        choices = state.nameFormats.map { it.nameText + extension },
        select = { onAction(SettingsScreenAction.SetNameFormat(state.nameFormats[it])) },
        edit = { editFormat(false) }
    )
    SettingsItemCheckBox(state.autoDescription, stringResource(R.string.auto_description),
        R.drawable.ic_description, { onAction(SettingsScreenAction.SetAutoDescription(it)) })
    if (state.autoDescription) {
        val presets = state.descriptionFormats
        val follow = stringResource(R.string.follow_record_name)
        FormatSetting(
            title = stringResource(R.string.description_format),
            icon = R.drawable.ic_rename_prompt,
            value = presets.find { it.nameFormat == state.descriptionFormat }?.nameText ?: follow,
            choices = listOf(follow) + presets.map { it.nameText },
            select = { onAction(SettingsScreenAction.SetDescriptionFormat(presets.getOrNull(it - 1)?.nameFormat)) },
            edit = { editFormat(true) }
        )
        val supported = format != RecordingFormat.ThreeGp
        SettingsItemCheckBox(
            supported && state.saveDescriptionToFile,
            stringResource(if (supported) R.string.embed_description else R.string.description_app_only),
            R.drawable.ic_save_alt,
            { onAction(SettingsScreenAction.SetWriteDescription(it)) },
            enabled = supported
        )
    }
    LocationSettings(state, format != RecordingFormat.ThreeGp, onAction)
}

@Composable
private fun FormatSetting(
    title: String, icon: Int, value: String, choices: List<String>,
    select: (Int) -> Unit, edit: (() -> Unit)? = null
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        ListItem(
            modifier = Modifier.clickable { expanded = true },
            leadingContent = { Icon(painterResource(icon), null) },
            headlineContent = { Text(title) },
            supportingContent = { Text(value) },
            trailingContent = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(R.drawable.ic_arrow_down), null)
                    if (edit != null) IconButton(onClick = edit) {
                        Icon(painterResource(R.drawable.ic_pencil), title)
                    }
                }
            }
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            choices.forEachIndexed { index, label ->
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = { select(index); expanded = false }
                )
            }
        }
    }
}

@Composable
fun SettingsInfoDialog(openDialog: MutableState<Boolean>, message: String) {
    if (openDialog.value) {
        InfoAlertDialog(
            onDismissRequest = { openDialog.value = false },
            onConfirmation = {
                openDialog.value = false
            },
            dialogTitle = stringResource(id = R.string.info),
            dialogText = buildAnnotatedString {
                append(message)
            },
            icon = R.drawable.ic_info,
            dismissButton = stringResource(id = R.string.btn_ok)
        )
    }
}

@Composable
fun SettingsInfoDialog(
    openDialog: MutableState<Boolean>,
    message: AnnotatedString,
    title: String = stringResource(id = R.string.info)
) {
    if (openDialog.value) {
        InfoAlertDialog(
            onDismissRequest = { openDialog.value = false },
            onConfirmation = {
                openDialog.value = false
            },
            dialogTitle = title,
            dialogText = message,
            icon = R.drawable.ic_info,
            dismissButton = stringResource(id = R.string.btn_got_it)
        )
    }
}

@Preview(showBackground = true)
@Composable
fun SettingsInfoDialogPreview() {
    SettingsInfoDialog(
        remember {mutableStateOf(true) },
        buildAnnotatedString {
            append("Information massage")
        }
    )
}

@Composable
fun SettingsWarningDialog(openDialog: MutableState<Boolean>, message: String) {
    if (openDialog.value) {
        InfoAlertDialog(
            onDismissRequest = { openDialog.value = false },
            onConfirmation = {
                openDialog.value = false
            },
            dialogTitle = stringResource(id = R.string.warning),
            dialogText = buildAnnotatedString {
                append(message)
            },
            icon = R.drawable.ic_warning_yellow,
            dismissButton = stringResource(id = R.string.btn_ok)
        )
    }
}

@Preview(showBackground = true)
@Composable
fun SettingsWarningDialogPreview() {
    SettingsWarningDialog(remember {mutableStateOf(true) }, "Warning message")
}

@Composable
fun AuthorNameSettingItem(
    currentAuthorName: String,
    onClick: () -> Unit,
    onClickInfo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ListItem(
        modifier = modifier.clickable(onClick = onClick),
        leadingContent = { Icon(painterResource(R.drawable.ic_artist), null) },
        headlineContent = { Text(stringResource(R.string.records_author_name)) },
        supportingContent = { Text(currentAuthorName) },
        trailingContent = {
            IconButton(onClick = onClickInfo) {
                Icon(painterResource(R.drawable.ic_info), stringResource(R.string.info))
            }
        }
    )
}

@Composable
fun AuthorNameEditDialog(
    currentName: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val input = remember(currentName) { EditableText(currentName) }

    Dialog(onDismissRequest = onDismiss) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .wrapContentHeight(),
            shape = MaterialTheme.shapes.large,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = stringResource(id = R.string.records_author_name),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(16.dp))
                OutlinedTextField(
                    value = input.value,
                    onValueChange = input::update,
                    label = { Text(stringResource(id = R.string.records_author_name_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().editable(input)
                )
                Spacer(modifier = Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(id = R.string.btn_cancel))
                    }
                    Spacer(modifier = Modifier.size(8.dp))
                    Button(
                        onClick = {
                            onConfirm(input.text)
                        },
                    ) {
                        Text(stringResource(id = R.string.btn_save))
                    }
                }
            }
        }
    }
}

private fun getTestChips(): List<ChipItem<SampleRate>> {
    return listOf(
        ChipItem(id = 0, value = SampleRate.SR8000, name = "8000", false),
        ChipItem(id = 1, value = SampleRate.SR16000, name = "16000", false),
        ChipItem(id = 2, value = SampleRate.SR22050, name = "22050", true),
        ChipItem(id = 3, value = SampleRate.SR32000, name = "32000", false),
    )
}