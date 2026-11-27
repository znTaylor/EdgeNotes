package com.nullptr.evernotes.editor

import android.content.Context
import android.util.Log
import android.webkit.WebResourceResponse
import com.nullptr.evernotes.data.api.ApiClient
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest

/**
 * Loads images referenced by notes for the editor WebView.
 * Instance resources (`/api/v1/resources/<id>/blob`) need the session token and are
 * immutable, so they are cached on disk. Other remote images are fetched without credentials.
 */
class ResourceCache(context: Context) {
    private val dir = File(context.cacheDir, "resources").apply { mkdirs() }

    /** Runs on a WebView IO thread; blocking network is expected here. */
    fun load(client: ApiClient, http: OkHttpClient, source: String): WebResourceResponse? {
        val url = resolve(client, source) ?: return null
        val sameOrigin = client.isSameOrigin(url)
        val cacheable = sameOrigin && url.encodedPath.startsWith("/api/")
        val key = sha256(url.toString())
        val file = File(dir, key)
        val mimeFile = File(dir, "$key.mime")

        if (cacheable && file.isFile) {
            val mime = mimeFile.takeIf { it.isFile }?.readText() ?: sniff(file.inputStream().use { it.readNBytes(32) })
            return WebResourceResponse(mime, null, file.inputStream())
        }
        return try {
            http.newCall(client.resourceRequest(url)).execute().use { response ->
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

    fun clear() {
        dir.listFiles()?.forEach { it.delete() }
    }

    private fun resolve(client: ApiClient, source: String): HttpUrl? {
        val trimmed = source.trim()
        return when {
            trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed.toHttpUrlOrNull()
            trimmed.startsWith("/") -> client.baseUrl.resolve(trimmed)
            else -> null
        }
    }

    private fun sha256(value: String) =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun sniff(bytes: ByteArray): String {
        fun starts(vararg b: Int) = bytes.size >= b.size && b.indices.all { bytes[it] == b[it].toByte() }
        val head = String(bytes.copyOf(minOf(bytes.size, 256))).trimStart().lowercase()
        return when {
            head.startsWith("<svg") || (head.startsWith("<?xml") && head.contains("<svg")) -> "image/svg+xml"
            starts(0x89, 0x50, 0x4E, 0x47) -> "image/png"
            starts(0xFF, 0xD8, 0xFF) -> "image/jpeg"
            starts(0x47, 0x49, 0x46, 0x38) -> "image/gif"
            bytes.size >= 12 && starts(0x52, 0x49, 0x46, 0x46) &&
                String(bytes, 8, 4, Charsets.US_ASCII) == "WEBP" -> "image/webp"
            else -> "application/octet-stream"
        }
    }
}
