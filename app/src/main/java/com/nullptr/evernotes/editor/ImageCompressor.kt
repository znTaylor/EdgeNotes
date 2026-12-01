package com.nullptr.evernotes.editor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import com.nullptr.evernotes.i18n.AppI18n
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID

data class PreparedUploadFile(
    val file: File,
    val filename: String,
    val mimeType: String,
    val byteSize: Long,
    val isImage: Boolean,
)

/**
 * Prepares picked/captured images and arbitrary files for chunked upload or offline staging.
 * Matches upstream EdgeEver mobile compression: max edge 2560px, WebP @ quality 82,
 * while preserving GIF and SVG untouched.
 */
object ImageCompressor {
    const val MAX_IMAGE_BYTES = 100L * 1024 * 1024
    const val MAX_ATTACHMENT_BYTES = 1024L * 1024 * 1024
    const val MAX_EDGE_PX = 2560
    const val WEBP_QUALITY = 82
    private const val STREAM_BUFFER_BYTES = 64 * 1024

    val SUPPORTED_IMAGE_MIMES = setOf(
        "image/png",
        "image/jpeg",
        "image/gif",
        "image/webp",
        "image/avif",
        "image/svg+xml",
    )

    fun computeTargetDimensions(width: Int, height: Int, maxEdge: Int = MAX_EDGE_PX): Pair<Int, Int> {
        if (width <= 0 || height <= 0) return 1 to 1
        val longest = maxOf(width, height)
        if (longest <= maxEdge) return width to height
        val scale = maxEdge.toDouble() / longest.toDouble()
        return maxOf(1, (width * scale).toInt()) to maxOf(1, (height * scale).toInt())
    }

    suspend fun prepareImageFromUri(
        context: Context,
        uri: Uri,
        compressEnabled: Boolean,
        stagingDir: File,
    ): PreparedUploadFile = withContext(Dispatchers.IO) {
        stagingDir.mkdirs()
        val displayName = queryDisplayName(context, uri)
        val resolverMime = context.contentResolver.getType(uri)
        val rawFile = File(stagingDir, "raw-${UUID.randomUUID()}")
        try {
            val rawSize = copyUriToFile(context, uri, rawFile, MAX_IMAGE_BYTES)
            if (rawSize <= 0L) throw IOException(AppI18n.t("所选图片为空", "Selected image is empty"))
            transcodeOrKeepImage(rawFile, rawSize, displayName, resolverMime, compressEnabled, stagingDir)
        } catch (t: Throwable) {
            rawFile.delete()
            throw t
        }
    }

    /**
     * Stages a copy of an already-local [file] (e.g. from Share-In) into [stagingDir]
     * and applies the same compression/transcoding policy as [prepareImageFromUri].
     */
    suspend fun prepareImageFromFile(
        file: File,
        displayName: String,
        mimeTypeHint: String?,
        compressEnabled: Boolean,
        stagingDir: File,
    ): PreparedUploadFile = withContext(Dispatchers.IO) {
        stagingDir.mkdirs()
        val rawFile = File(stagingDir, "raw-${UUID.randomUUID()}")
        try {
            val rawSize = copyFileBounded(file, rawFile, MAX_IMAGE_BYTES)
            if (rawSize <= 0L) throw IOException(AppI18n.t("所选图片为空", "Selected image is empty"))
            transcodeOrKeepImage(rawFile, rawSize, displayName, mimeTypeHint, compressEnabled, stagingDir)
        } catch (t: Throwable) {
            rawFile.delete()
            throw t
        }
    }

    private fun transcodeOrKeepImage(
        rawFile: File,
        rawSize: Long,
        displayName: String?,
        mimeTypeHint: String?,
        compressEnabled: Boolean,
        stagingDir: File,
    ): PreparedUploadFile {
        val sniffedMime = sniffImageMime(rawFile)
        val effectiveMime = sniffedMime
            ?: mimeTypeHint?.substringBefore(';')?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
            ?: ResourceDocumentCodec.inferMimeType(displayName ?: "image.jpg")
        val rawName = ResourceDocumentCodec.ensureExtension(
            ResourceDocumentCodec.sanitizeFilename(displayName ?: "image"),
            effectiveMime,
        )

        // Keep animated GIF and vector SVG intact.
        if (effectiveMime == "image/gif" || effectiveMime == "image/svg+xml") {
            return PreparedUploadFile(
                file = rawFile,
                filename = rawName,
                mimeType = effectiveMime,
                byteSize = rawSize,
                isImage = true,
            )
        }

        val mustTranscode = effectiveMime !in SUPPORTED_IMAGE_MIMES
        if (!compressEnabled && !mustTranscode) {
            return PreparedUploadFile(
                file = rawFile,
                filename = rawName,
                mimeType = effectiveMime,
                byteSize = rawSize,
                isImage = true,
            )
        }

        val webpFile = File(stagingDir, "cmp-${UUID.randomUUID()}.webp")
        try {
            var wasResized = false
            val source = ImageDecoder.createSource(rawFile)
            val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val srcW = info.size.width
                val srcH = info.size.height
                val (targetW, targetH) = computeTargetDimensions(srcW, srcH, MAX_EDGE_PX)
                if (targetW < srcW || targetH < srcH) {
                    wasResized = true
                    decoder.setTargetSize(targetW, targetH)
                }
            }
            try {
                val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Bitmap.CompressFormat.WEBP_LOSSY
                } else {
                    @Suppress("DEPRECATION")
                    Bitmap.CompressFormat.WEBP
                }
                webpFile.outputStream().use { out ->
                    if (!bitmap.compress(format, WEBP_QUALITY, out)) {
                        throw IOException(AppI18n.t("图片压缩失败", "Failed to compress image"))
                    }
                }
            } finally {
                bitmap.recycle()
            }

