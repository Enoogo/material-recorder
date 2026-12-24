package com.enoogo.materialrecorder.v2.app

import android.app.Application
import com.enoogo.materialrecorder.data.PrefsImpl
import com.enoogo.materialrecorder.v2.audio.*
import com.enoogo.materialrecorder.v2.data.PrefsV2Impl
import com.enoogo.materialrecorder.v2.data.model.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [37])
class RecordingDefaultsTest {
    @Test fun defaultAndChosenFolderSurviveRestartsAndSwitches() {
        val app = RuntimeEnvironment.getApplication()
        val prefs = PrefsV2Impl(app)
        assertTrue(prefs.saveToFolder)
        assertNull(prefs.recordingTree)
        val tree = "content://com.android.externalstorage.documents/tree/primary%3ADocuments%2FNotes"
        prefs.recordingTree = tree
        prefs.saveToFolder = false
        val next = PrefsV2Impl(app)
        assertFalse(next.saveToFolder)
        assertEquals(tree, next.recordingTree)
        next.saveToFolder = true
        assertEquals(tree, PrefsV2Impl(app).recordingTree)
        next.recordingTree = null
        assertNull(PrefsV2Impl(app).recordingTree)
    }

    @Test fun oldMinuteSelectionsSurviveUntilTheUserEditsInSeconds() {
        val app = RuntimeEnvironment.getApplication()
        val store = app.getSharedPreferences(com.enoogo.materialrecorder.AppConstants.PREF_NAME, 0)
        for (minutes in 1..5) {
            store.edit().putInt("pre_record_minutes", minutes).apply()
            assertEquals(60 * minutes, PrefsV2Impl(app).preRecordSeconds)
        }
        PrefsV2Impl(app).preRecordSeconds = 17
        assertFalse(store.contains("pre_record_minutes"))
        assertEquals(17, PrefsV2Impl(app).preRecordSeconds)
    }

    @Test fun freshInstallAfterInitialPreferencesMigration() {
        val app = RuntimeEnvironment.getApplication()
        PrefsImpl.getInstance(app).migrateSettings()
        val prefs = PrefsV2Impl(app)
        assertEquals("Material Recorder", prefs.recordAuthorName)
        assertEquals(RecordingFormat.Wav, prefs.settingRecordingFormat)
        assertEquals(SampleRate.SR48000, prefs.settingSampleRate)
        assertEquals(ChannelCount.Mono, prefs.settingChannelCount)
        assertEquals(7200000, prefs.maxRecordingDurationMills)
        assertEquals(WaveformMode.CLASSIC, prefs.waveformMode)
        for (mode in WaveformMode.entries) {
            prefs.waveformMode = mode
            assertEquals(mode, PrefsV2Impl(app).waveformMode)
        }
        assertEquals(WaveformMode.CLASSIC, WaveformMode.fromKey("unknown"))
        assertEquals(WaveformMode.CLASSIC, WaveformMode.fromKey("single"))
        assertTrue(prefs.autoSelectOnTap)
        assertEquals(30, prefs.preRecordSeconds)
        assertEquals(10, prefs.seekPrecision)
        assertTrue(prefs.realtimeWaveform)
        prefs.autoSelectOnTap = false
        prefs.preRecordSeconds = 37
        prefs.seekPrecision = 23
        prefs.realtimeWaveform = false
        assertFalse(prefs.autoSelectOnTapFlow.value)
        assertFalse(prefs.autoStopEnabled)
        prefs.autoStopEnabled = true
        prefs.autoStopMinutes = 137
        assertFalse(prefs.askToRenameAfterRecordingStopped)
        assertTrue(prefs.autoDescription && prefs.saveDescriptionToFile)
        assertNull(prefs.descriptionFormat)
        assertEquals(NameFormat.DateTime, prefs.settingNamingFormat)
        assertTrue(prefs.settingNamingFormat.getNewRecordName(prefs)
            .matches(Regex("""\d{4}-\d{2}-\d{2}_\d{2}-\d{2}-\d{2}""")))
        prefs.descriptionFormat = NameFormat.Record
        prefs.autoDescription = false
        prefs.saveDescriptionToFile = false
        val reloaded = PrefsV2Impl(app)
        assertFalse(reloaded.autoSelectOnTap)
        assertEquals(37, reloaded.preRecordSeconds)
        assertEquals(23, reloaded.seekPrecision)
        assertFalse(reloaded.realtimeWaveform)
        reloaded.preRecordSeconds = -1
        reloaded.seekPrecision = 0
        assertEquals(1, reloaded.preRecordSeconds)
        assertEquals(1, reloaded.seekPrecision)
        reloaded.preRecordSeconds = 301
        reloaded.seekPrecision = 101
        assertEquals(300, reloaded.preRecordSeconds)
        assertEquals(100, reloaded.seekPrecision)
        assertTrue(reloaded.autoStopEnabled)
        assertEquals(137, reloaded.autoStopMinutes)
        reloaded.autoStopEnabled = false
        assertEquals(137, PrefsV2Impl(app).autoStopMinutes)
        assertFalse(reloaded.autoDescription)
        assertFalse(reloaded.saveDescriptionToFile)
        assertEquals(NameFormat.Record, reloaded.descriptionFormat)
    }

    @Test fun descriptionModesAndCollisionSuffix() {
        val start = Calendar.getInstance().apply { set(2026, 11, 15, 16, 41, 52) }.timeInMillis
        val name = "2026-12-15_16-41-52"
        assertEquals(name, recordingDescription("Other", true, NameFormat.DateTime, start, 4))
        assertEquals("${name}-2", recordingDescription("${name}-2", true, null, start, 4))
        assertEquals("", recordingDescription(name, false, null, start, 4))
        assertEquals("Record-4", recordingDescription(name, true, NameFormat.Record, start, 4))
    }

    @Test fun wavStoresTitleAuthorAndCommentWithoutChangingPcm() {
        val name = "2026-12-15_16-41-52"
        val file = File(RuntimeEnvironment.getApplication().cacheDir, "$name.wav")
        val pcm = ByteArray(96000) { (it % 127).toByte() }
        file.writeBytes(createWavHeader(96000, 96036, 48000, 1, 96000) + pcm)
        file.writeTags(name, description = name)
        assertEquals("Material Recorder", file.readAuthorName())
        assertEquals(name, file.readDescription())
        assertEquals(name, org.jaudiotagger.audio.AudioFileIO.read(file).tag.getFirst(org.jaudiotagger.tag.FieldKey.TITLE))
        assertArrayEquals(pcm, file.readBytes().copyOfRange(44, 96044))
        file.writeCommentTag("")
        assertEquals("", file.readDescription())
    }
}
