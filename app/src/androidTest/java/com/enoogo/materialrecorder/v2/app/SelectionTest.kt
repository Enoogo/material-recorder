package com.enoogo.materialrecorder.v2.app

import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.enoogo.materialrecorder.R
import com.enoogo.materialrecorder.v2.DefaultValues
import com.enoogo.materialrecorder.v2.app.settings.NumericSetting
import com.enoogo.materialrecorder.v2.app.settings.PlaybackSettings
import com.enoogo.materialrecorder.v2.app.settings.SettingsScreenAction
import com.enoogo.materialrecorder.v2.theme.AppTheme
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SelectionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val name = "2026-12-22_12-30-00"
    private val note = "Meeting notes"

    private fun field(label: String) = node(label, editable = true)

    private fun node(label: String, editable: Boolean = false): AccessibilityNodeInfo {
        fun find(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if ((!editable || node.isEditable) && node.text?.toString() == label) return node
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                find(child)?.let { return it }
            }
            return null
        }
        repeat(100) {
            Thread.sleep(50)
            instrumentation.uiAutomation.rootInActiveWindow?.let { find(it) }?.let { return it }
        }
        error("No node for $label")
    }

    private fun tap(label: String) {
        val bounds = Rect()
        field(label).getBoundsInScreen(bounds)
        val time = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(time, SystemClock.uptimeMillis(), action,
                bounds.exactCenterX(), bounds.exactCenterY(), 0)
            instrumentation.sendPointerSync(event)
            event.recycle()
        }
        instrumentation.waitForIdleSync()
        Thread.sleep(250)
    }

    private fun assertSelected(label: String) {
        val node = field(label)
        assertTrue(node.isFocused)
        assertEquals(0, node.textSelectionStart)
        assertEquals(label.length, node.textSelectionEnd)
    }

    @Test fun playbackSwitchAndNumericSettingsValidateBeforeSaving() {
        val seconds = mutableStateOf(DefaultValues.PRE_RECORD_SECONDS)
        val precision = mutableStateOf(DefaultValues.SEEK_PRECISION)
        val live = mutableStateOf(DefaultValues.REALTIME_WAVEFORM)
        fun button(id: Int): AccessibilityNodeInfo {
            var current = node(instrumentation.targetContext.getString(id))
            while (!current.isClickable) current = checkNotNull(current.parent)
            return current
        }
        fun click(id: Int) {
            assertTrue(button(id).performAction(AccessibilityNodeInfo.ACTION_CLICK))
            instrumentation.waitForIdleSync()
        }
        fun enter(old: String, value: String) {
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
            }
            assertTrue(field(old).performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args))
            field(value)
        }
        ActivityScenario.launch(HomeActivity::class.java).use { activity ->
            activity.onActivity { host ->
                host.setContent {
                    AppTheme(darkTheme = false) {
                        Column {
                            NumericSetting(
                                host.getString(R.string.pre_record_window), R.drawable.ic_access_time,
                                seconds.value, host.getString(R.string.pre_record_seconds_unit),
                                DefaultValues.PRE_RECORD_SECONDS_RANGE,
                            ) { seconds.value = it }
                            PlaybackSettings(live.value, precision.value) { action ->
                                when (action) {
                                    is SettingsScreenAction.SetRealtimeWaveform -> live.value = action.enabled
                                    is SettingsScreenAction.SetSeekPrecision -> precision.value = action.multiplier
                                    else -> error("Unexpected setting")
                                }
                            }
                        }
                    }
                }
            }
            click(R.string.waveform_realtime)
            assertFalse(live.value)
            click(R.string.pre_record_window)
            enter("30", "301")
            assertFalse(button(R.string.btn_save).isEnabled)
            enter("301", "17")
            click(R.string.btn_save)
            assertEquals(17, seconds.value)
            click(R.string.seek_precision)
            enter("10", "0")
            assertFalse(button(R.string.btn_save).isEnabled)
            enter("0", "25")
            click(R.string.btn_save)
            assertEquals(25, precision.value)
        }
    }

    @Test fun renameStartsSelectedAndOneBackspaceClears() {
        ActivityScenario.launch(HomeActivity::class.java).use { activity ->
            activity.onActivity { host ->
                host.setContent { AppTheme(darkTheme = false) { RenameAlertDialog(name, {}, {}) } }
            }
            field(name)
            Thread.sleep(500)
            assertSelected(name)
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DEL)
            instrumentation.waitForIdleSync()
            Thread.sleep(200)
            assertTrue(field("").isFocused)
        }
    }

    @Test fun postRecordingBothFieldsAndRepeatedTap() {
        ActivityScenario.launch(HomeActivity::class.java).use { activity ->
            activity.onActivity { host ->
                host.setContent {
                    AppTheme(darkTheme = false) {
                        UpdateNameAndDescriptionDialog(name, note, true, onAcceptClick = { _, _, _ -> }, onDismissClick = {})
                    }
                }
            }
            tap(name)
            assertSelected(name)
            tap(name)
            assertSelected(name)
            tap(note)
            assertSelected(note)
        }
    }

    @Test fun disabledAllowsCursorPlacement() {
        ActivityScenario.launch(HomeActivity::class.java).use { activity ->
            activity.onActivity { host ->
                host.setContent {
                    CompositionLocalProvider(LocalAutoSelectOnTap provides false) {
                        AppTheme(darkTheme = false) { RenameAlertDialog(name, {}, {}) }
                    }
                }
            }
            field(name)
            Thread.sleep(500)
            tap(name)
            val node = field(name)
            assertTrue(node.isFocused)
            assertEquals(node.textSelectionStart, node.textSelectionEnd)
        }
    }
}
