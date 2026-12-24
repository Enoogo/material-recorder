package com.enoogo.materialrecorder.v2.data

import android.net.Uri
import android.provider.MediaStore
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.enoogo.materialrecorder.v2.audio.SampleRegion
import com.enoogo.materialrecorder.v2.audio.WaveformSession
import com.enoogo.materialrecorder.v2.audio.createWavHeader
import com.enoogo.materialrecorder.v2.audio.decodeSelection
import com.enoogo.materialrecorder.v2.data.extensions.isLostRecord
import com.enoogo.materialrecorder.v2.data.model.Record
import com.enoogo.materialrecorder.v2.data.room.AppDatabase
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29)
class RecordingFolderTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver = context.contentResolver
    private val database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    private val dao = database.recordDao()
    private val directory = RecordingFolder(context, dao)
    private val files = FileDataSourceImpl(context)
    private val source = File.createTempFile("mr-folder-", ".wav", context.cacheDir)
    private val bytes = createWavHeader(32000, 32036, 16000, 1, 32000) + ByteArray(32000)
    private val published = mutableListOf<Uri>()

    private fun stage(): Record {
        source.writeBytes(bytes)
        val record = Record(0, source.nameWithoutExtension, 1000, 1, 1, Long.MAX_VALUE, source.path,
            "wav", source.length(), 16000, 1, 0, false, false, false, intArrayOf(), "")
        return record.copy(id = dao.insertRecord(record.toRecordEntity()))
    }

    private fun publish(): Record {
        val record = checkNotNull(directory.publish(stage(), null))
        published.add(Uri.parse(record.path))
        return record
    }

    @After fun cleanUp() {
        published.forEach { resolver.removeRecording(it) }
        source.delete()
        database.close()
    }

    @Test fun publishedOnceAndUsableFromRoom() = runBlocking {
        val saved = publish()
        assertFalse(source.exists())
        val uri = published.single()
        assertEquals(saved.path, dao.getRecordById(saved.id)?.path)
        assertFalse(saved.isLostRecord(resolver))
        resolver.query(uri, arrayOf(MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.IS_PENDING),
            null, null, null)!!.use {
            assertTrue(it.moveToFirst())
            assertEquals(DEFAULT_RECORDING_FOLDER + "/", it.getString(0))
            assertEquals(0, it.getInt(1))
        }
        assertArrayEquals(bytes, resolver.openInputStream(uri)!!.use { it.readBytes() })
        val reader = WaveformSession(saved.path, resolver = resolver)
        try {
            assertEquals(16000, reader.load(SampleRegion(100, 120, 320), true).rate)
        } finally {
            reader.close()
        }
        decodeSelection(saved.path, 100L..200L, source, resolver)
        assertEquals(3244L, source.length())
        val size = files.updateDocumentComment(saved.path, "test")
        assertTrue(size > bytes.size)
        val renamed = files.renameDocument(saved.path, "renamed-" + saved.name)
        assertEquals("renamed-" + source.name, resolver.fileName(Uri.parse(renamed)))
        assertTrue(files.deleteRecordFile(renamed))
        published.clear()
        assertTrue(saved.isLostRecord(resolver))
    }

    @Test fun audio3gppHasOnlyOneExtension() {
        val original = stage()
        val input = File(source.parentFile, "${source.nameWithoutExtension}.3gp")
        try {
            // This exercises provider naming only. No encoder or microphone is required.
            input.writeBytes(ByteArray(256))
            val segment = original.copy(path = input.path, format = "3gp", size = input.length())
            assertEquals(1, dao.updateRecord(segment.toRecordEntity()))
            val saved = checkNotNull(directory.publish(segment, null))
            val uri = Uri.parse(saved.path)
            published.add(uri)
            assertEquals(input.nameWithoutExtension, saved.name)
            val name = checkNotNull(resolver.fileName(uri))
            assertTrue(name, name.substringAfterLast('.') in listOf("3gp", "3ga", "3gpp"))
            assertEquals(saved.name, name.substringBeforeLast('.'))
        } finally {
            input.delete()
        }
    }

    @Test fun duplicateNamesDoNotOverwrite() {
        val first = publish()
        val second = publish()
        assertNotEquals(first.path, second.path)
        assertNotEquals(first.name, second.name)
        assertArrayEquals(bytes, resolver.openInputStream(published.first())!!.use { it.readBytes() })
    }

    @Test fun unavailableTreeKeepsTheOriginal() {
        val original = stage()
        assertNull(directory.publish(original, "content://com.android.externalstorage.documents/tree/primary%3ANoGrant"))
        assertEquals(original.path, dao.getRecordById(original.id)?.path)
        assertArrayEquals(bytes, source.readBytes())
    }

    @Test fun failedDatabaseSwitchRollsBackTheNewFile() {
        val original = stage()
        dao.deleteRecordById(original.id)
        assertNull(directory.publish(original, null))
        assertArrayEquals(bytes, source.readBytes())
        resolver.query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
            MediaStore.MediaColumns.DISPLAY_NAME + " = ?",
            arrayOf(source.name), null)!!.use { assertEquals(0, it.count) }
    }
}
