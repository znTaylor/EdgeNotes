package com.nullptr.evernotes.data.share

import com.nullptr.evernotes.data.api.await
import com.nullptr.evernotes.data.sync.EdgeTime
import com.nullptr.evernotes.i18n.AppI18n
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.net.URI
import java.nio.charset.Charset

data class WebClipDraft(
    val title: String,
    val contentMarkdown: String,
    val tags: List<String>,
    val isFallback: Boolean = false,
)

data class RenderedWebPage(
    val title: String,
    val contentHtml: String,
    val finalUrl: String,
)

/**
 * Fetches and converts shared web pages (and WeChat article HTML) to clean Markdown notes,
 * matching upstream EdgeEver's WebClipper.swift format and Chinese metadata labels.
 */
object WebClipper {
    private const val MAX_HTML_BYTES = 4 * 1024 * 1024
    private val URL_REGEX = Regex("""https?://[^\s<>"'）)\]]+""", RegexOption.IGNORE_CASE)
    private val TRAILING_PUNCT = charArrayOf('.', ',', ';', ':', '!', '?', '。', '，', '；', '：', '！', '？', '"', '\'')
    private val NOISY_BLOCK_REGEX = Regex(
        """<(script|style|noscript|template|iframe|svg|canvas|nav|aside)\b[^>]*>[\s\S]*?</\1\s*>""",
        RegexOption.IGNORE_CASE,
    )
    private val COMMENT_REGEX = Regex("""<!--[\s\S]*?-->""")
    private val PRE_CODE_REGEX = Regex("""<pre\b[^>]*>([\s\S]*?)</pre\s*>""", RegexOption.IGNORE_CASE)
    private val IMG_REGEX = Regex("""<img\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val ANCHOR_REGEX = Regex("""<a\b[^>]*>([\s\S]*?)</a\s*>""", RegexOption.IGNORE_CASE)
    private val HEADING_OPEN_REGEX = Regex("""<h([1-6])\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val META_TAG_REGEX = Regex("""<meta\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val TITLE_TAG_REGEX = Regex("""<title\b[^>]*>([\s\S]*?)</title\s*>""", RegexOption.IGNORE_CASE)
    private val CHARSET_META_REGEX = Regex("""<meta\b[^>]*charset\s*=\s*["']?([a-zA-Z0-9._-]+)""", RegexOption.IGNORE_CASE)
    private val ENTITY_REGEX = Regex("""&(#x?[0-9a-f]+|[a-z][a-z0-9]+);?""", RegexOption.IGNORE_CASE)
    private val ESCAPE_BRACKETS_REGEX = Regex("""([\[\]])""")
    private val MULTI_NL_REGEX = Regex("""\n{3,}""")

    private val NAMED_ENTITIES = mapOf(
        "amp" to "&",
        "apos" to "'",
        "gt" to ">",
        "hellip" to "…",
        "ldquo" to "“",
        "lsquo" to "‘",
        "lt" to "<",
        "middot" to "·",
        "nbsp" to " ",
        "ndash" to "–",
        "mdash" to "—",
        "quot" to "\"",
        "rdquo" to "”",
        "rsquo" to "’",
    )

    private val BLOCK_SUBSTITUTIONS = listOf(
        Regex("""</h[1-6]\s*>""", RegexOption.IGNORE_CASE) to "\n\n",
        Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE) to "\n",
        Regex("""<hr\b[^>]*>""", RegexOption.IGNORE_CASE) to "\n\n---\n\n",
        Regex("""<li\b[^>]*>""", RegexOption.IGNORE_CASE) to "\n- ",
        Regex("""</li\s*>""", RegexOption.IGNORE_CASE) to "\n",
        Regex("""<(strong|b)\b[^>]*>""", RegexOption.IGNORE_CASE) to "**",
        Regex("""</(strong|b)\s*>""", RegexOption.IGNORE_CASE) to "**",
        Regex("""<(em|i)\b[^>]*>""", RegexOption.IGNORE_CASE) to "*",
        Regex("""</(em|i)\s*>""", RegexOption.IGNORE_CASE) to "*",
        Regex("""<code\b[^>]*>""", RegexOption.IGNORE_CASE) to "`",
        Regex("""</code\s*>""", RegexOption.IGNORE_CASE) to "`",
        Regex("""</?blockquote\b[^>]*>""", RegexOption.IGNORE_CASE) to "\n\n> ",
        Regex("""</?(article|aside|div|figure|figcaption|footer|header|main|p|section|table|tbody|td|th|thead|tr)\b[^>]*>""", RegexOption.IGNORE_CASE) to "\n\n",
        Regex("""</?[a-z][a-z0-9-]*\b[^>]*>""", RegexOption.IGNORE_CASE) to "",
    )

    val WECHAT_CAPTURE_JS: String
        get() {
            val notFoundMsg = AppI18n.t(
                "页面加载完成，但没有找到可剪藏的正文。",
                "Page loaded, but no clippable article body was found.",
            )
            return """
                (function(){
                  var attempts=0, completed=false;
                  function send(value){
                    if(completed)return;
                    completed=true;
                    if(window.edgeNotesClip && typeof window.edgeNotesClip.postResult === "function"){
                      window.edgeNotesClip.postResult(JSON.stringify(value));
                    }
                  }
                  function text(selector){ var el=document.querySelector(selector); return el&&el.textContent?el.textContent.trim():""; }
                  function capture(){
                    var content=document.getElementById("js_content")||document.querySelector("article")||document.querySelector("main");
                    if(content && content.textContent && content.textContent.trim()){
                      var meta=document.querySelector('meta[property="og:title"],meta[name="twitter:title"]');
                      send({status:"captured",title:(meta&&meta.getAttribute("content"))||text("#activity-name")||text(".rich_media_title")||document.title||"",contentHtml:content.innerHTML,finalUrl:location.href});
                      return;
                    }
                    var err=text(".weui-msg__title")||text(".weui-msg__desc");
                    if(err){ send({status:"failed",message:err}); return; }
                    attempts++;
                    if(attempts>=50){ send({status:"failed",message:"$notFoundMsg"}); return; }
                    setTimeout(capture,250);
                  }
                  capture();
                })();
            """.trimIndent()
        }

    fun extractWebUrl(vararg candidates: String?): String? {
        for (candidate in candidates) {
            if (candidate.isNullOrBlank()) continue
            for (match in URL_REGEX.findAll(candidate)) {
                val cleaned = match.value.trimEnd(*TRAILING_PUNCT)
                val uri = runCatching { URI(cleaned) }.getOrNull() ?: continue
                val scheme = uri.scheme?.lowercase()
                if ((scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()) {
                    return cleaned
                }
            }
        }
        return null
    }

    fun shouldAutoClipUrl(text: String?, webUrl: String?): Boolean {
        if (webUrl.isNullOrBlank()) return false
        val stripped = text.orEmpty().replace(webUrl, "").trim()
        return stripped.length <= 200
    }

    fun isWeChatArticle(url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        return uri.scheme?.lowercase() == "https" &&
            uri.host?.lowercase() == "mp.weixin.qq.com" &&
            (uri.path ?: "").startsWith("/s")
    }

    fun defaultTags(sourceUrl: String): List<String> =
        if (isWeChatArticle(sourceUrl)) listOf("web-clip", "wechat") else listOf("web-clip")

    suspend fun fetchAndClip(
        sourceUrl: String,
        http: OkHttpClient,
        capturedAt: String = EdgeTime.now(),
    ): WebClipDraft = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(sourceUrl)
            .get()
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/125.0.0.0 Mobile Safari/537.36",
            )
            .build()
        try {
            val response = http.newCall(request).await()
            response.use { res ->
                if (!res.isSuccessful) {
                    return@withContext fallback(sourceUrl, capturedAt)
                }
                val contentType = res.header("Content-Type").orEmpty()
                if (contentType.isNotBlank() &&
                    !contentType.contains("html", ignoreCase = true) &&
                    !contentType.contains("xml", ignoreCase = true) &&
                    !contentType.contains("text/plain", ignoreCase = true)
                ) {
                    return@withContext fallback(sourceUrl, capturedAt)
                }
                val bytes = readBoundedBytes(res.body.byteStream(), MAX_HTML_BYTES)
                val headerCharset = Regex("""charset=([a-zA-Z0-9._-]+)""", RegexOption.IGNORE_CASE)
                    .find(contentType)?.groupValues?.getOrNull(1)
                val asciiHead = String(bytes, 0, minOf(bytes.size, 4096), Charsets.ISO_8859_1)
                val metaCharset = CHARSET_META_REGEX.find(asciiHead)?.groupValues?.getOrNull(1)
                val charset = runCatching {
                    Charset.forName(headerCharset ?: metaCharset ?: "UTF-8")
                }.getOrDefault(Charsets.UTF_8)
                val html = String(bytes, charset)
                val finalUrl = res.request.url.toString()
                clipFromHtml(sourceUrl, html, finalUrl, capturedAt)
            }
        } catch (_: Throwable) {
            fallback(sourceUrl, capturedAt)
        }
    }

