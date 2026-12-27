package io.github.lengsukq.dshgateway

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

/**
 * WebView receives app-owned content URIs. Some document providers revoke their
 * read grant before Chromium opens the upload stream; a private staged copy
 * keeps the file readable for the entire upload without exposing public storage.
 */
object UploadStaging {
    private const val DIRECTORY = "uploads"
    private const val MAX_AGE_MS = 24L * 60 * 60 * 1000

    data class StagedFile(val uri: Uri, val name: String, val size: Long)

    fun stage(context: Context, source: Uri): StagedFile {
        val resolver = context.contentResolver
        val name = safeName(resolver.query(source, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        })
        val directory = File(File(context.cacheDir, DIRECTORY), UUID.randomUUID().toString())
        if (!directory.mkdirs()) throw IOException("无法创建上传暂存目录")
        val target = File(directory, name)
        try {
            val input = resolver.openInputStream(source) ?: throw IOException("无法读取所选文件")
            input.use { sourceStream ->
                FileOutputStream(target).use { destination ->
                    sourceStream.copyTo(destination, DEFAULT_BUFFER_SIZE)
                }
            }
        } catch (error: Exception) {
            directory.deleteRecursively()
            throw if (error is IOException) error else IOException("无法读取所选文件", error)
        }
        if (target.length() == 0L) {
            directory.deleteRecursively()
            throw IOException("所选文件为空")
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.uploads", target)
        return StagedFile(uri, name, target.length())
    }

    fun prune(context: Context, now: Long = System.currentTimeMillis()) {
        val cutoff = now - MAX_AGE_MS
        File(context.cacheDir, DIRECTORY).listFiles()?.forEach { entry ->
            if (entry.lastModified() < cutoff) entry.deleteRecursively()
        }
    }

    internal fun safeName(requested: String?): String {
        val cleaned = requested.orEmpty()
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("[\\u0000-\\u001F]"), "")
            .trim()
        val fallback = cleaned.ifEmpty { "upload.bin" }
        val extension = fallback.substringAfterLast('.', "").takeIf { it.isNotEmpty() && it.length <= 12 }?.let { ".$it" }.orEmpty()
        val stem = fallback.removeSuffix(extension).take((120 - extension.length).coerceAtLeast(1)).ifEmpty { "upload" }
        return stem + extension
    }
}

object UploadRequest {
    private val mimePattern = Regex("^[A-Za-z0-9][A-Za-z0-9!#$&^_.+-]*/[A-Za-z0-9][A-Za-z0-9!#$&^_.+*-]*$")
    private val extensionMimes = mapOf(
        "pdf" to "application/pdf",
        "png" to "image/png",
        "jpg" to "image/jpeg",
        "jpeg" to "image/jpeg",
        "webp" to "image/webp",
        "gif" to "image/gif",
        "txt" to "text/plain",
        "md" to "text/markdown",
        "json" to "application/json",
        "zip" to "application/zip",
        "csv" to "text/csv",
    )

    /** Normalizes WebChrome accept types into values accepted by DocumentsUI. */
    fun mimeTypes(accepted: Array<String>?): Array<String> {
        val values = accepted.orEmpty()
            .flatMap { it.split(',') }
            .map { it.trim().lowercase() }
            .flatMap { value ->
                when {
                    mimePattern.matches(value) -> listOf(value)
                    value.startsWith(".") -> listOfNotNull(extensionMimes[value.drop(1)])
                    else -> listOfNotNull(extensionMimes[value])
                }
            }
            .distinct()
        return (values.ifEmpty { listOf("*/*") }).toTypedArray()
    }
}
