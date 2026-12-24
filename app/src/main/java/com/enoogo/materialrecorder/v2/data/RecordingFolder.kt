package com.enoogo.materialrecorder.v2.data

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import com.enoogo.materialrecorder.v2.data.model.Record
import com.enoogo.materialrecorder.v2.data.room.RecordDao
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import timber.log.Timber

internal const val DEFAULT_RECORDING_FOLDER = "Music/Material Recorder"

internal fun folderLabel(tree: Uri): String {
    val id = DocumentsContract.getTreeDocumentId(tree)
    return id.removePrefix("primary:").ifBlank { id }
}

internal fun String.isContentPath() = startsWith("content://")

internal fun ContentResolver.fileName(uri: Uri): String? =
    query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    }

internal fun ContentResolver.removeRecording(uri: Uri): Boolean =
    if (DocumentsContract.isTreeUri(uri)) DocumentsContract.deleteDocument(this, uri)
    else delete(uri, null, null) == 1

internal fun ContentResolver.setPending(uri: Uri, pending: Boolean) {
    if (Build.VERSION.SDK_INT >= 29 && uri.authority == MediaStore.AUTHORITY) {
        val values = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, if (pending) 1 else 0) }
        check(update(uri, values, null, null) == 1)
    }
}

internal fun ContentResolver.renameRecording(uri: Uri, name: String): Uri {
    if (DocumentsContract.isTreeUri(uri)) {
        return checkNotNull(DocumentsContract.renameDocument(this, uri, name))
    }
    val values = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, name) }
    check(update(uri, values, null, null) == 1)
    return uri
}

/**
 * Recorders, recovery indexes and tag writers need a seekable private file. Only hand off
 * the finished file. Keep that original until the new document is readable and Room has
 * switched its reference. This also leaves an ordinary playable record after a failed copy.
 */
class RecordingFolder @Inject constructor(
    @ApplicationContext context: Context,
    private val dao: RecordDao,
) {
    private val resolver = context.contentResolver

    fun publish(record: Record, tree: String?): Record? {
        val source = File(record.path)
        var destination: Uri? = null
        try {
            val length = source.length()
            check(length > 0)
            val mime = when (source.extension.lowercase()) {
                "m4a" -> "audio/mp4"
                "3gp" -> "audio/3gpp"
                else -> "audio/wav"
            }
            // Android may map .3gp to video/3gpp and append .3ga for an audio/3gpp
            // document. Supply its audio extension once, without changing the container.
            val displayName = if (mime == "audio/3gpp") {
                val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: source.extension
                "${source.nameWithoutExtension}.$extension"
            } else source.name
            val uri = if (tree == null) createDefault(displayName, mime) else {
                val root = Uri.parse(tree)
                val parent = DocumentsContract.buildDocumentUriUsingTree(root, DocumentsContract.getTreeDocumentId(root))
                checkNotNull(DocumentsContract.createDocument(resolver, parent, mime, displayName))
            }
            destination = uri
            checkNotNull(resolver.openOutputStream(uri, "w")).use { output ->
                source.inputStream().use { check(it.copyTo(output, 256 * 1024) == length) }
            }
            if (tree == null) resolver.setPending(uri, false)
            checkNotNull(resolver.openFileDescriptor(uri, "r")).use { check(it.statSize == length) }
            // Both MediaStore and DocumentsProvider can suffix a conflicting name.
            val name = checkNotNull(resolver.fileName(uri)).substringBeforeLast('.')
            val saved = record.copy(name = name, path = uri.toString())
            check(dao.relocateRecording(record.id, record.path, saved.path, name) == 1)
            destination = null
            if (!source.delete()) Timber.w("Could not remove recording staging file")
            return saved
        } catch (e: Exception) {
            Timber.w(e, "Could not move recording %d to folder", record.id)
            destination?.let { runCatching { resolver.removeRecording(it) } }
            return null
        }
    }

    @Suppress("DEPRECATION")
    private fun createDefault(displayName: String, mime: String): Uri {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
        }
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        if (Build.VERSION.SDK_INT >= 29) {
            values.put(MediaStore.MediaColumns.RELATIVE_PATH, DEFAULT_RECORDING_FOLDER + "/")
            values.put(MediaStore.MediaColumns.IS_PENDING, 1)
            return checkNotNull(resolver.insert(collection, values))
        }
        // API 26–28 need storage permission and an explicit, non-conflicting DATA path.
        val folder = File(Environment.getExternalStorageDirectory(), DEFAULT_RECORDING_FOLDER)
        check(folder.isDirectory || folder.mkdirs())
        val requested = File(folder, displayName)
        var file = requested
        var n = 1
        while (!file.createNewFile()) {
            file = File(folder, requested.nameWithoutExtension + " (" + n++ + ")." + requested.extension)
        }
        try {
            values.put(MediaStore.MediaColumns.DATA, file.absolutePath)
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
            return checkNotNull(resolver.insert(collection, values))
        } catch (e: Exception) {
            file.delete()
            throw e
        }
    }
}
