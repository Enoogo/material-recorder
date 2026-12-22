package com.enoogo.materialrecorder.v2.app

import android.graphics.Rect
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.enoogo.materialrecorder.v2.theme.AppTheme
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SelectionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val name = "2026-12-22_12-30-00"
    private val note = "Meeting notes"

    private fun field(label: String): AccessibilityNodeInfo {
        fun find(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (node.isEditable && node.text?.toString() == label) return node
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
        error("No editor for $label")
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
