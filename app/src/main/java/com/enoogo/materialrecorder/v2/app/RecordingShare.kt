package com.enoogo.materialrecorder.v2.app

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.core.content.FileProvider
import com.enoogo.materialrecorder.R
import com.enoogo.materialrecorder.v2.data.isContentPath
import java.io.File

object RecordingShare {
    private const val WECHAT = "com.tencent.mm"
    private const val BINARY = "application/octet-stream"

    @JvmStatic
    fun single(context: Context, path: String?, name: String?, format: String?) {
        share(context, listOfNotNull(path), context.getString(R.string.share_record, name), format)
    }

    @JvmStatic
    fun multiple(context: Context, paths: List<String>) {
        val title = context.resources.getQuantityString(R.plurals.share_records_count, paths.size, paths.size)
        share(context, paths, title, null)
    }

    private fun share(context: Context, paths: List<String>, title: String, format: String?) {
        if (paths.isEmpty()) {
            Toast.makeText(context, R.string.please_select_record_to_share, Toast.LENGTH_LONG).show()
            return
        }
        try {
            val uris = paths.map { path ->
                if (path.isContentPath()) Uri.parse(path) else {
                    val file = File(path)
                    require(file.isFile && file.canRead())
                    FileProvider.getUriForFile(context, context.packageName + ".app_file_provider", file)
                }
            }
            val type = when {
                paths.size != 1 -> "audio/*"
                paths.first().isContentPath() -> audioType(format.orEmpty())
                else -> audioType(File(paths.first()).extension.ifEmpty { format.orEmpty() })
            }
            context.startActivity(chooser(context.packageManager, uris, type, title))
        } catch (_: IllegalArgumentException) {
            Toast.makeText(context, R.string.title_file_is_not_available, Toast.LENGTH_LONG).show()
        } catch (_: SecurityException) {
            Toast.makeText(context, R.string.title_file_is_not_available, Toast.LENGTH_LONG).show()
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, R.string.error_unknown, Toast.LENGTH_LONG).show()
        }
    }

    internal fun audioType(extension: String): String = when (val ext = extension.lowercase()) {
        "m4a", "mp4" -> "audio/mp4"
        "3gp", "3gpp", "3ga" -> "audio/3gpp"
        "mp3" -> "audio/mpeg"
        "wav" -> "audio/wav"
        else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?.takeIf { it.startsWith("audio/") } ?: "audio/*"
    }

    private fun accepts(pm: PackageManager, intent: Intent): Boolean =
        pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY).any {
            it.activityInfo.exported && it.activityInfo.packageName == WECHAT
        }

    internal fun chooser(
        pm: PackageManager,
        uris: List<Uri>,
        type: String,
        title: String,
    ): Intent {
        val multiple = uris.size > 1
        fun send(mime: String) = Intent(if (multiple) Intent.ACTION_SEND_MULTIPLE else Intent.ACTION_SEND).apply {
            this.type = mime
            if (multiple) putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            else putExtra(Intent.EXTRA_STREAM, uris.first())
            clipData = ClipData(title, arrayOf(mime), ClipData.Item(uris.first())).apply {
                uris.drop(1).forEach { addItem(ClipData.Item(it)) }
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        val audio = send(type)
        val file = send(BINARY)
        // Some WeChat versions only register a generic file receiver. Let Android
        // resolve the installed version instead of assuming a private activity name.
        val wechat = sequenceOf(file, audio, send("*/*"))
            .map { Intent(it).setPackage(WECHAT) }
            .firstOrNull { accepts(pm, it) }

        return Intent.createChooser(audio, title).apply {
            putExtra(Intent.EXTRA_ALTERNATE_INTENTS, arrayOf(file))
            if (wechat != null) putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(wechat))
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}
