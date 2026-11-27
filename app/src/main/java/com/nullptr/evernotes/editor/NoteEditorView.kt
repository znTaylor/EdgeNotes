package com.nullptr.evernotes.editor

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewClientCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.nullptr.evernotes.data.api.EdgeJson
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.SequenceInputStream
import java.net.URLEncoder
import java.util.UUID
import kotlin.coroutines.resume

@Serializable
data class AiEditorSelection(
    val from: Int,
    val to: Int,
    val markdown: String,
    val text: String,
)

/**
 * Hosts the upstream TipTap editor bundle (apps/ios/EditorBundle) in a WebView.
 *
 * The bundle talks to its native host through `window.webkit.messageHandlers.edgeever`
 * (the WKWebView API). A small shim injected into index.html maps that onto
 * an Android bridge object, so the bundle runs unmodified.
 *
 * Images are not inlined as data URLs: the editor asks for a resource, we answer with a
 * same-origin URL, and [shouldInterceptRequest] streams the bytes with the session token.
 */
@SuppressLint("SetJavaScriptEnabled", "ViewConstructor")
class NoteEditorView(
    context: Context,
    private val resourceLoader: (String) -> WebResourceResponse?,
    /** Returns the bundled WenKai file (blocking; called on a WebView IO thread). */
    private val wenkaiFile: () -> java.io.File,
) : WebView(context) {

    interface Listener {
        fun onReady() {}
        fun onChange(markdown: String, json: String) {}
        fun onDoubleTap() {}
        fun onPickImage() {}
        fun onImagePreview(source: String, alt: String) {}
        fun onResourcePress(targetJson: String) {}
        fun onSearchResult(count: Int, index: Int) {}
        fun onImageExportEvent(type: String, payload: JsonObject) {}
        fun onError(message: String) {}
    }

    var listener: Listener? = null
    var isReady = false
        private set

    private val main = Handler(Looper.getMainLooper())
    private val assetLoader = WebViewAssetLoader.Builder()
        .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
        .build()

    init {
        setBackgroundColor(Color.TRANSPARENT)
        isVerticalScrollBarEnabled = true
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mediaPlaybackRequiresUserGesture = true
            setSupportZoom(false)
            textZoom = 100
        }
        installBridge()
        webViewClient = Client()
        webChromeClient = object : android.webkit.WebChromeClient() {
            override fun onConsoleMessage(message: android.webkit.ConsoleMessage): Boolean {
                Log.d(TAG, "console ${message.messageLevel()}: ${message.message()} (${message.sourceId()}:${message.lineNumber()})")
                return true
            }
        }
        if (com.nullptr.evernotes.BuildConfig.DEBUG) setWebContentsDebuggingEnabled(true)
        loadUrl(EDITOR_URL)
    }

    private fun installBridge() {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            // Exposed only to our own origin; delivered on the main thread.
            WebViewCompat.addWebMessageListener(this, BRIDGE_NAME, setOf(ORIGIN)) { _, message, sourceOrigin, isMainFrame, _ ->
                if (isMainFrame && sourceOrigin.toString().trimEnd('/') == ORIGIN) message.data?.let(::dispatch)
            }
        } else {
            addJavascriptInterface(object {
                @JavascriptInterface
                fun postMessage(json: String) {
                    main.post { dispatch(json) }
                }
            }, BRIDGE_NAME)
        }
    }

    private fun dispatch(raw: String) {
        val body = runCatching { EdgeJson.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return
        fun str(key: String) = body[key]?.jsonPrimitive?.contentOrNull.orEmpty()
        when (str("type")) {
            "ready" -> {
                isReady = true
                listener?.onReady()
            }
            "change" -> listener?.onChange(str("contentMarkdown"), str("contentJson"))
            "loadResource" -> resolveResource(str("requestId"), str("source"))
            "doubleTap" -> listener?.onDoubleTap()
            "pickImage" -> listener?.onPickImage()
            "imagePreview" -> listener?.onImagePreview(str("source"), str("alt"))
            "resourcePress" -> listener?.onResourcePress(str("targetJson"))
            "searchResult" -> listener?.onSearchResult(
                count = body["count"]?.jsonPrimitive?.intOrNull ?: 0,
                index = body["index"]?.jsonPrimitive?.intOrNull ?: 0,
            )
            "imageExportChunk", "imageExportComplete", "imageExportError" ->
                listener?.onImageExportEvent(str("type"), body)
            "error" -> {
                Log.w(TAG, "editor error: ${str("message")}")
                listener?.onError(str("message"))
            }
            "log" -> Log.d(TAG, str("message"))
        }
    }

    /** Answers a resource request with a URL this WebView will load through [shouldInterceptRequest]. */
    private fun resolveResource(requestId: String, source: String) {
        val url = when {
            source.startsWith("data:") || source.startsWith(ORIGIN) -> source
            source.isBlank() -> null
            else -> "$ORIGIN$RESOURCE_PATH?src=" + URLEncoder.encode(source, "UTF-8")
        }
        val reqLiteral = EdgeJson.encodeToString(kotlinx.serialization.json.JsonPrimitive(requestId))
        val urlLiteral = url?.let { EdgeJson.encodeToString(kotlinx.serialization.json.JsonPrimitive(it)) } ?: "null"
        evaluateJavascript("window.EdgeEverEditor&&window.EdgeEverEditor.resolveResource($reqLiteral,$urlLiteral);", null)
    }

    // Native → editor

    fun configure(mode: EditorContentSource.Mode, dark: Boolean, placeholder: String) {
        val options = JsonObject(
            mapOf(
                "mode" to kotlinx.serialization.json.JsonPrimitive(mode.wire),
                "locale" to kotlinx.serialization.json.JsonPrimitive("zh-CN"),
                "theme" to kotlinx.serialization.json.JsonPrimitive(if (dark) "dark" else "light"),
                "placeholder" to kotlinx.serialization.json.JsonPrimitive(placeholder),
            ),
        )
        evaluateJavascript("window.EdgeEverEditor&&window.EdgeEverEditor.configure($options);", null)
    }

    fun setContent(decision: EditorContentSource.Decision) {
        callWithText(if (decision.useJson) "setDocumentFromJSON" else "setMarkdown", decision.payload)
    }

    fun focusEnd() = evaluateJavascript("window.EdgeEverEditor&&window.EdgeEverEditor.focusEnd&&window.EdgeEverEditor.focusEnd();", null)

    /** Searches inside the current viewer/editor document; emits [Listener.onSearchResult]. */
    fun search(query: String, index: Int) {
        if (!isReady) {
            listener?.onSearchResult(0, 0)
            return
        }
        val queryB64 = Base64.encodeToString(query.toByteArray(), Base64.NO_WRAP)
        val safeIdx = maxOf(0, index)
        val js = """
            (function(){
              try {
                if (!window.EdgeEverEditor || typeof window.EdgeEverEditor.search !== 'function') return false;
                var bin = atob('$queryB64');
                var bytes = new Uint8Array(bin.length);
                for (var i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
                window.EdgeEverEditor.search(new TextDecoder('utf-8').decode(bytes), $safeIdx);
                return true;
              } catch (e) {
                return false;
              }
            })();
        """.trimIndent()
        evaluateJavascript(js, null)
    }

    /** Triggers image card export inside the editor WebView; streams back via [Listener.onImageExportEvent]. */
    fun exportNoteImage(requestJson: JsonObject) {
        val requestId = requestJson["requestId"]?.jsonPrimitive?.contentOrNull.orEmpty()
        if (!isReady) {
            listener?.onImageExportEvent(
                "imageExportError",
                JsonObject(
                    mapOf(
                        "type" to kotlinx.serialization.json.JsonPrimitive("imageExportError"),
                        "requestId" to kotlinx.serialization.json.JsonPrimitive(requestId),
                        "message" to kotlinx.serialization.json.JsonPrimitive("编辑器尚未就绪"),
                    ),
                ),
            )
            return
        }
        val reqB64 = Base64.encodeToString(requestJson.toString().toByteArray(), Base64.NO_WRAP)
        val reqIdLiteral = EdgeJson.encodeToString(kotlinx.serialization.json.JsonPrimitive(requestId))
        val js = """
            (function(){
              try {
                if (!window.EdgeEverEditor || typeof window.EdgeEverEditor.exportImage !== 'function') {
                  window.webkit.messageHandlers.edgeever.postMessage({type:'imageExportError', requestId:$reqIdLiteral, message:'当前编辑器版本不支持导出长图'});
                  return false;
                }
                var bin = atob('$reqB64');
                var bytes = new Uint8Array(bin.length);
                for (var i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
                var req = JSON.parse(new TextDecoder('utf-8').decode(bytes));
                window.EdgeEverEditor.exportImage(req);
                return true;
              } catch (e) {
                try { window.webkit.messageHandlers.edgeever.postMessage({type:'imageExportError', requestId:$reqIdLiteral, message:String(e)}); } catch (_) {}
                return false;
              }
            })();
        """.trimIndent()
        evaluateJavascript(js, null)
    }

    /** Inserts an image node at the current cursor via TipTap's `completeImageUpload`. */
    suspend fun insertImage(src: String, alt: String): Boolean = suspendCancellableCoroutine { cont ->
        if (!isReady) {
            cont.resume(false)
            return@suspendCancellableCoroutine
        }
        val uploadIdB64 = Base64.encodeToString("up-${UUID.randomUUID()}".toByteArray(), Base64.NO_WRAP)
        val srcB64 = Base64.encodeToString(src.toByteArray(), Base64.NO_WRAP)
        val altB64 = Base64.encodeToString(alt.toByteArray(), Base64.NO_WRAP)
        val js = """
            (function(){
              function dec(b64){
                var bin = atob(b64);
                var bytes = new Uint8Array(bin.length);
                for (var i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
                return new TextDecoder('utf-8').decode(bytes);
              }
              try {
                if (!window.EdgeEverEditor || typeof window.EdgeEverEditor.completeImageUpload !== 'function') return false;
                window.EdgeEverEditor.completeImageUpload(dec('$uploadIdB64'), dec('$srcB64'), dec('$altB64'));
                return true;
              } catch (e) {
                window.webkit.messageHandlers.edgeever.postMessage({ type: 'error', message: String(e) });
                return false;
              }
            })();
        """.trimIndent()
        evaluateJavascript(js) { value ->
            val ok = runCatching { EdgeJson.parseToJsonElement(value).jsonPrimitive.contentOrNull == "true" }.getOrDefault(false)
            if (cont.isActive) cont.resume(ok)
        }
    }

    /** Groups adjacent uploaded images into a native image gallery when multiple images are inserted. */
    suspend fun groupImages(sources: List<String>): Boolean = suspendCancellableCoroutine { cont ->
        if (!isReady || sources.isEmpty()) {
            cont.resume(false)
            return@suspendCancellableCoroutine
        }
        val arrayJson = kotlinx.serialization.json.JsonArray(sources.map { kotlinx.serialization.json.JsonPrimitive(it) }).toString()
        val b64 = Base64.encodeToString(arrayJson.toByteArray(), Base64.NO_WRAP)
        val js = """
            (function(){
              try {
                if (!window.EdgeEverEditor || typeof window.EdgeEverEditor.groupImages !== 'function') return false;
                var bin = atob('$b64');
                var bytes = new Uint8Array(bin.length);
                for (var i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
                var list = JSON.parse(new TextDecoder('utf-8').decode(bytes));
                return window.EdgeEverEditor.groupImages(list) === true;
              } catch (e) {
                return false;
              }
            })();
        """.trimIndent()
        evaluateJavascript(js) { value ->
            val ok = runCatching { EdgeJson.parseToJsonElement(value).jsonPrimitive.contentOrNull == "true" }.getOrDefault(false)
            if (cont.isActive) cont.resume(ok)
        }
    }

    /**
     * Switches the note text font. Only the document text changes; code keeps its monospace
     * font (the bundle sets it explicitly) and the editor toolbar keeps the system font.
     */
    fun setNoteFont(font: com.nullptr.evernotes.ui.theme.NoteFont) {
        val css = when (font) {
            com.nullptr.evernotes.ui.theme.NoteFont.System -> ""
            com.nullptr.evernotes.ui.theme.NoteFont.WenKai -> """
                @font-face { font-family: "EdgeNotes WenKai"; src: url("$WENKAI_PATH") format("truetype"); font-display: swap; }
                .edgeever-prose, .tiptap, .ProseMirror { font-family: "EdgeNotes WenKai", system-ui, sans-serif; }
            """.trimIndent()
        }
        val literal = EdgeJson.encodeToString(kotlinx.serialization.json.JsonPrimitive(css))
        evaluateJavascript(
            """
            (function(){
              var el = document.getElementById('edgenotes-note-font');
              if (!el) { el = document.createElement('style'); el.id = 'edgenotes-note-font'; document.head.appendChild(el); }
              el.textContent = $literal;
            })();
            """.trimIndent(),
            null,
        )
    }

    /** Injects the active EdgeNotes theme palette into the TipTap editor and viewer. */
    fun setThemeStyle(spec: com.nullptr.evernotes.ui.theme.EditorThemeSpec) {
        val attr = if (spec.dark) "dark" else "light"
        val literal = EdgeJson.encodeToString(kotlinx.serialization.json.JsonPrimitive(spec.toCss()))
        evaluateJavascript(
            """
            (function(){
              document.documentElement.dataset.theme = '$attr';
              var el = document.getElementById('edgenotes-theme');
              if (!el) { el = document.createElement('style'); el.id = 'edgenotes-theme'; document.head.appendChild(el); }
              el.textContent = $literal;
            })();
            """.trimIndent(),
            null,
        )
    }

    /** Flushes pending input and returns the current Markdown and TipTap JSON, or null if not ready. */
    suspend fun snapshot(): Pair<String, String>? = suspendCancellableCoroutine { cont ->
        if (!isReady) {
            cont.resume(null)
            return@suspendCancellableCoroutine
        }
        val js = """
            (function(){
              var e = window.EdgeEverEditor;
              if (!e) return null;
              try { if (e.flush) e.flush(); } catch (_) {}
              return JSON.stringify({ md: e.getMarkdown(), json: e.getDocument() });
            })();
        """.trimIndent()
        evaluateJavascript(js) { value ->
            val result = runCatching {
                // evaluateJavascript returns the JSON encoding of the returned string.
                val inner = EdgeJson.parseToJsonElement(value).jsonPrimitive.contentOrNull ?: return@runCatching null
                val obj = EdgeJson.parseToJsonElement(inner).jsonObject
                obj["md"]!!.jsonPrimitive.content to obj["json"]!!.jsonPrimitive.content
            }.getOrNull()
            if (cont.isActive) cont.resume(result)
        }
    }

    /** Captures the non-empty editor selection and keeps its range in the JS runtime. */
    suspend fun captureSelection(): AiEditorSelection? = suspendCancellableCoroutine { cont ->
        if (!isReady) {
            cont.resume(null)
            return@suspendCancellableCoroutine
        }
        val js = "window.EdgeEverEditor && window.EdgeEverEditor.captureSelection ? window.EdgeEverEditor.captureSelection() : null;"
        evaluateJavascript(js) { value ->
            val selection = runCatching {
                val parsed = EdgeJson.parseToJsonElement(value)
                val sel = when (parsed) {
                    is JsonObject -> EdgeJson.decodeFromJsonElement(AiEditorSelection.serializer(), parsed)
                    else -> {
                        val inner = parsed.jsonPrimitive.contentOrNull ?: return@runCatching null
                        EdgeJson.decodeFromString(AiEditorSelection.serializer(), inner)
                    }
                }
                sel.takeIf { it.markdown.isNotBlank() || it.text.isNotBlank() }
            }.getOrNull()
            if (cont.isActive) cont.resume(selection)
        }
    }

    /** Inserts after or replaces the range previously captured by [captureSelection]. */
    suspend fun applySelectionDraft(markdown: String, append: Boolean): Boolean = suspendCancellableCoroutine { cont ->
        if (!isReady || markdown.isEmpty()) {
            cont.resume(false)
            return@suspendCancellableCoroutine
        }
        val markdownB64 = Base64.encodeToString(markdown.toByteArray(), Base64.NO_WRAP)
        val modeValue = if (append) "append" else "replace"
        val js = """
            (function(){
              try {
                if (!window.EdgeEverEditor || typeof window.EdgeEverEditor.applySelectionDraft !== 'function') return false;
                var bin = atob('$markdownB64');
                var bytes = new Uint8Array(bin.length);
                for (var i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
                var markdown = new TextDecoder('utf-8').decode(bytes);
                return window.EdgeEverEditor.applySelectionDraft(markdown, '$modeValue') === true;
              } catch (e) {
                return false;
              }
            })();
        """.trimIndent()
        evaluateJavascript(js) { value ->
            val ok = runCatching { EdgeJson.parseToJsonElement(value).jsonPrimitive.contentOrNull == "true" }.getOrDefault(false)
            if (cont.isActive) cont.resume(ok)
        }
    }

    /** Triggers one TipTap editor undo step (used to revert AI selection edits). */
    suspend fun undo(): Boolean = suspendCancellableCoroutine { cont ->
        if (!isReady) {
            cont.resume(false)
            return@suspendCancellableCoroutine
        }
        val js = "window.EdgeEverEditor && typeof window.EdgeEverEditor.undo === 'function' ? window.EdgeEverEditor.undo() === true : false;"
        evaluateJavascript(js) { value ->
            val ok = runCatching { EdgeJson.parseToJsonElement(value).jsonPrimitive.contentOrNull == "true" }.getOrDefault(false)
            if (cont.isActive) cont.resume(ok)
        }
    }

    /** Calls `EdgeEverEditor.<fn>(text)`, passing the text as base64 so no escaping can break the script. */
    private fun callWithText(fn: String, text: String) {
        val b64 = Base64.encodeToString(text.toByteArray(), Base64.NO_WRAP)
        val js = """
            (function(){
              try {
                if (!window.EdgeEverEditor || typeof window.EdgeEverEditor.$fn !== 'function') return false;
                var bin = atob('$b64');
                var bytes = new Uint8Array(bin.length);
                for (var i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
                window.EdgeEverEditor.$fn(new TextDecoder('utf-8').decode(bytes));
                return true;
              } catch (e) {
                window.webkit.messageHandlers.edgeever.postMessage({ type: 'error', message: String(e) });
                return false;
              }
            })();
        """.trimIndent()
        evaluateJavascript(js, null)
    }

    private inner class Client : WebViewClientCompat() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val url = request.url
            if (url.host != HOST) return null
            return when {
                url.path == INDEX_PATH -> patchedIndex()
                url.path == WENKAI_PATH -> runCatching {
                    WebResourceResponse("font/ttf", null, wenkaiFile().inputStream()).apply {
                        responseHeaders = mapOf("Cache-Control" to "max-age=31536000, immutable")
                    }
                }.getOrNull()
                url.path == RESOURCE_PATH -> url.getQueryParameter("src")?.let(resourceLoader)
                    ?: WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
                else -> assetLoader.shouldInterceptRequest(url)
            }
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            // The editor page never navigates; protected resources open via native action sheet,
            // and external links open in the browser.
            val uri = request.url
            val uriStr = uri.toString()
            val rid = ResourceDocumentCodec.extractResourceId(uriStr)
            if (rid != null) {
                val payload = JsonObject(
                    mapOf(
                        "kind" to kotlinx.serialization.json.JsonPrimitive("attachment"),
                        "href" to kotlinx.serialization.json.JsonPrimitive("/api/v1/resources/$rid/blob"),
                        "filename" to kotlinx.serialization.json.JsonPrimitive(rid),
                        "resourceId" to kotlinx.serialization.json.JsonPrimitive(rid),
                    ),
                ).toString()
                listener?.onResourcePress(payload)
                return true
            }
            if (uri.scheme == "http" || uri.scheme == "https" || uri.scheme == "mailto") {
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
            return true
        }
    }

    /** Streams index.html with the bridge shim inserted right after `<head>`. */
    private fun patchedIndex(): WebResourceResponse {
        val input = context.assets.open("editor/index.html")
        val head = input.readNBytes(HEAD_SCAN_BYTES)
        val text = String(head, Charsets.ISO_8859_1)
        val at = text.indexOf("<head>").let { if (it < 0) 0 else it + "<head>".length }
        val prefix = head.copyOfRange(0, at) + SHIM.toByteArray() + head.copyOfRange(at, head.size)
        val stream: InputStream = SequenceInputStream(ByteArrayInputStream(prefix), input)
        return WebResourceResponse("text/html", "utf-8", stream)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        listener = null
    }

    companion object {
        private const val TAG = "NoteEditorView"
        private const val HOST = "appassets.androidplatform.net"
        private const val ORIGIN = "https://$HOST"
        private const val INDEX_PATH = "/assets/editor/index.html"
        private const val EDITOR_URL = "$ORIGIN$INDEX_PATH"
        private const val RESOURCE_PATH = "/edgenotes-resource"
        private const val WENKAI_PATH = "/edgenotes-font/LXGWWenKai-Regular.ttf"
        private const val BRIDGE_NAME = "EdgeNotesBridge"
        private const val HEAD_SCAN_BYTES = 4096

        private val SHIM = """
            <script>
            (function () {
              function send(message) {
                try { window.$BRIDGE_NAME.postMessage(JSON.stringify(message)); } catch (e) {}
              }
              window.webkit = { messageHandlers: { edgeever: { postMessage: send } } };
            })();
            </script>
        """.trimIndent()
    }
}
