package com.polskiewin.librechat.util

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

data class StagedLocalFile(
    val path: String,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long
)

object MediaIntentHelper {
    private const val MAX_IMAGE_INPUT_BYTES = 10L * 1024L * 1024L
    private const val MAX_IMAGE_SOURCE_DIM = 4096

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

    /**
     * Downsamples and compresses profile/server avatars & banners to compact `.webp` files
     * so RAM and P2P metadata storage stay tiny.
     */
    fun compressImageToWebp(
        context: Context,
        uri: Uri,
        subdir: String = "banners",
        maxWidth: Int = 1280,
        maxHeight: Int = 480,
        maxBytes: Int = 260 * 1024,
    ): StagedLocalFile? {
        val decoded: Bitmap = decodeDownsampledBitmap(context, uri, maxWidth, maxHeight) ?: return null
        var working = decoded
        try {
            val w = working.width.coerceAtLeast(1)
            val h = working.height.coerceAtLeast(1)
            if (w > maxWidth || h > maxHeight) {
                val ratio = minOf(maxWidth.toFloat() / w, maxHeight.toFloat() / h)
                val targetW = (w * ratio).roundToInt().coerceAtLeast(1)
                val targetH = (h * ratio).roundToInt().coerceAtLeast(1)
                val scaled = Bitmap.createScaledBitmap(working, targetW, targetH, true)
                if (scaled !== working) {
                    working.recycle()
                    working = scaled
                }
            }

            @Suppress("DEPRECATION")
            val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                Bitmap.CompressFormat.WEBP
            }

            val baos = ByteArrayOutputStream()
            var chosenBytes = ByteArray(0)
            for (quality in intArrayOf(86, 72, 58, 44, 32)) {
                baos.reset()
                working.compress(format, quality, baos)
                chosenBytes = baos.toByteArray()
                if (chosenBytes.size <= maxBytes) break
            }

            val targetDir = File(context.filesDir, "media/$subdir").apply { mkdirs() }
            val outFile = File(targetDir, "${System.currentTimeMillis()}_img.webp")
            FileOutputStream(outFile).use { it.write(chosenBytes) }
            return StagedLocalFile(
                path = outFile.absolutePath,
                fileName = outFile.name,
                mimeType = "image/webp",
                sizeBytes = chosenBytes.size.toLong()
            )
        } finally {
            if (!working.isRecycled) {
                working.recycle()
            }
        }
    }

    private fun decodeDownsampledBitmap(
        context: Context,
        uri: Uri,
        maxWidth: Int,
        maxHeight: Int,
    ): Bitmap? {
        val resolver = context.contentResolver
        val reportedBytes = runCatching {
            resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        }.getOrDefault(-1L)
        if (reportedBytes > MAX_IMAGE_INPUT_BYTES) {
            AppFileLogger.w("Media", "Rejected image exceeding 10MB limit: ${reportedBytes}B")
            return null
        }

        // Always inspect dimensions via inJustDecodeBounds before allocating any pixel buffer.
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching {
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        }
        val srcW = bounds.outWidth
        val srcH = bounds.outHeight
        if (srcW <= 0 || srcH <= 0 || srcW > MAX_IMAGE_SOURCE_DIM || srcH > MAX_IMAGE_SOURCE_DIM) {
            AppFileLogger.w("Media", "Rejected invalid/oversized image dimensions: ${srcW}x${srcH}")
            return null
        }

        var sampleSize = 1
        while ((srcW / sampleSize) > maxWidth || (srcH / sampleSize) > maxHeight) {
            sampleSize *= 2
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return try {
                val src = ImageDecoder.createSource(resolver, uri)
                ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                    val sw = info.size.width.coerceAtLeast(1)
                    val sh = info.size.height.coerceAtLeast(1)
                    if (sw > MAX_IMAGE_SOURCE_DIM || sh > MAX_IMAGE_SOURCE_DIM) {
                        throw IllegalArgumentException("Image exceeds maximum safe dimensions")
                    }
                    if (sw > maxWidth || sh > maxHeight) {
                        val ratio = minOf(maxWidth.toFloat() / sw, maxHeight.toFloat() / sh)
                        decoder.setTargetSize(
                            (sw * ratio).roundToInt().coerceAtLeast(1),
                            (sh * ratio).roundToInt().coerceAtLeast(1)
                        )
                    }
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            } catch (_: OutOfMemoryError) {
                null
            } catch (_: Throwable) {
                null
            }
        }

        val opts = BitmapFactory.Options().apply {
            inSampleSize = max(1, sampleSize)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return try {
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        } catch (_: OutOfMemoryError) {
            null
        } catch (_: Throwable) {
            null
        }
    }

    fun openLocalFileIntent(context: Context, localPath: String, mimeType: String?): Boolean {
        val file = File(localPath)
        val lower = runCatching { file.canonicalPath.lowercase() }.getOrDefault(localPath.lowercase())
        if (lower.contains("/librechat_core/") || lower.contains("/databases/") ||
            lower.contains("/shared_prefs/") || lower.endsWith(".db") ||
            lower.endsWith(".key") || lower.endsWith(".enc")
        ) {
            return false
        }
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
        if (ext == "webp") return "image/webp"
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
