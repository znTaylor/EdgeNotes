package com.nullptr.evernotes.data.share

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.IntentCompat
import com.nullptr.evernotes.editor.ImageCompressor
import com.nullptr.evernotes.editor.ResourceDocumentCodec
import com.nullptr.evernotes.i18n.AppI18n
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID

data class StagedSharedImage(
    val id: String,
    val file: File,
    val filename: String,
    val mimeType: String,
)

data class PendingSharePayload(
    val id: String,
    val batchDir: File?,
    val subject: String?,
    val text: String?,
    val webUrl: String?,
    val images: List<StagedSharedImage>,
)

/**
 * Extracts shared text, URLs, and image streams from incoming Android `ACTION_SEND` /
 * `ACTION_SEND_MULTIPLE` Intents, staging image bytes immediately in `cacheDir/share_inbox/`
 * before temporary URI permissions expire.
 */
object ShareIntentParser {
    private const val SHARE_INBOX_DIR = "share_inbox"
    private const val MAX_SHARED_IMAGES = 20
    private const val BUFFER_BYTES = 64 * 1024

    fun isShareIntent(intent: Intent?): Boolean {
        if (intent == null) return false
        if ((intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return false
        val action = intent.action
        return action == Intent.ACTION_SEND || action == Intent.ACTION_SEND_MULTIPLE
    }

    suspend fun extractAndStage(context: Context, intent: Intent): PendingSharePayload? =
        withContext(Dispatchers.IO) {
            if (!isShareIntent(intent)) return@withContext null

            val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }

            val extraText = intent.getStringExtra(Intent.EXTRA_TEXT)
                ?.takeIf { it.isNotBlank() }
                ?: extractClipText(intent)

            val imageUris = collectImageUris(context, intent)
            val batchId = UUID.randomUUID().toString()
            val stagedImages = mutableListOf<StagedSharedImage>()
            var batchDir: File? = null

            if (imageUris.isNotEmpty()) {
                batchDir = File(context.cacheDir, "$SHARE_INBOX_DIR/$batchId").apply { mkdirs() }
                for (uri in imageUris.take(MAX_SHARED_IMAGES)) {
                    val staged = stageImageUri(context, uri, batchDir)
                    if (staged != null) {
                        stagedImages += staged
                    }
                }
                if (stagedImages.isEmpty()) {
                    batchDir.deleteRecursively()
                    batchDir = null
                }
            }

            val webUrl = WebClipper.extractWebUrl(extraText, subject)
            if (subject.isNullOrBlank() && extraText.isNullOrBlank() && stagedImages.isEmpty()) {
                return@withContext null
            }

            PendingSharePayload(
                id = batchId,
                batchDir = batchDir,
                subject = subject,
                text = extraText,
                webUrl = webUrl,
                images = stagedImages,
            )
        }

    fun cleanupPayload(payload: PendingSharePayload) {
        payload.batchDir?.deleteRecursively()
    }

    fun cleanupAllStale(context: Context) {
        File(context.cacheDir, SHARE_INBOX_DIR).deleteRecursively()
    }

    private fun extractClipText(intent: Intent): String? {
        val clip = intent.clipData ?: return null
        val parts = mutableListOf<String>()
        for (i in 0 until clip.itemCount) {
            val text = clip.getItemAt(i)?.text?.toString()?.trim()
            if (!text.isNullOrEmpty()) parts += text
        }
        return parts.joinToString("\n").takeIf { it.isNotBlank() }
    }

    private fun collectImageUris(context: Context, intent: Intent): List<Uri> {
        val candidates = LinkedHashSet<Uri>()
        when (intent.action) {
            Intent.ACTION_SEND -> {
                IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let {
                    candidates += it
                }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    ?.forEach { candidates += it }
            }
        }
        val clip = intent.clipData
        if (clip != null) {
            for (i in 0 until clip.itemCount) {
                clip.getItemAt(i)?.uri?.let { candidates += it }
            }
        }
        val intentMime = intent.type?.lowercase().orEmpty()
        return candidates.filter { uri ->
            val resolverMime = runCatching { context.contentResolver.getType(uri) }.getOrNull()?.lowercase()
            when {
                resolverMime != null -> resolverMime.startsWith("image/")
                intentMime.startsWith("image/") -> true
                else -> false
            }
        }
    }

    private fun stageImageUri(context: Context, uri: Uri, batchDir: File): StagedSharedImage? {
        val resolverMime = runCatching { context.contentResolver.getType(uri) }
            .getOrNull()
            ?.substringBefore(';')
            ?.trim()
            ?.lowercase()
            ?.takeIf { it.isNotBlank() }
            ?: "image/jpeg"
        val rawName = queryDisplayName(context, uri) ?: "shared_image"
        val safeName = ResourceDocumentCodec.ensureExtension(
            ResourceDocumentCodec.sanitizeFilename(rawName),
            resolverMime,
        )
        val id = UUID.randomUUID().toString()
        val targetFile = File(batchDir, "$id-$safeName")
        return try {
            val bytes = copyUriBounded(context, uri, targetFile, ImageCompressor.MAX_IMAGE_BYTES)
            if (bytes <= 0L) {
                targetFile.delete()
                null
            } else {
                StagedSharedImage(
                    id = id,
                    file = targetFile,
                    filename = safeName,
                    mimeType = resolverMime,
                )
            }
        } catch (_: Throwable) {
            targetFile.delete()
            null
        }
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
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

    private fun copyUriBounded(context: Context, uri: Uri, dest: File, maxBytes: Long): Long {
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IOException(AppI18n.t("无法读取分享的图片", "Unable to read the shared image"))
        val buffer = ByteArray(BUFFER_BYTES)
        var total = 0L
        input.use { stream ->
            dest.outputStream().use { out ->
                while (true) {
                    val read = stream.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > maxBytes) {
                        throw IOException(AppI18n.t("分享的图片超过 100 MiB 上限", "Shared image exceeds the 100 MiB limit"))
                    }
                    out.write(buffer, 0, read)
                }
            }
        }
        return total
    }
}