    fun clipFromHtml(
        sourceUrl: String,
        html: String,
        finalUrl: String = sourceUrl,
        capturedAt: String = EdgeTime.now(),
    ): WebClipDraft {
        val title = extractTitle(html) ?: hostnameTitle(sourceUrl)
        val bodyHtml = extractMainHtml(html)
        return buildRendered(
            sourceUrl = sourceUrl,
            page = RenderedWebPage(title = title, contentHtml = bodyHtml, finalUrl = finalUrl),
            capturedAt = capturedAt,
        )
    }

    fun buildRendered(
        sourceUrl: String,
        page: RenderedWebPage,
        capturedAt: String = EdgeTime.now(),
    ): WebClipDraft {
        val title = normalizedText(page.title).ifBlank { hostnameTitle(sourceUrl) }
        val baseUrl = page.finalUrl.takeIf { it.isNotBlank() } ?: sourceUrl
        val markdown = htmlToMarkdown(page.contentHtml, baseUrl)
        if (markdown.isBlank()) {
            return fallback(sourceUrl, capturedAt).copy(title = title)
        }
        val sourceLink = "[${escapeMarkdown(sourceUrl)}]($sourceUrl)"
        return WebClipDraft(
            title = title,
            contentMarkdown = listOf(
                AppI18n.t("来源：$sourceLink", "Source: $sourceLink"),
                AppI18n.t("剪藏时间：$capturedAt", "Clipped at: $capturedAt"),
                "---",
                markdown,
            ).joinToString("\n\n"),
            tags = defaultTags(sourceUrl),
            isFallback = false,
        )
    }

