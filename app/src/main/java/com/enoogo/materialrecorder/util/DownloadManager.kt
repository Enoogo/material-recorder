/*
 * Copyright 2021 Dmytro Ponomarenko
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

package com.enoogo.materialrecorder.util

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import com.enoogo.materialrecorder.R
import com.enoogo.materialrecorder.audio.AudioDecoder
import com.enoogo.materialrecorder.v2.data.fileName
import com.enoogo.materialrecorder.v2.data.isContentPath
import timber.log.Timber
import java.io.*

private const val MAX_INSERT_ATTEMPTS = 32

/**
 * Copies list of files into Download directory.
 * @author Dimowner
 */
fun downloadFiles(context: Context, paths: List<String>, listener: OnCopyListListener?) {
	val resolver = context.contentResolver
	val list = paths.map { path ->
		if (path.isContentPath()) {
			val uri = Uri.parse(path)
			runCatching {
				val name = checkNotNull(resolver.fileName(uri))
				val size = checkNotNull(resolver.openFileDescriptor(uri, "r")).use { it.statSize }
				DownloadSource(name, size, uri = uri)
			}.getOrElse {
				listener?.onError(context.getString(R.string.title_file_is_not_available))
				return
			}
		} else {
			val file = File(path)
			DownloadSource(file.name, file.length(), file = file)
		}
	}
	var copied = 0
	var copiedPercent = 0
	var failed = 0
	var totalSize = 0f
	for (f in list) {
		totalSize += f.size
	}
	totalSize /= 100

	for (f in list) {
		val size = f.size/100f
		listener?.onStartCopy(f.name)
		val copyListener = object : OnCopyListener {
			override fun isCancel(): Boolean = listener?.isCancel ?: false

			override fun onCopyProgress(percent: Int) {
				val globalProgress = copiedPercent + (percent * size) / totalSize
				listener?.onCopyProgress(globalProgress.toInt())
			}

			override fun onCanceled() {
				listener?.onCanceled()
			}

			override fun onCopyFinish(message: String) {
				copied++
				copiedPercent += ((size * 100) / totalSize).toInt()
				if (copied + failed == list.size) {
					if (list.size == 1) {
						listener?.onCopyFinish(message)
					} else if (copied == list.size) {
						listener?.onCopyFinish(context.resources.getQuantityString(R.plurals.downloading_success_count, copied, copied))
					} else if (failed == list.size) {
						listener?.onCopyFinish(context.resources.getQuantityString(R.plurals.downloading_failed_count, failed, failed))
					} else if (copied > 0 && failed > 0) {
						listener?.onCopyFinish(context.getString(R.string.downloading_success_and_fail_count, copied, failed))
					} else {
						listener?.onCopyFinish(message)
					}
				}
			}

			override fun onError(message: String) {
				failed++
				if (copied + failed == list.size) {
					if (list.size == 1) {
						listener?.onError(message)
					} else if (copied > 0 && failed > 0) {
						listener?.onCopyFinish(context.getString(R.string.downloading_success_and_fail_count, copied, failed))
					} else if (failed == list.size) {
						listener?.onCopyFinish(context.resources.getQuantityString(R.plurals.downloading_failed_count, failed, failed))
					}
				}
			}
		}
		downloadRecording(context, f, copyListener)
	}
}

private data class DownloadSource(val name: String, val size: Long, val file: File? = null, val uri: Uri? = null)

