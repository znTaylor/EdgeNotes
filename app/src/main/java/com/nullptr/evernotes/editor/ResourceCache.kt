package com.nullptr.evernotes.editor

import android.content.Context
import android.util.Base64
import android.util.Log
import android.webkit.WebResourceResponse
import com.nullptr.evernotes.data.api.ApiClient
import com.nullptr.evernotes.data.sync.LocalWebResource
import com.nullptr.evernotes.data.sync.PendingResourceStore
import com.nullptr.evernotes.i18n.AppI18n
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.UUID

/**
 * Loads images referenced by notes for the editor WebView and resolves files for preview/sharing.
 * Instance resources (`/api/v1/resources/<id>/blob`) need the session token and are
 * immutable, so they are cached on disk. Local pending resources (`local-<uuid>`) are served
 * straight from `filesDir/pending_resources` while offline.
 */
class ResourceCache(context: Context) {
    private val appContext = context.applicationContext
    private val dir = File(appContext.cacheDir, "resources").apply { mkdirs() }
    val sharedDir = File(appContext.cacheDir, "shared_resources").apply { mkdirs() }
    val cameraDir = File(appContext.cacheDir, "camera").apply { mkdirs() }
    val stagingDir = File(appContext.cacheDir, "upload_staging").apply { mkdirs() }

    /** Resolves local pending resources first, falling back to remote/cached loading. */
    fun loadForWebView(
        client: ApiClient?,
        http: OkHttpClient,
        pendingResources: PendingResourceStore,
        scope: String,
        source: String,
    ): WebResourceResponse? {
        return when (val local = pendingResources.resolveLocalForWebViewBlocking(scope, source)) {
            is LocalWebResource.FileHit -> WebResourceResponse(local.mimeType, null, local.file.inputStream())
            is LocalWebResource.RedirectToRemote -> load(client, http, local.remoteUrl)
            null -> load(client, http, source)
        }
    }