    fun fallback(
        sourceUrl: String,
        capturedAt: String = EdgeTime.now(),
    ): WebClipDraft {
        val sourceLink = "[${escapeMarkdown(sourceUrl)}]($sourceUrl)"
        return WebClipDraft(
            title = hostnameTitle(sourceUrl),
            contentMarkdown = listOf(
                AppI18n.t("来源：$sourceLink", "Source: $sourceLink"),
                AppI18n.t("剪藏时间：$capturedAt", "Clipped at: $capturedAt"),
                AppI18n.t(
                    "正文暂时无法抓取，来源链接已保留，可稍后重试。",
                    "Unable to capture page content right now. The source link has been saved so you can retry later.",
                ),
            ).joinToString("\n\n"),
            tags = defaultTags(sourceUrl),
            isFallback = true,
        )
    }

    fun htmlToMarkdown(html: String, baseUrl: String, imageAlt: String = AppI18n.t("图片", "Image")): String {
        if (html.isBlank()) return ""
        var value = COMMENT_REGEX.replace(html, "")
        value = NOISY_BLOCK_REGEX.replace(value, "")
        value = PRE_CODE_REGEX.replace(value) { match ->
            val inner = stripTags(match.groupValues[1])
            val decoded = decodeEntities(inner).trim('\r', '\n')
            if (decoded.isBlank()) "" else "\n\n```\n$decoded\n```\n\n"
        }
        value = IMG_REGEX.replace(value) { match ->
            val tag = match.value
            val source = attribute(tag, "data-src").ifBlank {
                attribute(tag, "data-original").ifBlank { attribute(tag, "src") }
            }
            val resolved = if (source.isBlank() || source.startsWith("data:", ignoreCase = true)) {
                null
            } else {
                resolveUrl(source, baseUrl)
            }
            if (resolved == null) {
                ""
            } else {
                val alt = normalizedText(attribute(tag, "alt")).ifBlank { imageAlt }
                "\n\n![${escapeMarkdown(alt)}]($resolved)\n\n"
            }
        }
        value = ANCHOR_REGEX.replace(value) { match ->
            val full = match.value
            val href = attribute(full, "href")
            val label = normalizedText(stripTags(match.groupValues[1]))
            val resolved = if (href.isBlank() || href.startsWith("javascript:", ignoreCase = true)) {
                null
            } else {
                resolveUrl(href, baseUrl)
            }
            if (resolved == null) {
                label
            } else {
                "[${escapeMarkdown(label.ifBlank { resolved })}]($resolved)"
            }
        }
        value = HEADING_OPEN_REGEX.replace(value) { match ->
            val level = match.groupValues[1].toIntOrNull()?.coerceIn(1, 6) ?: 1
            "\n\n${"#".repeat(level)} "
        }
        for ((regex, replacement) in BLOCK_SUBSTITUTIONS) {
            value = regex.replace(value, replacement)
        }
        val decoded = decodeEntities(value)
            .replace("\r", "")
            .replace(Regex("""[ \t]+\n"""), "\n")
            .replace(Regex("""\n[ \t]+"""), "\n")
            .replace(Regex("""[ \t]{2,}"""), " ")
        return MULTI_NL_REGEX.replace(decoded, "\n\n").trim()
    }