            val compressedSize = webpFile.length()
            // If original wasn't downscaled, was already a supported format, and WebP got bigger, keep original.
            if (!wasResized && !mustTranscode && compressedSize >= rawSize) {
                webpFile.delete()
                return PreparedUploadFile(
                    file = rawFile,
                    filename = rawName,
                    mimeType = effectiveMime,
                    byteSize = rawSize,
                    isImage = true,
                )
            }
            require(compressedSize in 1L..MAX_IMAGE_BYTES) {
                AppI18n.t("图片大小超出 100 MiB 限制", "Image size exceeds the 100 MiB limit")
            }
            rawFile.delete()
            val baseName = rawName.substringBeforeLast('.', rawName).ifBlank { "image" }
            return PreparedUploadFile(
                file = webpFile,
                filename = "$baseName.webp",
                mimeType = "image/webp",
                byteSize = compressedSize,
                isImage = true,
            )
        } catch (e: Throwable) {
            webpFile.delete()
            if (!mustTranscode) {
                return PreparedUploadFile(
                    file = rawFile,
                    filename = rawName,
                    mimeType = effectiveMime,
                    byteSize = rawSize,
                    isImage = true,
                )
            }
            throw e
        }
    }

    private fun copyFileBounded(source: File, dest: File, maxBytes: Long): Long {
        if (!source.isFile) throw IOException(AppI18n.t("分享的图片文件不存在", "Shared image file does not exist"))
        val buffer = ByteArray(STREAM_BUFFER_BYTES)
        var total = 0L
        source.inputStream().use { stream ->
            dest.outputStream().use { out ->
                while (true) {
                    val read = stream.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > maxBytes) {
                        val limit = ResourceDocumentCodec.formatByteSize(maxBytes)
                        throw IOException(
                            AppI18n.t(
                                "文件大小超过允许上限（$limit）",
                                "File size exceeds the $limit limit",
                            ),
                        )
                    }
                    out.write(buffer, 0, read)
                }
            }
        }
        return total
    }

    suspend fun prepareAttachmentFromUri(
        context: Context,
        uri: Uri,
        stagingDir: File,
    ): PreparedUploadFile = withContext(Dispatchers.IO) {
        stagingDir.mkdirs()
        val rawName = ResourceDocumentCodec.sanitizeFilename(queryDisplayName(context, uri) ?: "attachment")
            .ifEmpty { "attachment" }
        val resolverMime = context.contentResolver.getType(uri)
        val mimeType = ResourceDocumentCodec.inferMimeType(rawName, resolverMime)
        val finalName = ResourceDocumentCodec.ensureExtension(rawName, mimeType)

        val tempFile = File(stagingDir, "att-${UUID.randomUUID()}")
        try {
            val size = copyUriToFile(context, uri, tempFile, MAX_ATTACHMENT_BYTES)
            if (size <= 0L) throw IOException(AppI18n.t("所选文件为空", "Selected file is empty"))
            PreparedUploadFile(
                file = tempFile,
                filename = finalName,
                mimeType = mimeType,
                byteSize = size,
                isImage = false,
            )
        } catch (t: Throwable) {
            tempFile.delete()
            throw t
        }
    }

    fun queryDisplayName(context: Context, uri: Uri): String? {
        if (uri.scheme == "file") return uri.lastPathSegment
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else {
                    null
                }
            }
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment
    }

    private fun copyUriToFile(context: Context, uri: Uri, dest: File, maxBytes: Long): Long {
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IOException(AppI18n.t("无法读取所选文件", "Unable to read the selected file"))
        val buffer = ByteArray(STREAM_BUFFER_BYTES)
        var total = 0L
        input.use { stream ->
            dest.outputStream().use { out ->
                while (true) {
                    val read = stream.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > maxBytes) {
                        val limit = ResourceDocumentCodec.formatByteSize(maxBytes)
                        throw IOException(
                            AppI18n.t(
                                "文件大小超过允许上限（$limit）",
                                "File size exceeds the $limit limit",
                            ),
                        )
                    }
                    out.write(buffer, 0, read)
                }
            }
        }
        return total
    }

    private fun sniffImageMime(file: File): String? {
        val bytes = file.inputStream().use { it.readNBytes(256) }
        fun starts(vararg b: Int) = bytes.size >= b.size && b.indices.all { bytes[it] == b[it].toByte() }
        val head = String(bytes).trimStart().lowercase()
        return when {
            head.startsWith("<svg") || (head.startsWith("<?xml") && head.contains("<svg")) -> "image/svg+xml"
            starts(0x89, 0x50, 0x4E, 0x47) -> "image/png"
            starts(0xFF, 0xD8, 0xFF) -> "image/jpeg"
            starts(0x47, 0x49, 0x46, 0x38) -> "image/gif"
            bytes.size >= 12 && starts(0x52, 0x49, 0x46, 0x46) &&
                String(bytes, 8, 4, Charsets.US_ASCII) == "WEBP" -> "image/webp"
            else -> null
        }
    }
}
