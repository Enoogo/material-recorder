package com.enoogo.materialrecorder.v2.audio

import android.content.ContentResolver
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.enoogo.materialrecorder.v2.data.isContentPath
import java.io.DataInputStream
import java.io.FileInputStream

/** The WAV and AAC readers need random access, including for storage provider documents. */
internal class AudioInputFile private constructor(private val stream: FileInputStream) : DataInputStream(stream) {
    val fd get() = stream.fd
    val filePointer get() = stream.channel.position()
    fun length() = stream.channel.size()
    fun seek(position: Long) { stream.channel.position(position) }

    companion object {
        fun open(path: String, resolver: ContentResolver? = null): AudioInputFile {
            if (!path.isContentPath()) return AudioInputFile(FileInputStream(path))
            val descriptor = checkNotNull(resolver?.openFileDescriptor(Uri.parse(path), "r"))
            return AudioInputFile(ParcelFileDescriptor.AutoCloseInputStream(descriptor))
        }
    }
}
