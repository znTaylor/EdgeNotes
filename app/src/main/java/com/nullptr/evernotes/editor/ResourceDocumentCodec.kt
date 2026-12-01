package com.nullptr.evernotes.editor

import com.nullptr.evernotes.data.api.EdgeJson
import com.nullptr.evernotes.i18n.AppI18n
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.URLDecoder
import java.util.Locale

data class ResourceTarget(
    val kind: Kind,
    val href: String,
    val filename: String,
    val resourceId: String,
) {
    enum class Kind { Image, Attachment }
}

/**
 * Pure Kotlin helpers for resource IDs, attachment TipTap JSON/Markdown insertion,
 * and document-level rename/delete mutations matching upstream EdgeEver semantics.
 */
object ResourceDocumentCodec {
    private val RESOURCE_ID_REGEX = Regex("""/api/v1/resources/([^/?#]+)(?:/blob)?""")
    private val ATTACHMENT_PREFIX_REGEX = Regex("""^\s*(?:附件[：:]|Attachment:)\s*""", RegexOption.IGNORE_CASE)
    private val TRAILING_EXT_REGEX = Regex("""\.[A-Za-z0-9]{1,8}$""")

    fun extractResourceId(href: String): String? {
        val trimmed = href.trim()
        if (trimmed.isEmpty()) return null
        val raw = RESOURCE_ID_REGEX.find(trimmed)?.groupValues?.getOrNull(1) ?: return null
        if (raw.isBlank() || raw == "blob") return null
        return runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw).takeIf { it.isNotBlank() && it != "blob" }
    }

    fun normalizeResourceHref(href: String, resourceId: String): String =
        if (href.contains("/api/v1/resources/")) "/api/v1/resources/$resourceId/blob" else href

    fun parseTarget(json: String): ResourceTarget? {
        val obj = runCatching { EdgeJson.parseToJsonElement(json).jsonObject }.getOrNull() ?: return null
        val href = obj["href"]?.jsonPrimitive?.contentOrNull ?: return null
        val filename = obj["filename"]?.jsonPrimitive?.contentOrNull ?: return null
        val kind = when (obj["kind"]?.jsonPrimitive?.contentOrNull) {
            "image" -> ResourceTarget.Kind.Image
            "attachment" -> ResourceTarget.Kind.Attachment
            else -> return null
        }
        val explicitId = obj["resourceId"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() && it != "blob" }
        val id = extractResourceId(href) ?: explicitId ?: return null
        val cleanName = ATTACHMENT_PREFIX_REGEX.replace(filename, "").trim()
        val resolvedName = cleanName.ifEmpty { if (kind == ResourceTarget.Kind.Image) "image-$id" else id }
        return ResourceTarget(
            kind = kind,
            href = normalizeResourceHref(href, id),
            filename = resolvedName,
            resourceId = id,
        )
    }

    fun imageTargetFromPreview(source: String, alt: String): ResourceTarget? {
        val id = extractResourceId(source) ?: return null
        val cleanAlt = alt.trim().ifEmpty { "image-$id" }
        return ResourceTarget(
            kind = ResourceTarget.Kind.Image,
            href = "/api/v1/resources/$id/blob",
            filename = cleanAlt,
            resourceId = id,
        )
    }

    fun appendAttachmentToDoc(
        contentJson: String,
        url: String,
        filename: String,
        mimeType: String,
        byteSize: Long,
    ): String {
        val cleanName = sanitizeFilename(filename).ifEmpty { "attachment" }
        val existing = parseDocOrEmpty(contentJson)
        val existingNodes = existing["content"]?.let { it as? JsonArray }?.toList().orEmpty()
        val trimmedNodes = if (existingNodes.size == 1 && isEmptyParagraph(existingNodes[0])) {
            emptyList()
        } else {
            existingNodes
        }
        val attachmentParagraph = buildJsonObject {
            put("type", "paragraph")
            put(
                "content",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("type", "text")
                            put("text", AppI18n.t("附件：$cleanName", "Attachment: $cleanName"))
                            put(
                                "marks",
                                buildJsonArray {
                                    add(
                                        buildJsonObject {
                                            put("type", "link")
                                            put(
                                                "attrs",
                                                buildJsonObject {
                                                    put("href", url)
                                                    put("target", "_blank")
                                                    put("class", "edgeever-attachment-link")
                                                    put("attachmentFilename", cleanName)
                                                    put("attachmentMimeType", mimeType)
                                                    put("attachmentByteSize", byteSize)
                                                },
                                            )
                                        },
                                    )
                                },
                            )
                        },
                    )
                },
            )
        }
        val trailingParagraph = buildJsonObject { put("type", "paragraph") }
        val updated = buildJsonObject {
            for ((k, v) in existing) {
                if (k != "content") put(k, v)
            }
            put("type", "doc")
            put(
                "content",
                buildJsonArray {
                    trimmedNodes.forEach { add(it) }
                    add(attachmentParagraph)
                    add(trailingParagraph)
                },
            )
        }
        return EdgeJson.encodeToString(JsonObject.serializer(), updated)
    }

    fun appendAttachmentToMarkdown(markdown: String, url: String, filename: String): String {
        val cleanName = sanitizeFilename(filename).ifEmpty { "attachment" }
        val escaped = escapeMarkdownLabel(cleanName)
        val label = AppI18n.t("附件：$escaped", "Attachment: $escaped")
        val line = "[$label]($url)"
        return if (markdown.isBlank()) line else "${markdown.trimEnd()}\n\n$line"
    }

    fun renameResourceInDoc(
        contentJson: String,
        markdown: String,
        target: ResourceTarget,
        newFilename: String,
    ): Pair<String, String> {
        val cleanName = sanitizeFilename(newFilename).ifEmpty { target.filename }
        val updatedJson = runCatching {
            val doc = parseDocOrEmpty(contentJson)
            val next = transformRename(doc, target, cleanName) as JsonObject
            EdgeJson.encodeToString(JsonObject.serializer(), next)
        }.getOrDefault(contentJson)

        val updatedMarkdown = renameInMarkdown(markdown, target, cleanName)
        return updatedJson to updatedMarkdown
    }

    fun deleteResourceFromDoc(
        contentJson: String,
        markdown: String,
        target: ResourceTarget,
    ): Pair<String, String> {
        val updatedJson = runCatching {
            val doc = parseDocOrEmpty(contentJson)
            val transformed = transformDelete(doc, target) as? JsonObject
            val content = (transformed?.get("content") as? JsonArray)?.toList().orEmpty()
            val normalized = buildJsonObject {
                transformed?.forEach { (k, v) -> if (k != "content") put(k, v) }
                put("type", "doc")
                put(
                    "content",
                    if (content.isNotEmpty()) JsonArray(content)
                    else buildJsonArray { add(buildJsonObject { put("type", "paragraph") }) },
                )
            }
            EdgeJson.encodeToString(JsonObject.serializer(), normalized)
        }.getOrDefault(contentJson)

        val updatedMarkdown = deleteFromMarkdown(markdown, target)
        return updatedJson to updatedMarkdown
    }

    fun sanitizeFilename(filename: String): String = filename
        .trim()
        .replace('/', '-')
        .replace('\\', '-')
        .replace(Regex("""[\u0000-\u001f\u007f]"""), "")
        .take(160)

    fun inferMimeType(filename: String, headerMime: String? = null): String {
        val normalized = headerMime?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (normalized.isNotEmpty() &&
            normalized != "application/octet-stream" &&
            normalized != "binary/octet-stream"
        ) {
            return normalized
        }
        val ext = filename.substringAfterLast('.', "").trim().lowercase(Locale.ROOT)
        return MIME_BY_EXT[ext] ?: "application/octet-stream"
    }

    fun ensureExtension(filename: String, mimeType: String): String {
        val safe = sanitizeFilename(filename).ifEmpty { "attachment" }
        if (TRAILING_EXT_REGEX.containsMatchIn(safe)) return safe
        val cleanMime = mimeType.substringBefore(';').trim().lowercase(Locale.ROOT)
        val ext = EXT_BY_MIME[cleanMime].orEmpty()
        return "$safe$ext"
    }

    fun isPdf(filename: String, mimeType: String?): Boolean {
        val cleanMime = mimeType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return cleanMime == "application/pdf" || filename.trim().lowercase(Locale.ROOT).endsWith(".pdf")
    }

    fun formatByteSize(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
        val gb = mb / 1024.0
        return String.format(Locale.US, "%.2f GB", gb)
    }

    private fun parseDocOrEmpty(raw: String): JsonObject {
        val el = runCatching { EdgeJson.parseToJsonElement(raw).jsonObject }.getOrNull()
        if (el != null && el["type"]?.jsonPrimitive?.contentOrNull == "doc") return el
        return buildJsonObject {
            put("type", "doc")
            put("content", buildJsonArray { add(buildJsonObject { put("type", "paragraph") }) })
        }
    }

    private fun isEmptyParagraph(el: JsonElement): Boolean {
        val obj = el as? JsonObject ?: return false
        if (obj["type"]?.jsonPrimitive?.contentOrNull != "paragraph") return false
        val content = obj["content"] as? JsonArray ?: return true
        return content.isEmpty()
    }

    private fun transformRename(el: JsonElement, target: ResourceTarget, newName: String): JsonElement {
        return when (el) {
            is JsonArray -> JsonArray(el.map { transformRename(it, target, newName) })
            is JsonObject -> {
                val type = el["type"]?.jsonPrimitive?.contentOrNull
                if (target.kind == ResourceTarget.Kind.Image && type == "image") {
                    val attrs = el["attrs"] as? JsonObject
                    val src = attrs?.get("src")?.jsonPrimitive?.contentOrNull.orEmpty()
                    if (matchesTarget(src, target)) {
                        val nextAttrs = buildJsonObject {
                            attrs?.forEach { (k, v) -> put(k, v) }
                            put("alt", newName)
                            put("title", newName)
                        }
                        return buildJsonObject {
                            el.forEach { (k, v) -> put(k, if (k == "attrs") nextAttrs else v) }
                        }
                    }
                }
                if (target.kind == ResourceTarget.Kind.Attachment && type == "text") {
                    val marks = el["marks"] as? JsonArray
                    if (marks != null && marks.any { isMatchingLinkMark(it, target) }) {
                        val oldText = el["text"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        val matchedPrefix = ATTACHMENT_PREFIX_REGEX.find(oldText)?.value
                        val prefix = when {
                            matchedPrefix?.trimStart()?.startsWith("Attachment:", ignoreCase = true) == true -> "Attachment: "
                            matchedPrefix != null -> matchedPrefix.trimStart()
                            else -> AppI18n.t("附件：", "Attachment: ")
                        }
                        val nextMarks = JsonArray(
                            marks.map { mark ->
                                if (!isMatchingLinkMark(mark, target)) return@map mark
                                val markObj = mark.jsonObject
                                val attrs = markObj["attrs"] as? JsonObject
                                val nextAttrs = buildJsonObject {
                                    attrs?.forEach { (k, v) -> put(k, v) }
                                    put("attachmentFilename", newName)
                                }
                                buildJsonObject {
                                    markObj.forEach { (k, v) -> put(k, if (k == "attrs") nextAttrs else v) }
                                }
                            },
                        )
                        return buildJsonObject {
                            el.forEach { (k, v) ->
                                when (k) {
                                    "text" -> put("text", "$prefix$newName")
                                    "marks" -> put("marks", nextMarks)
                                    else -> put(k, v)
                                }
                            }
                        }
                    }
                }
                if (target.kind == ResourceTarget.Kind.Attachment &&
                    (type == "fileAttachment" || type == "pdfAttachment")
                ) {
                    val attrs = el["attrs"] as? JsonObject
                    val url = attrs?.get("url")?.jsonPrimitive?.contentOrNull.orEmpty()
                    if (matchesTarget(url, target)) {
                        val nextAttrs = buildJsonObject {
                            attrs?.forEach { (k, v) -> put(k, v) }
                            put("filename", newName)
                            put("label", AppI18n.t("附件：$newName", "Attachment: $newName"))
                        }
                        return buildJsonObject {
                            el.forEach { (k, v) -> put(k, if (k == "attrs") nextAttrs else v) }
                        }
                    }
                }
                buildJsonObject {
                    el.forEach { (k, v) ->
                        put(k, if (k == "content") transformRename(v, target, newName) else v)
                    }
                }
            }
            else -> el
        }
    }

    private fun transformDelete(el: JsonElement, target: ResourceTarget): JsonElement? {
        return when (el) {
            is JsonArray -> JsonArray(el.mapNotNull { transformDelete(it, target) })
            is JsonObject -> {
                val type = el["type"]?.jsonPrimitive?.contentOrNull
                if (target.kind == ResourceTarget.Kind.Image && type == "image") {
                    val src = (el["attrs"] as? JsonObject)?.get("src")?.jsonPrimitive?.contentOrNull.orEmpty()
                    if (matchesTarget(src, target)) return null
                }
                if (target.kind == ResourceTarget.Kind.Attachment && type == "text") {
                    val marks = el["marks"] as? JsonArray
                    if (marks != null && marks.any { isMatchingLinkMark(it, target) }) return null
                }
                if (target.kind == ResourceTarget.Kind.Attachment &&
                    (type == "fileAttachment" || type == "pdfAttachment")
                ) {
                    val url = (el["attrs"] as? JsonObject)?.get("url")?.jsonPrimitive?.contentOrNull.orEmpty()
                    if (matchesTarget(url, target)) return null
                }

                val oldContent = el["content"] as? JsonArray
                if (oldContent != null) {
                    val nextChildren = oldContent.mapNotNull { transformDelete(it, target) }
                    val contentChanged = nextChildren.size != oldContent.size
                    if (type == "imageGallery") {
                        if (nextChildren.isEmpty()) return null
                        if (nextChildren.size == 1 && contentChanged) return nextChildren[0]
                    }
                    if (type == "paragraph" && contentChanged) {
                        if (nextChildren.isEmpty()) return null
                        val remaining = nextChildren.joinToString("") { child ->
                            (child as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull.orEmpty()
                        }.trim()
                        if (remaining.isEmpty() || remaining.matches(Regex("""^(?:附件[：:]?|Attachment:?)$""", RegexOption.IGNORE_CASE))) {
                            return null
                        }
                    }
                    return buildJsonObject {
                        el.forEach { (k, v) ->
                            put(k, if (k == "content") JsonArray(nextChildren) else v)
                        }
                    }
                }
                el
            }
            else -> el
        }
    }

    private fun isMatchingLinkMark(mark: JsonElement, target: ResourceTarget): Boolean {
        val obj = mark as? JsonObject ?: return false
        if (obj["type"]?.jsonPrimitive?.contentOrNull != "link") return false
        val href = (obj["attrs"] as? JsonObject)?.get("href")?.jsonPrimitive?.contentOrNull.orEmpty()
        return matchesTarget(href, target)
    }

    private fun matchesTarget(href: String, target: ResourceTarget): Boolean {
        if (href.isBlank()) return false
        val id = extractResourceId(href)
        if (id != null && id == target.resourceId) return true
        return href == target.href
    }

    private fun renameInMarkdown(markdown: String, target: ResourceTarget, newName: String): String {
        if (markdown.isEmpty()) return markdown
        val escapedName = escapeMarkdownLabel(newName)
        val escapedId = Regex.escape(target.resourceId)
        val pattern = if (target.kind == ResourceTarget.Kind.Image) {
            Regex("""!\[[^\]]*\]\(([^)]*/api/v1/resources/$escapedId(?:/blob)?[^)]*)\)""")
        } else {
            Regex("""(?<!!)\[([^\]]*)\]\(([^)]*/api/v1/resources/$escapedId(?:/blob)?[^)]*)\)""")
        }
        return pattern.replace(markdown) { match ->
            if (target.kind == ResourceTarget.Kind.Image) {
                "![$escapedName](${match.groupValues[1]})"
            } else {
                val oldLabel = match.groupValues[1]
                val matchedPrefix = ATTACHMENT_PREFIX_REGEX.find(oldLabel)?.value
                val prefix = when {
                    matchedPrefix?.trimStart()?.startsWith("Attachment:", ignoreCase = true) == true -> "Attachment: "
                    matchedPrefix != null -> matchedPrefix.trimStart()
                    else -> AppI18n.t("附件：", "Attachment: ")
                }
                "[$prefix$escapedName](${match.groupValues[2]})"
            }
        }
    }

    private fun deleteFromMarkdown(markdown: String, target: ResourceTarget): String {
        if (markdown.isEmpty()) return markdown
        val escapedId = Regex.escape(target.resourceId)
        val pattern = if (target.kind == ResourceTarget.Kind.Image) {
            Regex("""!\[[^\]]*\]\([^)]*/api/v1/resources/$escapedId(?:/blob)?[^)]*\)""")
        } else {
            Regex("""(?<!!)\[[^\]]*\]\([^)]*/api/v1/resources/$escapedId(?:/blob)?[^)]*\)""")
        }
        return pattern.replace(markdown, "")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
    }

    private fun escapeMarkdownLabel(label: String): String =
        label.replace("[", "\\[").replace("]", "\\]")

    private val MIME_BY_EXT = mapOf(
        "apk" to "application/vnd.android.package-archive",
        "avif" to "image/avif",
        "bmp" to "image/bmp",
        "csv" to "text/csv",
        "doc" to "application/msword",
        "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "epub" to "application/epub+zip",
        "gif" to "image/gif",
        "gz" to "application/gzip",
        "heic" to "image/heic",
        "heif" to "image/heif",
        "html" to "text/html",
        "jpeg" to "image/jpeg",
        "jpg" to "image/jpeg",
        "json" to "application/json",
        "log" to "text/plain",
        "m4a" to "audio/mp4",
        "md" to "text/markdown",
        "mkv" to "video/x-matroska",
        "mov" to "video/quicktime",
        "mp3" to "audio/mpeg",
        "mp4" to "video/mp4",
        "ogg" to "audio/ogg",
        "pdf" to "application/pdf",
        "png" to "image/png",
        "ppt" to "application/vnd.ms-powerpoint",
        "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "rar" to "application/vnd.rar",
        "svg" to "image/svg+xml",
        "tar" to "application/x-tar",
        "txt" to "text/plain",
        "wav" to "audio/wav",
        "webm" to "video/webm",
        "webp" to "image/webp",
        "xls" to "application/vnd.ms-excel",
        "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "xml" to "application/xml",
        "yaml" to "application/yaml",
        "yml" to "application/yaml",
        "zip" to "application/zip",
        "7z" to "application/x-7z-compressed",
    )

    private val EXT_BY_MIME = mapOf(
        "application/epub+zip" to ".epub",
        "application/gzip" to ".gz",
        "application/json" to ".json",
        "application/msword" to ".doc",
        "application/pdf" to ".pdf",
        "application/vnd.android.package-archive" to ".apk",
        "application/vnd.ms-excel" to ".xls",
        "application/vnd.ms-powerpoint" to ".ppt",
        "application/vnd.openxmlformats-officedocument.presentationml.presentation" to ".pptx",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" to ".xlsx",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document" to ".docx",
        "application/zip" to ".zip",
        "audio/mpeg" to ".mp3",
        "audio/mp4" to ".m4a",
        "image/avif" to ".avif",
        "image/bmp" to ".bmp",
        "image/gif" to ".gif",
        "image/jpeg" to ".jpg",
        "image/png" to ".png",
        "image/svg+xml" to ".svg",
        "image/webp" to ".webp",
        "text/csv" to ".csv",
        "text/html" to ".html",
        "text/markdown" to ".md",
        "text/plain" to ".txt",
        "video/mp4" to ".mp4",
        "video/webm" to ".webm",
    )
}