    /** Runs on a WebView IO thread; blocking network is expected here. */
    fun load(client: ApiClient?, http: OkHttpClient, source: String): WebResourceResponse? {
        val url = resolveUrlOrNull(client, source) ?: return null
        val sameOrigin = client?.isSameOrigin(url) == true
        val cacheable = sameOrigin && url.encodedPath.startsWith("/api/")
        val key = sha256(url.toString())
        val file = File(dir, key)
        val mimeFile = File(dir, "$key.mime")

        if (cacheable && file.isFile) {
            val mime = mimeFile.takeIf { it.isFile }?.readText() ?: sniff(file.inputStream().use { it.readNBytes(256) })
            return WebResourceResponse(mime, null, file.inputStream())
        }
        val request = client?.resourceRequest(url)
            ?: Request.Builder().url(url).get().header("Accept", "*/*").build()
        return try {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val bytes = response.body.bytes()
                val header = response.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase()
                val mime = if (header != null && header.startsWith("image/")) header else sniff(bytes)
                if (cacheable) {
                    val tmp = File(dir, "$key.tmp")
                    tmp.writeBytes(bytes)
                    tmp.renameTo(file)
                    mimeFile.writeText(mime)
                }
                WebResourceResponse(mime, null, ByteArrayInputStream(bytes))
            }
        } catch (e: Exception) {
            Log.w("ResourceCache", "load failed for $url", e)
            null
        }
    }

    fun putCachedFromFile(client: ApiClient, relativeOrAbsolutePath: String, sourceFile: File, mimeType: String) {
        if (!sourceFile.isFile || sourceFile.length() !in 1L..MAX_INLINE_CACHE_BYTES) return
        val url = resolveUrlOrNull(client, relativeOrAbsolutePath) ?: return
        if (!client.isSameOrigin(url) || !url.encodedPath.startsWith("/api/")) return
        val key = sha256(url.toString())
        val file = File(dir, key)
        val mimeFile = File(dir, "$key.mime")
        val tmp = File(dir, "$key.tmp.${UUID.randomUUID()}")
        try {
            dir.mkdirs()
            sourceFile.copyTo(tmp, overwrite = true)
            if (file.exists()) file.delete()
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
            mimeFile.writeText(mimeType)
        } catch (_: Throwable) {
            tmp.delete()
        }
    }

    suspend fun resolveToFile(
        client: ApiClient?,
        pendingResources: PendingResourceStore,
        scope: String,
        source: String,
        http: OkHttpClient? = null,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): Pair<File, String> = withContext(Dispatchers.IO) {
        val trimmed = source.trim()
        if (trimmed.startsWith("data:")) {
            return@withContext decodeDataUriToFile(trimmed)
        }

        PendingResourceStore.extractLocalId(trimmed)?.let { localId ->
            val row = pendingResources.get(scope, localId)
                ?: throw IOException(AppI18n.t("本地附件不存在，可能已被删除", "Local attachment not found; it may have been deleted"))
            val remote = row.remoteUrl?.takeIf { it.isNotBlank() }
            if (remote != null) {
                return@withContext resolveToFile(client, pendingResources, scope, remote, http, onProgress)
            }
            val localFile = pendingResources.fileFor(row)
            if (!localFile.isFile) throw IOException(AppI18n.t("本地附件文件已丢失", "Local attachment file is missing"))
            return@withContext localFile to row.mimeType
        }

        val url = resolveUrlOrNull(client, trimmed)
            ?: throw IOException(
                if (client == null && trimmed.startsWith("/")) {
                    AppI18n.t("本地模式无法访问云端资源", "Cloud resources cannot be accessed in local mode")
                } else {
                    AppI18n.t("无效的资源地址", "Invalid resource URL")
                },
            )
        val sameOrigin = client?.isSameOrigin(url) == true
        val cacheable = sameOrigin && url.encodedPath.startsWith("/api/")
        val key = sha256(url.toString())
        val cachedFile = File(dir, key)
        val mimeFile = File(dir, "$key.mime")
        if (cacheable && cachedFile.isFile && cachedFile.length() > 0L) {
            val mime = mimeFile.takeIf { it.isFile }?.readText()
                ?: sniff(cachedFile.inputStream().use { it.readNBytes(256) })
            return@withContext cachedFile to mime
        }

        sharedDir.mkdirs()
        val dlDest = File(sharedDir, "dl-$key")
        val downloaded = if (client != null) {
            client.downloadResourceToFile(url, dlDest, onProgress)
        } else {
            val okHttp = http ?: throw IOException(AppI18n.t("无法加载远程资源", "Unable to load remote resource"))
            downloadAnonymousToFile(okHttp, url, dlDest, onProgress)
        }
        val resolvedMime = resolveMimeType(downloaded.mimeType, downloaded.file)

        if (cacheable && downloaded.byteSize <= MAX_DOWNLOAD_DISK_CACHE_BYTES) {
            dir.mkdirs()
            val tmp = File(dir, "$key.tmp.${UUID.randomUUID()}")
            try {
                downloaded.file.copyTo(tmp, overwrite = true)
                if (cachedFile.exists()) cachedFile.delete()
                if (!tmp.renameTo(cachedFile)) {
                    tmp.copyTo(cachedFile, overwrite = true)
                    tmp.delete()
                }
                mimeFile.writeText(resolvedMime)
                downloaded.file.delete()
                return@withContext cachedFile to resolvedMime
            } catch (_: Throwable) {
                tmp.delete()
            }
        }
        downloaded.file to resolvedMime
    }

    fun prepareShareableFile(
        sourceFile: File,
        resourceId: String,
        filename: String,
        mimeType: String,
    ): File {
        val safeDirName = ResourceDocumentCodec.sanitizeFilename(resourceId).ifEmpty { "res" }
        val targetDir = File(sharedDir, safeDirName).apply { mkdirs() }
        val cleanName = ResourceDocumentCodec.ensureExtension(
            ResourceDocumentCodec.sanitizeFilename(filename).ifEmpty { safeDirName },
            mimeType,
        )
        val dest = File(targetDir, cleanName)
        sourceFile.copyTo(dest, overwrite = true)
        return dest
    }

    fun createCameraPhotoFile(): File {
        cameraDir.mkdirs()
        val cutoff = System.currentTimeMillis() - 60L * 60L * 1000L
        cameraDir.listFiles()?.forEach { file ->
            if (file.isFile && file.lastModified() < cutoff) file.delete()
        }
        return File(cameraDir, "photo-${System.currentTimeMillis()}.jpg")
    }

    fun clear() {
        dir.listFiles()?.forEach { it.deleteRecursively() }
        sharedDir.listFiles()?.forEach { it.deleteRecursively() }
        cameraDir.listFiles()?.forEach { it.deleteRecursively() }
        stagingDir.listFiles()?.forEach { it.deleteRecursively() }
    }

    private fun decodeDataUriToFile(dataUri: String): Pair<File, String> {
        val comma = dataUri.indexOf(',')
        if (comma < 0) throw IOException(AppI18n.t("无效的 data URI", "Invalid data URI"))
        val meta = dataUri.substring(5, comma)
        val payload = dataUri.substring(comma + 1)
        val mime = meta.substringBefore(';').trim().lowercase().ifEmpty { "image/png" }
        val bytes = if (meta.contains(";base64", ignoreCase = true)) {
            Base64.decode(payload, Base64.DEFAULT)
        } else {
            URLDecoder.decode(payload, "UTF-8").toByteArray(Charsets.UTF_8)
        }
        sharedDir.mkdirs()
        val ext = when {
            mime.contains("svg") -> ".svg"
            mime.contains("png") -> ".png"
            mime.contains("webp") -> ".webp"
            mime.contains("gif") -> ".gif"
            else -> ".jpg"
        }
        val dest = File(sharedDir, "data-${sha256(dataUri).take(16)}$ext")
        dest.writeBytes(bytes)
        return dest to mime
    }

    private fun sha256(value: String) =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }

    companion object {
        private const val MAX_INLINE_CACHE_BYTES = 20L * 1024 * 1024
        private const val MAX_DOWNLOAD_DISK_CACHE_BYTES = 50L * 1024 * 1024
        private const val STREAM_BUFFER_BYTES = 8192

        fun resolveUrlOrNull(client: ApiClient?, source: String): HttpUrl? {
            val trimmed = source.trim()
            return when {
                trimmed.startsWith("http://", ignoreCase = true) ||
                    trimmed.startsWith("https://", ignoreCase = true) -> trimmed.toHttpUrlOrNull()
                trimmed.startsWith("/") && client != null -> client.baseUrl.resolve(trimmed)
                else -> null
            }
        }

        internal fun downloadAnonymousToFile(
            http: OkHttpClient,
            url: HttpUrl,
            destination: File,
            onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
        ): ApiClient.DownloadedResource {
            destination.parentFile?.mkdirs()
            val tempFile = File(destination.parentFile, "${destination.name}.tmp.${UUID.randomUUID()}")
            val request = Request.Builder().url(url).get().header("Accept", "*/*").build()
            try {
                http.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException(
                            AppI18n.t(
                                "资源加载失败 (HTTP ${response.code})",
                                "Failed to load resource (HTTP ${response.code})",
                            ),
                        )
                    }
                    val body = response.body
                    val totalBytes = body.contentLength()
                    val mimeType = response.header("Content-Type")
                        ?.substringBefore(';')
                        ?.trim()
                        ?.lowercase()
                        ?.takeIf { it.isNotBlank() }
                        ?: "application/octet-stream"

                    var downloaded = 0L
                    val buffer = ByteArray(STREAM_BUFFER_BYTES)
                    body.byteStream().use { input ->
                        tempFile.outputStream().use { output ->
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                output.write(buffer, 0, read)
                                downloaded += read
                                onProgress(downloaded, totalBytes)
                            }
                        }
                    }
                    if (destination.exists()) destination.delete()
                    if (!tempFile.renameTo(destination)) {
                        tempFile.copyTo(destination, overwrite = true)
                        tempFile.delete()
                    }
                    return ApiClient.DownloadedResource(
                        file = destination,
                        mimeType = mimeType,
                        byteSize = downloaded,
                    )
                }
            } catch (t: Throwable) {
                tempFile.delete()
                throw t
            }
        }

        internal fun resolveMimeType(headerMime: String, file: File): String =
            if (headerMime == "application/octet-stream") {
                sniff(file.inputStream().use { it.readNBytes(256) })
            } else {
                headerMime
            }

        private fun sniff(bytes: ByteArray): String {
            fun starts(vararg b: Int) = bytes.size >= b.size && b.indices.all { bytes[it] == b[it].toByte() }
            val head = String(bytes.copyOf(minOf(bytes.size, 256))).trimStart().lowercase()
            return when {
                head.startsWith("<svg") || (head.startsWith("<?xml") && head.contains("<svg")) -> "image/svg+xml"
                head.startsWith("%pdf-") -> "application/pdf"
                starts(0x89, 0x50, 0x4E, 0x47) -> "image/png"
                starts(0xFF, 0xD8, 0xFF) -> "image/jpeg"
                starts(0x47, 0x49, 0x46, 0x38) -> "image/gif"
                bytes.size >= 12 && starts(0x52, 0x49, 0x46, 0x46) &&
                    String(bytes, 8, 4, Charsets.US_ASCII) == "WEBP" -> "image/webp"
                else -> "application/octet-stream"
            }
        }
    }
}
