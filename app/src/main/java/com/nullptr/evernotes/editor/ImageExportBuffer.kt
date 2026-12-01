package com.nullptr.evernotes.editor

import com.nullptr.evernotes.i18n.AppI18n
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.util.Base64

/**
 * Reassembles chunked Base64 note image exports emitted by `window.EdgeEverEditor.exportImage`.
 * Uses `java.util.Base64` so it works identically in Android runtime and JVM unit tests.
 */
class ImageExportBuffer {
    sealed class Result {
        data class Complete(
            val bytes: ByteArray,
            val filename: String,
            val mimeType: String,
            val width: Int,
            val height: Int,
            val totalImages: Int,
            val failedImages: Int,
            val fontFallback: Boolean,
        ) : Result()

        data class Error(val message: String) : Result()
    }

    private var activeRequestId: String? = null
    private val chunks = mutableListOf<String>()

    fun start(requestId: String) {
        activeRequestId = requestId
        chunks.clear()
    }

    fun cancel(requestId: String? = null) {
        if (requestId == null || activeRequestId == requestId) {
            activeRequestId = null
            chunks.clear()
        }
    }

    fun consume(type: String, payload: JsonObject): Result? {
        val reqId = payload["requestId"]?.jsonPrimitive?.contentOrNull
        if (activeRequestId == null || (reqId != null && reqId != activeRequestId)) {
            return null
        }

        if (type == "imageExportChunk") {
            payload["chunk"]?.jsonPrimitive?.contentOrNull?.let { chunks += it }
            return null
        }

        val joined = chunks.joinToString("")
        activeRequestId = null
        chunks.clear()

        if (type == "imageExportError") {
            val msg = payload["message"]?.jsonPrimitive?.contentOrNull
                ?.takeIf { it.isNotBlank() } ?: AppI18n.t("生成长图失败", "Failed to generate long image")
            return Result.Error(msg)
        }

        if (type != "imageExportComplete") return null

        val filename = payload["filename"]?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.isNotBlank() } ?: "edgenote.png"
        val mimeType = payload["mimeType"]?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.isNotBlank() }
            ?: if (filename.endsWith(".jpg", true) || filename.endsWith(".jpeg", true)) "image/jpeg" else "image/png"

        val bytes = runCatching {
            val clean = joined.trim()
            if (clean.isEmpty()) ByteArray(0) else Base64.getDecoder().decode(clean)
        }.getOrElse {
            return Result.Error(AppI18n.t("导出的图片数据无效", "Exported image data is invalid"))
        }
        if (bytes.isEmpty()) {
            return Result.Error(AppI18n.t("导出的图片数据为空", "Exported image data is empty"))
        }

        return Result.Complete(
            bytes = bytes,
            filename = filename,
            mimeType = mimeType,
            width = payload["width"]?.jsonPrimitive?.intOrNull ?: 0,
            height = payload["height"]?.jsonPrimitive?.intOrNull ?: 0,
            totalImages = payload["totalImages"]?.jsonPrimitive?.intOrNull ?: 0,
            failedImages = payload["failedImages"]?.jsonPrimitive?.intOrNull ?: 0,
            fontFallback = payload["fontFallback"]?.jsonPrimitive?.booleanOrNull ?: false,
        )
    }
}
