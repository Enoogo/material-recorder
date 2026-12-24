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

package com.enoogo.materialrecorder.v2.data

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import com.enoogo.materialrecorder.v2.audio.writeCommentTag
import com.enoogo.materialrecorder.AppConstants
import com.enoogo.materialrecorder.exception.CantCreateFileException
import com.enoogo.materialrecorder.v2.data.extensions.createFile
import com.enoogo.materialrecorder.v2.data.extensions.deleteFileAndChildren
import com.enoogo.materialrecorder.v2.data.extensions.getPrivateMusicStorageDir
import com.enoogo.materialrecorder.v2.data.extensions.markFileAsDeleted
import com.enoogo.materialrecorder.v2.data.extensions.renameFileWithExtension
import com.enoogo.materialrecorder.v2.data.extensions.requestAllocateSpace
import com.enoogo.materialrecorder.v2.data.extensions.unmarkFileAsDeleted
import dagger.hilt.android.qualifiers.ApplicationContext
import timber.log.Timber
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class FileDataSourceImpl @Inject internal constructor(
    @ApplicationContext private val context: Context
): FileDataSource {

    private val recordDirectory: File? by lazy {
        getPrivateMusicStorageDir(context, AppConstants.RECORDS_DIR)
    }

    override fun getRecordingDir(): File? {
        return recordDirectory
    }

    override fun createRecordFile(fileName: String): File {
        val recordFile = recordDirectory?.let {
            try {
                createFile(it, fileName)
            } catch (e: IOException) {
                Timber.e(e, "Failed to create record file with name: $fileName in directory: ${it.absolutePath}")
                throw CantCreateFileException()
            }
        }
        if (recordFile != null) {
            return recordFile
        }
        throw CantCreateFileException()
    }

    override fun deleteRecordFile(path: String): Boolean {
        if (path.isContentPath()) return context.contentResolver.removeRecording(Uri.parse(path))
        return deleteFileAndChildren(File(path))
    }

    override fun markAsRecordDeleted(path: String): String? {
        return markFileAsDeleted(File(path))?.absolutePath
    }

    override fun unmarkRecordAsDeleted(path: String): String? {
        return unmarkFileAsDeleted(File(path))?.absolutePath
    }

    override fun renameDocument(path: String, name: String): String {
        val resolver = context.contentResolver
        val uri = Uri.parse(path)
        val extension = checkNotNull(resolver.fileName(uri)).substringAfterLast('.')
        return resolver.renameRecording(uri, "$name.$extension").toString()
    }

    override fun updateDocumentComment(path: String, description: String): Long {
        val resolver = context.contentResolver
        val uri = Uri.parse(path)
        val ext = checkNotNull(resolver.fileName(uri)).substringAfterLast('.')
        // jaudiotagger edits files, not descriptors. Keep the unmodified bytes until the
        // provider has closed the new stream and confirmed its length.
        val original = File.createTempFile("original", ".$ext", context.cacheDir)
        var keepBackup = false
        try {
            checkNotNull(resolver.openInputStream(uri)).use { input ->
                original.outputStream().use { input.copyTo(it) }
            }
            val edited = File.createTempFile("comment", ".$ext", context.cacheDir)
            try {
                original.copyTo(edited, overwrite = true)
                check(edited.writeCommentTag(description))
                fun replace(file: File) {
                    checkNotNull(resolver.openOutputStream(uri, "wt")).use { output ->
                        file.inputStream().use { check(it.copyTo(output) == file.length()) }
                    }
                    checkNotNull(resolver.openFileDescriptor(uri, "r")).use { check(it.statSize == file.length()) }
                }
                // An asynchronous MediaStore scan after closing a writable descriptor
                // can race a subsequent rename. Publish the completed edit explicitly.
                resolver.setPending(uri, true)
                try {
                    replace(edited)
                } catch (e: Exception) {
                    keepBackup = true
                    replace(original)
                    keepBackup = false
                    throw e
                } finally {
                    resolver.setPending(uri, false)
                }
                return edited.length()
            } finally {
                edited.delete()
            }
        } finally {
            if (!keepBackup) original.delete()
        }
    }

    override fun renameFile(path: String, newName: String): File? {
        return renameFileWithExtension(File(path), newName)
    }

    @SuppressLint("UsableSpace")
    override fun getAvailableSpace(): Long {
        return recordDirectory?.usableSpace ?: 0
    }

    override fun requestSystemMoreMemory(context: Context, file: File, requiredSpace: Long) {
        requestAllocateSpace(context, file, requiredSpace)
    }
}
