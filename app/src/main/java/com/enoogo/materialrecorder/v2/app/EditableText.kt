package com.enoogo.materialrecorder.v2.app

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

internal val LocalAutoSelectOnTap = compositionLocalOf { true }

/** Keep IME composition and selection changes separate from edits to the actual text. */
internal class EditableText(initial: String, private val maxLength: Int = Int.MAX_VALUE) {
    var value by mutableStateOf(TextFieldValue(initial, TextRange(initial.length)))
        private set
    val text get() = value.text

    fun update(next: TextFieldValue) {
        if (next.text.length <= maxLength) value = next
    }

    fun selectAll() {
        if (text.isNotEmpty()) value = value.copy(selection = TextRange(0, text.length), composition = null)
    }
}

@Composable
internal fun Modifier.editable(input: EditableText, autoFocus: Boolean = false): Modifier {
    val enabled = LocalAutoSelectOnTap.current
    val requester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var focused by remember { mutableStateOf(false) }
    if (autoFocus) {
        LaunchedEffect(Unit) {
            requester.requestFocus()
            withFrameNanos { }
            keyboard?.show()
        }
    }
    LaunchedEffect(focused, input, enabled) {
        if (focused && enabled) input.selectAll()
    }
    val focus = focusRequester(requester).onFocusChanged { focused = it.isFocused }
    if (!enabled) return focus
    // Observe the up event after the field places the cursor. Never consume the gesture:
    // long presses, scrolling and dragging selection handles still belong to the editor.
    return focus.pointerInput(input) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            while (true) {
                val change = awaitPointerEvent(PointerEventPass.Final).changes.singleOrNull() ?: break
                if (change.id != down.id ||
                    change.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis ||
                    (change.position - down.position).getDistance() > viewConfiguration.touchSlop
                ) break
                if (!change.pressed) {
                    if (focused) input.selectAll()
                    break
                }
            }
        }
    }
}
