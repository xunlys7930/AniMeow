package com.animeow.app.util

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

private const val SHARED_DIR_NAME = "shared"
private const val STALE_SHARED_FILE_MAX_AGE_MS = 24L * 60L * 60L * 1000L

/**
 * Writes text content into `cacheDir/shared/<fileName>` and opens the system share chooser
 * via [FileProvider] with read-URI permission granted.
 */
internal fun shareTextAsFile(
    context: Context,
    fileName: String,
    content: String,
    mimeType: String = "text/markdown",
    chooserTitle: String = "分享文件",
): Result<Unit> = runCatching {
    val safeName = fileName.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "export.txt" }
    val sharedDir = File(context.cacheDir, SHARED_DIR_NAME).apply { mkdirs() }
    val cutoff = System.currentTimeMillis() - STALE_SHARED_FILE_MAX_AGE_MS
    sharedDir.listFiles()?.forEach { old ->
        if (old.isFile && old.name != safeName && old.lastModified() < cutoff) {
            runCatching { old.delete() }
        }
    }
    val targetFile = File(sharedDir, safeName)
    targetFile.writeText(content, Charsets.UTF_8)

    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", targetFile)
    val sendIntent = Intent(Intent.ACTION_SEND).apply {
        type = mimeType
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, safeName)
        clipData = ClipData.newRawUri(safeName, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val chooser = Intent.createChooser(sendIntent, chooserTitle).apply {
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (context !is Activity) {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
    context.startActivity(chooser)
}
