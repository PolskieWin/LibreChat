package com.polskiewin.librechat.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream

data class StagedLocalFile(
    val path: String,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long
)

object MediaIntentHelper {
    fun stageUriToCache(context: Context, uri: Uri, subdir: String = "outgoing"): StagedLocalFile? {
        val resolver = context.contentResolver
        var displayName = "attachment"
        var reportedSize = -1L
        resolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIdx >= 0) {
                    displayName = cursor.getString(nameIdx).orEmpty().ifBlank { "attachment" }
                }
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                    reportedSize = cursor.getLong(sizeIdx)
                }
            }
        }
        val safeName = displayName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val mime = resolver.getType(uri)
            ?: guessMimeFromName(safeName)

        val targetDir = File(context.filesDir, "media/$subdir").apply { mkdirs() }
        val targetFile = File(targetDir, "${System.currentTimeMillis()}_$safeName")

        resolver.openInputStream(uri)?.use { input ->
            FileOutputStream(targetFile).use { output ->
                input.copyTo(output, bufferSize = 64 * 1024)
            }
        } ?: return null

        val exactBytes = if (reportedSize > 0L) reportedSize else targetFile.length()
        return StagedLocalFile(
            path = targetFile.absolutePath,
            fileName = displayName,
            mimeType = mime,
            sizeBytes = exactBytes
        )
    }

    fun openLocalFileIntent(context: Context, localPath: String, mimeType: String?): Boolean {
        val file = File(localPath)
        if (!file.exists()) return false
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        val resolvedMime = mimeType?.takeIf { it.isNotBlank() } ?: guessMimeFromName(file.name)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, resolvedMime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(
                Intent.createChooser(intent, "Open ${file.name}")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            true
        }.getOrDefault(false)
    }

    fun guessMimeFromName(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext == "apk") return "application/vnd.android.package-archive"
        if (ext == "pdf") return "application/pdf"
        if (ext == "mp4") return "video/mp4"
        if (ext == "mp3") return "audio/mpeg"
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format("%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format("%.1f MB", mb)
        return String.format("%.2f GB", mb / 1024.0)
    }

    fun formatTransferSpeed(bytesPerSec: Double): String {
        if (bytesPerSec <= 0.0) return ""
        val mbps = bytesPerSec / (1024.0 * 1024.0)
        return if (mbps >= 0.1) {
            String.format("%.2f MB/s", mbps)
        } else {
            String.format("%.0f KB/s", bytesPerSec / 1024.0)
        }
    }
}