    private fun extractMainHtml(html: String): String {
        extractBalancedTagInner(html, "div", requiredAttrPattern = Regex("""\bid\s*=\s*["']js_content["']""", RegexOption.IGNORE_CASE))
            ?.takeIf { it.isNotBlank() }?.let { return it }
        extractBalancedTagInner(html, "article")?.takeIf { it.isNotBlank() }?.let { return it }
        extractBalancedTagInner(html, "main")?.takeIf { it.isNotBlank() }?.let { return it }
        extractBalancedTagInner(html, "body")?.takeIf { it.isNotBlank() }?.let { return it }
        return html
    }

    private fun extractBalancedTagInner(
        html: String,
        tagName: String,
        requiredAttrPattern: Regex? = null,
    ): String? {
        val openPattern = Regex("""<$tagName\b([^>]*)>""", RegexOption.IGNORE_CASE)
        val openMatch = if (requiredAttrPattern == null) {
            openPattern.find(html)
        } else {
            openPattern.findAll(html).firstOrNull { requiredAttrPattern.containsMatchIn(it.groupValues[1]) }
        } ?: return null

        val contentStart = openMatch.range.last + 1
        val tagToken = Regex("""<(/?)$tagName\b[^>]*>""", RegexOption.IGNORE_CASE)
        var depth = 1
        for (match in tagToken.findAll(html, startIndex = contentStart)) {
            if (match.groupValues[1].isEmpty()) {
                depth += 1
            } else {
                depth -= 1
                if (depth == 0) {
                    return html.substring(contentStart, match.range.first)
                }
            }
        }
        return html.substring(contentStart)
    }

    private fun extractTitle(html: String): String? {
        val metas = META_TAG_REGEX.findAll(html).map { it.value }.toList()
        for (key in listOf("og:title", "twitter:title")) {
            val tag = metas.firstOrNull {
                val prop = attribute(it, "property").ifBlank { attribute(it, "name") }
                prop.equals(key, ignoreCase = true)
            }
            if (tag != null) {
                val value = normalizedText(attribute(tag, "content"))
                if (value.isNotEmpty()) return value
            }
        }
        val titleRaw = TITLE_TAG_REGEX.find(html)?.groupValues?.getOrNull(1) ?: return null
        return normalizedText(stripTags(titleRaw)).ifEmpty { null }
    }

    private fun hostnameTitle(url: String): String =
        runCatching { URI(url).host?.takeIf { it.isNotBlank() } }.getOrNull() ?: AppI18n.t("网页剪藏", "Web Clip")

    private fun normalizedText(value: String): String =
        decodeEntities(value).replace(Regex("""\s+"""), " ").trim()

    private fun stripTags(value: String): String =
        value.replace(Regex("""<[^>]*>"""), " ")

    private fun escapeMarkdown(value: String): String =
        ESCAPE_BRACKETS_REGEX.replace(value) { "\\${it.groupValues[1]}" }

    private fun resolveUrl(value: String, baseUrl: String): String? {
        val resolved = runCatching { URI(baseUrl).resolve(value.trim()) }.getOrNull() ?: return null
        val scheme = resolved.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return null
        return resolved.toString()
    }

    private fun attribute(tag: String, name: String): String {
        val pattern = Regex(
            """(?:^|\s)${Regex.escape(name)}\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""",
            RegexOption.IGNORE_CASE,
        )
        val match = pattern.find(tag) ?: return ""
        val raw = match.groupValues.drop(1).firstOrNull { it.isNotEmpty() } ?: ""
        return decodeEntities(raw)
    }

    private fun decodeEntities(value: String): String = ENTITY_REGEX.replace(value) { match ->
        val raw = match.value
        val key = match.groupValues[1]
        when {
            key.startsWith("#x", ignoreCase = true) -> {
                val code = key.drop(2).toIntOrNull(16)
                if (code != null && Character.isValidCodePoint(code)) String(Character.toChars(code)) else raw
            }
            key.startsWith("#") -> {
                val code = key.drop(1).toIntOrNull()
                if (code != null && Character.isValidCodePoint(code)) String(Character.toChars(code)) else raw
            }
            else -> NAMED_ENTITIES[key.lowercase()] ?: raw
        }
    }

    private fun readBoundedBytes(stream: java.io.InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        stream.use { input ->
            while (total < maxBytes) {
                val toRead = minOf(buf.size, maxBytes - total)
                val read = input.read(buf, 0, toRead)
                if (read < 0) break
                out.write(buf, 0, read)
                total += read
            }
        }
        return out.toByteArray()
    }
}
