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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.SequenceInputStream
import java.net.URLEncoder
import kotlin.coroutines.resume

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
        fun onImagePreview(source: String) {}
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
            "imagePreview" -> listener?.onImagePreview(str("source"))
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
            // The editor page never navigates; links in notes open in the browser.
            val uri = request.url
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
