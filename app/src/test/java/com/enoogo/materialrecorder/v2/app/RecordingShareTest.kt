package com.enoogo.materialrecorder.v2.app

import android.app.Application
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.net.Uri
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@Suppress("DEPRECATION")
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [37])
class RecordingShareTest {
    private val first = Uri.parse("content://provider/first.m4a")
    private val second = Uri.parse("content://provider/second.wav")

    private fun chooser(vararg files: Uri, receiver: String? = null, exported: Boolean = true): Intent {
        val pm = mockk<PackageManager>()
        every { pm.queryIntentActivities(any<Intent>(), PackageManager.MATCH_DEFAULT_ONLY) } answers {
            val intent = firstArg<Intent>()
            assertEquals("com.tencent.mm", intent.`package`)
            if (intent.type == receiver) listOf(ResolveInfo().apply {
                activityInfo = ActivityInfo().apply {
                    packageName = "com.tencent.mm"
                    this.exported = exported
                }
            }) else emptyList()
        }
        return RecordingShare.chooser(pm, files.toList(), if (files.size == 1) "audio/mp4" else "audio/*", "Share")
    }

    @Test fun audioMimeTypes() {
        assertEquals("audio/mp4", RecordingShare.audioType("M4A"))
        assertEquals("audio/mpeg", RecordingShare.audioType("mp3"))
        assertEquals("audio/3gpp", RecordingShare.audioType("3gp"))
        assertEquals("audio/3gpp", RecordingShare.audioType("3ga"))
        assertEquals("audio/wav", RecordingShare.audioType("wav"))
        assertEquals("audio/*", RecordingShare.audioType("unknown"))
    }

    @Test fun fileOnlyReceiverGetsSingleStreamAndReadGrant() {
        val chooser = chooser(first, receiver = "application/octet-stream")
        val target = chooser.getParcelableArrayExtra(Intent.EXTRA_INITIAL_INTENTS)!!.single() as Intent
        assertEquals("com.tencent.mm", target.`package`)
        assertEquals(Intent.ACTION_SEND, target.action)
        assertEquals("application/octet-stream", target.type)
        assertEquals(first, target.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
        assertEquals(first, target.clipData!!.getItemAt(0).uri)
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, target.flags)
        assertTrue(chooser.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertEquals("audio/mp4", chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!.type)
    }

    @Test fun noWeChatOrUnexportedReceiverLeavesSystemOptions() {
        for (intent in listOf(chooser(first), chooser(first, receiver = "audio/mp4", exported = false))) {
            assertFalse(intent.hasExtra(Intent.EXTRA_INITIAL_INTENTS))
            val file = intent.getParcelableArrayExtra(Intent.EXTRA_ALTERNATE_INTENTS)!!.single() as Intent
            assertNull(file.`package`)
            assertEquals("application/octet-stream", file.type)
        }
    }

    @Test fun multiShareGrantsEveryUriWithoutDroppingFiles() {
        val intent = chooser(first, second, receiver = "audio/*")
        val target = intent.getParcelableArrayExtra(Intent.EXTRA_INITIAL_INTENTS)!!.single() as Intent
        assertEquals(Intent.ACTION_SEND_MULTIPLE, target.action)
        assertEquals(listOf(first, second), target.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM))
        assertEquals(2, target.clipData!!.itemCount)
        assertEquals(second, target.clipData!!.getItemAt(1).uri)
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, target.flags)
    }
}