@Suppress("DEPRECATION")
private fun downloadRecording(context: Context, source: DownloadSource, listener: OnCopyListener) {
	val resolver = context.contentResolver
	var item: Uri? = null
	var legacy: File? = null
	var complete = false
	try {
		val input = source.file?.inputStream() ?: checkNotNull(resolver.openInputStream(checkNotNull(source.uri)))
		input.use {
			val output = if (Build.VERSION.SDK_INT >= 29) {
				if (isUriFileAlreadyExists(context, source.name)) {
					listener.onError(context.getString(R.string.downloading_failed_file_already_exists, source.name))
					return
				}
				val mime = source.file?.let { AudioDecoder.readRecordMime(it) } ?: source.uri?.let(resolver::getType)
				item = checkNotNull(insertDownloadEntry(resolver, source.name, mime))
				checkNotNull(resolver.openOutputStream(checkNotNull(item)))
			} else {
				val folder = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
				legacy = checkNotNull(FileUtil.createFile(folder, File(source.name).name))
				checkNotNull(legacy).outputStream()
			}
			output.use {
				val buffer = ByteArray(64 * 1024)
				var bytes = 0L
				while (true) {
					if (listener.isCancel) {
						listener.onCanceled()
						return
					}
					val count = input.read(buffer)
					if (count < 0) break
					output.write(buffer, 0, count)
					bytes += count
					if (source.size > 0) listener.onCopyProgress((bytes * 100 / source.size).toInt())
				}
				check(bytes > 0 && (source.size < 0 || bytes == source.size))
			}
		}
		complete = true
		listener.onCopyFinish(context.getString(R.string.downloading_success, source.name))
	} catch (e: Exception) {
		Timber.e(e)
		listener.onError(context.getString(R.string.downloading_failed, source.name))
	} finally {
		if (!complete) {
			item?.let { runCatching { resolver.delete(it, null, null) } }
			legacy?.delete()
		}
	}
}

fun copyFileToDir(context: Context, sourceFile: File, destinationFile: File, listener: OnCopyListener?) {
	val sourceName = sourceFile.name
	FileUtil.copyFile(sourceFile, destinationFile,
		object : FileUtil.FileOnCopyListener {
			override fun isCancel(): Boolean {
				return listener?.isCancel ?: false
			}

			override fun onCopyProgress(percent: Int) {
				listener?.onCopyProgress(percent)
			}

			override fun onCanceled() {
				listener?.onCanceled()
			}

			override fun onCopyFinish(message: String?) {
				listener?.onCopyFinish(sourceName)
			}

			override fun onError(message: String?) {
				listener?.onError(sourceName)
			}
		})
}

/**
 * Inserts a new entry into the Downloads collection.
 *
 * MediaStore makes the display name unique by looking at the file system, but the uniqueness of
 * the underlying `_data` column is enforced by the database. When a stale row points to a path
 * that no longer exists on disk (file removed outside of MediaStore, app reinstalled, etc.)
 * MediaStore keeps the requested name and the insert fails with a UNIQUE constraint violation.
 * In that case retry with an explicitly uniquified name.
 *
 * @return Uri of the created entry or null if it was not possible to create it.
 */
@RequiresApi(29)
private fun insertDownloadEntry(resolver: ContentResolver, name: String, mime: String?): Uri? {
	val nameNoExt = FileUtil.removeFileExtension(name)
	val extension = name.removePrefix(nameNoExt)
	for (attempt in 0..MAX_INSERT_ATTEMPTS) {
		val displayName = if (attempt == 0) name else "$nameNoExt ($attempt)$extension"
		val contentValues = ContentValues()
		contentValues.put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
		contentValues.put(MediaStore.MediaColumns.MIME_TYPE, mime)
		contentValues.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
		try {
			return resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, contentValues)
		} catch (e: SQLiteConstraintException) {
			Timber.w(e, "Failed to insert %s into Downloads, retrying with a unique name", displayName)
		} catch (e: IllegalArgumentException) {
			Timber.e(e)
			return null
		} catch (e: IllegalStateException) {
			Timber.e(e)
			return null
		}
	}
	return null
}

@RequiresApi(29)
private fun isUriFileAlreadyExists(context: Context, name: String): Boolean {
	val projection = arrayOf(MediaStore.MediaColumns.DISPLAY_NAME)
	val selection = MediaStore.MediaColumns.DISPLAY_NAME + " = ? AND " +
			MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ?"
	val selectionArgs = arrayOf(name, "%" + Environment.DIRECTORY_DOWNLOADS + "%")
	val cursor = context.contentResolver.query(
		MediaStore.Downloads.EXTERNAL_CONTENT_URI, projection, selection, selectionArgs, null, null
	)
	cursor.use {
		if (it != null && it.moveToFirst()) {
			do {
				if (name.equals(it.getString(0), ignoreCase = true)) {
					return true
				}
			} while (it.moveToNext())
		}
	}
	return false
}
