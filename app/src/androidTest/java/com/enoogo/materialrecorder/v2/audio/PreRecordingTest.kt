package com.enoogo.materialrecorder.v2.audio

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.enoogo.materialrecorder.app.tile.RecordingTileState
import com.enoogo.materialrecorder.v2.app.HomeActivity
import com.enoogo.materialrecorder.v2.data.model.AudioSource
import com.enoogo.materialrecorder.v2.data.model.ChannelCount
import com.enoogo.materialrecorder.v2.data.model.RecordingFormat
import com.enoogo.materialrecorder.v2.data.model.SampleRate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Opt in only on a disposable emulator, with microphone input disabled and RECORD_AUDIO granted. */
@RunWith(AndroidJUnit4::class)
class PreRecordingTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val tile = RecordingTileState.status

    @Test fun wavPreservesEveryFrameAcrossTheTapAndImmediateStop() = runBlocking<Unit> {
        // Deterministic stereo data verifies the order and exact join even on a silent emulator.
        val seconds = 33
        val rate = 16000
        val bytesPerSecond = rate * 4
        val data = kotlin.random.Random(13).nextBytes(seconds * bytesPerSecond)
        val input = PreCapture(AudioInput.Mic(1), rate, 2, RecordingFormat.Wav, 30)
        for (i in 0 until seconds) {
            val chunk = data.copyOfRange(i * bytesPerSecond, (i + 1) * bytesPerSecond)
            if (i == seconds - 1) input.promote()
            input.pcm.offer(chunk, chunk.size)
        }
        val file = java.io.File.createTempFile("prefix", ".wav", context.cacheDir)
        try {
            val writer = WavRecorderV2(this)
            val done = kotlinx.coroutines.CompletableDeferred<RecorderEvent>()
            val reader = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                done.complete(writer.subscribeRecorderEvents().first {
                    it is RecorderEvent.OnStopRecording || it is RecorderEvent.OnError
                })
            }
            assertTrue(writer.startRecording(file, 2, rate, 0, 0, input))
            assertTrue(writer.stopRecording())
            assertEquals(RecorderEvent.OnStopRecording, withTimeout(15_000) { done.await() })
            reader.join()
            val bytes = file.readBytes()
            assertArrayEquals(data.copyOfRange(bytesPerSecond * 2, data.size), bytes.copyOfRange(44, bytes.size))
        } finally {
            input.pcm.finish()
            file.delete()
        }
    }

    @Test fun wav() = verify(RecordingFormat.Wav, SampleRate.SR48000)
    @Test fun aac() = verify(RecordingFormat.M4a, SampleRate.SR44100)
    @Test fun amrWide() = verify(RecordingFormat.ThreeGp, SampleRate.SR16000)
    @Test fun amrNarrow() = verify(RecordingFormat.ThreeGp, SampleRate.SR8000)
    @Test fun quickSettingsTile() = verify(RecordingFormat.Wav, SampleRate.SR48000, useTile = true)
    @Test fun fullWindow() = verify(RecordingFormat.Wav, SampleRate.SR48000, 34_000)

    private val component = "com.enoogo.materialrecorder.debug/com.enoogo.materialrecorder.app.tile.RecordTileService"
    private fun statusBar(command: String) {
        val output = InstrumentationRegistry.getInstrumentation().uiAutomation
            .executeShellCommand("cmd statusbar $command")
        android.os.ParcelFileDescriptor.AutoCloseInputStream(output).use { it.readBytes() }
    }

    private fun verify(format: RecordingFormat, rate: SampleRate, wait: Long = 2300L, useTile: Boolean = false) {
        assumeTrue(InstrumentationRegistry.getArguments().getString("testPreRecording") == "true")
        val bound = CompletableDeferred<AudioRecordingService>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                bound.complete((binder as AudioRecordingService.ServiceBinder).getService())
            }
            override fun onServiceDisconnected(name: ComponentName) {}
        }
        ActivityScenario.launch(HomeActivity::class.java).use {
            context.bindService(Intent(context, AudioRecordingService::class.java), connection, Context.BIND_AUTO_CREATE)
            try {
                runBlocking {
                    val service = withTimeout(15_000) { bound.await() }
                    val prefs = service.prefs
                    prefs.confirmFirstRunExecuted()
                    prefs.autoStopEnabled = false
                    prefs.maxRecordingDurationMills = 7_200_000
                    prefs.askToRenameAfterRecordingStopped = false
                    prefs.settingRecordingFormat = format
                    prefs.settingSampleRate = rate
                    prefs.settingAudioSource = AudioSource.MIC
                    prefs.settingChannelCount = if (format == RecordingFormat.M4a) ChannelCount.Stereo else ChannelCount.Mono
                    prefs.preRecordSeconds = 30
                    val db = service.recordsDataSource
                    val before = db.getAllRecords().map { it.id }.toSet()
                    if (useTile) {
                        statusBar("add-tile $component")
                        delay(1000)
                    }
                    AudioRecordingService.startPreRecording(context)
                    withTimeout(5000) { tile.first { it.buffering } }
                    if (useTile) statusBar("expand-settings")
                    delay(wait)
                    assertTrue(tile.value.buffering)
                    assertEquals(before, db.getAllRecords().map { it.id }.toSet())
                    assertTrue(prefs.recordedRecordId < 0)
                    if (useTile) statusBar("click-tile $component")
                    else AudioRecordingService.continuePreRecording(context)
                    withTimeout(10_000) { service.recordingState.first { it.durationMills > 800 } }
                    assertTrue(tile.value.active)
                    delay(900)
                    service.pauseRecording()
                    delay(1100)
                    service.resumeRecording()
                    delay(800)
                    if (useTile) statusBar("click-tile $component")
                    else AudioRecordingService.stopService(context)
                    withTimeout(10_000) { tile.first { it.buffering } }
                    val saved = db.getAllRecords().filterNot { it.id in before }.single()
                    android.util.Log.i("PreRecordingTest", "$format $rate duration=${saved.durationMills} bytes=${saved.size}")
                    assertEquals(format.value, saved.format)
                    assertEquals(rate.value, saved.sampleRate)
                    assertTrue(saved.size > 44)
                    val expected = minOf(wait, 30_000L) + 1700
                    assertTrue("Expected $expected ms, got ${saved.durationMills}", saved.durationMills in (expected - 950)..(expected + 950))
                    assertEquals(saved.id, prefs.activeRecordId)
                    assertFalse(service.recordingState.value.isRecording())
                    delay(500)
                    AudioRecordingService.disablePreRecording(context)
                    withTimeout(5000) { tile.first { !it.preRecording } }
                    assertEquals(before.size + 1, db.getAllRecords().size)
                    delay(300)
                }
            } finally {
                if (useTile) {
                    statusBar("collapse")
                    statusBar("remove-tile $component")
                }
                if (tile.value.preRecording) AudioRecordingService.disablePreRecording(context)
                if (tile.value.active) AudioRecordingService.stopService(context)
                context.unbindService(connection)
            }
        }
    }
}
