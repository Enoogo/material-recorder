package com.enoogo.materialrecorder.v2.audio

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.enoogo.materialrecorder.v2.app.HomeActivity
import com.enoogo.materialrecorder.v2.data.model.RecordingFormat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AutoStopTest {
    /** Opt in on a disposable emulator with RECORD_AUDIO granted and audio input disabled. */
    @Test fun oneMinuteAcrossFilesAndPause() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("testAutoStop") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val bound = CompletableDeferred<AudioRecordingService>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                bound.complete((binder as AudioRecordingService.ServiceBinder).getService())
            }
            override fun onServiceDisconnected(name: ComponentName) {}
        }
        ActivityScenario.launch(HomeActivity::class.java).use {
            context.bindService(Intent(context, AudioRecordingService::class.java), connection,
                Context.BIND_AUTO_CREATE)
            try {
                runBlocking {
                    val service = withTimeout(15000) { bound.await() }
                    val prefs = service.prefs
                    val db = service.recordsDataSource
                    val before = db.getAllRecords().map { it.id }.toSet()
                    prefs.maxRecordingDurationMills = 25_000
                    prefs.autoStopMinutes = 1
                    prefs.autoStopEnabled = true
                    prefs.settingRecordingFormat = RecordingFormat.Wav
                    AudioRecordingService.startServiceForeground(context)
                    withTimeout(90000) {
                        service.recordingState.first { it.durationMills > 1000 }
                        service.pauseRecording()
                        delay(2000)
                        service.resumeRecording()
                        service.event.first { it is AudioRecordingServiceEvent.RecordingStopped }
                    }
                    delay(1000)
                    val parts = db.getAllRecords().filterNot { it.id in before }.sortedBy { it.id }
                    assertEquals(3, parts.size)
                    assertTrue(parts.sumOf { it.durationMills } in 59900L..60500L)
                    assertTrue(parts.all { it.amps.isEmpty() })
                    assertTrue(parts.last().durationMills in 9500L..10500L)
                    assertEquals(0, prefs.recordedRecordPartCounter)
                    assertEquals(parts.last().id, prefs.activeRecordId)
                    assertFalse(service.recordingState.value.isRecording())
                }
            } finally {
                context.unbindService(connection)
            }
        }
    }
}
