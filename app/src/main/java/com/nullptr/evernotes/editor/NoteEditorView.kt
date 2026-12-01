package com.nullptr.evernotes.editor

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewClientCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.nullptr.evernotes.data.api.EdgeJson
import com.nullptr.evernotes.i18n.AppI18n
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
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

data class EditorSelectionState(
    val hasSelection: Boolean = false,
    val charCount: Int = 0,
)

internal fun parseEditorSelectionState(body: JsonObject): EditorSelectionState {
    val rawHas = (body["hasSelection"] as? JsonPrimitive)?.booleanOrNull ?: false
    val count = (body["charCount"] as? JsonPrimitive)?.intOrNull ?: 0
    val valid = rawHas && count > 0
    return EditorSelectionState(
        hasSelection = valid,
        charCount = if (valid) count else 0,
    )
}

private inline fun <T> parseEvalJsonObject(
    rawEvalResult: String?,
    transform: (JsonObject) -> T?,
): T? {
    if (rawEvalResult.isNullOrBlank() || rawEvalResult == "null") return null
    return runCatching {
        val obj = when (val parsed = EdgeJson.parseToJsonElement(rawEvalResult)) {
            is JsonObject -> parsed
            else -> {
                val inner = parsed.jsonPrimitive.contentOrNull ?: return@runCatching null
                EdgeJson.parseToJsonElement(inner).jsonObject
            }
        }
        transform(obj)
    }.getOrNull()
}

internal fun parseCapturedEditorSelection(rawEvalResult: String?): AiEditorSelection? =
    parseEvalJsonObject(rawEvalResult) { obj ->
        EdgeJson.decodeFromJsonElement(AiEditorSelection.serializer(), obj)
            .takeIf { it.markdown.isNotBlank() || it.text.isNotBlank() }
    }

internal fun parseSelectionStateCaptured(body: JsonObject): AiEditorSelection? {
    val raw = (body["capturedJson"] as? JsonPrimitive)?.contentOrNull ?: return null
    return parseCapturedEditorSelection(raw)
}

internal fun resolveLiveOrLatchedSelection(
    live: AiEditorSelection?,
    latched: AiEditorSelection?,
    latchedAtMs: Long,
    nowMs: Long,
    ttlMs: Long = NoteEditorView.LATCHED_SELECTION_TTL_MS,
): AiEditorSelection? {
    if (live != null) return live
    if (latched != null && nowMs - latchedAtMs in 0L..ttlMs) return latched
    return null
}

internal fun parseApplyFromViewerSnapshot(rawEvalResult: String?): Pair<String, String>? =
    parseEvalJsonObject(rawEvalResult) { obj ->
        val applied = (obj["applied"] as? JsonPrimitive)?.booleanOrNull
        if (applied == false) return@parseEvalJsonObject null
        val md = (obj["md"] as? JsonPrimitive)?.contentOrNull ?: return@parseEvalJsonObject null
        val json = (obj["json"] as? JsonPrimitive)?.contentOrNull ?: return@parseEvalJsonObject null
        md to json
    }

internal enum class AskAiMenuSyncOp {
    None,
    Add,
    Reveal,
    Remove,
}

internal fun resolveAskAiMenuSyncOp(
    canAskAi: Boolean,
    itemExists: Boolean,
    itemVisible: Boolean = true,
    itemEnabled: Boolean = true,
): AskAiMenuSyncOp = when {
    canAskAi && !itemExists -> AskAiMenuSyncOp.Add
    canAskAi && (!itemVisible || !itemEnabled) -> AskAiMenuSyncOp.Reveal
    !canAskAi && itemExists -> AskAiMenuSyncOp.Remove
    else -> AskAiMenuSyncOp.None
}

internal fun buildConfigureOptionsJson(
    mode: EditorContentSource.Mode,
    dark: Boolean,
    placeholder: String,
    locale: String = AppI18n.apiLocale,
): JsonObject = JsonObject(
    mapOf(
        "mode" to JsonPrimitive(mode.wire),
        "locale" to JsonPrimitive(locale),
        "theme" to JsonPrimitive(if (dark) "dark" else "light"),
        "placeholder" to JsonPrimitive(placeholder),
    ),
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
        fun onSelectionStateChanged(state: EditorSelectionState) {}
        fun onAskAiSelection() {}
        fun onError(message: String) {}
    }

    var listener: Listener? = null
    var canAskAiSelection: () -> Boolean = { true }
    var isReady = false
        private set

    private data class LatchedSelection(val selection: AiEditorSelection, val capturedAtMs: Long)
    private var latchedActionModeSelection: LatchedSelection? = null
    private var liveCapturedSelection: LatchedSelection? = null
    private var pendingCaptureTimeout: Runnable? = null

    private fun clearSelectionLatches() {
        latchedActionModeSelection = null
        liveCapturedSelection = null
    }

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
            "change" -> {
                clearSelectionLatches()
                listener?.onChange(str("contentMarkdown"), str("contentJson"))
            }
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
            "selectionState" -> {
                val selectionState = parseEditorSelectionState(body)
                if (selectionState.hasSelection) {
                    parseSelectionStateCaptured(body)?.let { captured ->
                        liveCapturedSelection = LatchedSelection(captured, System.currentTimeMillis())
                    }
                }
                listener?.onSelectionStateChanged(selectionState)
            }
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

    fun configure(
        mode: EditorContentSource.Mode,
        dark: Boolean,
        placeholder: String,
        locale: String = AppI18n.apiLocale,
    ) {
        clearSelectionLatches()
        val options = buildConfigureOptionsJson(mode, dark, placeholder, locale)
        evaluateJavascript("window.__edgenotesLastCaptured=null;window.EdgeEverEditor&&window.EdgeEverEditor.configure($options);", null)
    }

    fun setContent(decision: EditorContentSource.Decision) {
        clearSelectionLatches()
        evaluateJavascript("window.__edgenotesLastCaptured=null;", null)
        callWithText(if (decision.useJson) "setDocumentFromJSON" else "setMarkdown", decision.payload)
    }

    /**
     * Switches to editor mode and pushes [decision] while preserving the viewer scroll position
     * and placing the caret at the tapped/double-tapped anchor or top of the visible viewport
     * (unless [isNewEmptyNote] is true, in which case caret starts at offset 0).
     */
    fun enterEditorPreservingPosition(
        decision: EditorContentSource.Decision,
        dark: Boolean,
        placeholder: String,
        isNewEmptyNote: Boolean,
        locale: String = AppI18n.apiLocale,
    ) {
        clearSelectionLatches()
        val optsB64 = buildConfigureOptionsJson(EditorContentSource.Mode.Editor, dark, placeholder, locale)
            .toString()
            .toBase64()
        val payloadB64 = decision.payload.toBase64()
        val setFn = if (decision.useJson) "setDocumentFromJSON" else "setMarkdown"
        val js = """
            (function(){
              function dec(b64){
                var bin = atob(b64);
                var bytes = new Uint8Array(bin.length);
                for (var i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
                return new TextDecoder('utf-8').decode(bytes);
              }
              try {
                window.__edgenotesLastCaptured = null;
                var ed = window.EdgeEverEditor;
                if (!ed) return false;
                var editorEl = document.getElementById('editor');
                var prevScrollTop = editorEl ? (editorEl.scrollTop || 0) : 0;
                var opts = JSON.parse(dec('$optsB64'));
                var payload = dec('$payloadB64');
                if (typeof ed.configure === 'function') ed.configure(opts);
                if (typeof ed.$setFn === 'function') ed.$setFn(payload);
                if (typeof window.__edgenotesPlaceCaretAtAnchorOrViewport === 'function') {
                  window.__edgenotesPlaceCaretAtAnchorOrViewport(prevScrollTop, $isNewEmptyNote);
                }
                return true;
              } catch (e) {
                try { window.webkit.messageHandlers.edgeever.postMessage({ type: 'error', message: String(e) }); } catch (_) {}
                return false;
              }
            })();
        """.trimIndent()
        evaluateJavascript(js, null)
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
                        "message" to kotlinx.serialization.json.JsonPrimitive(
                            AppI18n.t("编辑器尚未就绪", "Editor is not ready yet"),
                        ),
                    ),
                ),
            )
            return
        }
        val reqB64 = Base64.encodeToString(requestJson.toString().toByteArray(), Base64.NO_WRAP)
        val reqIdLiteral = EdgeJson.encodeToString(kotlinx.serialization.json.JsonPrimitive(requestId))
        val unsupportedExportMsgLiteral = EdgeJson.encodeToString(
            JsonPrimitive(
                AppI18n.t(
                    "当前编辑器版本不支持导出长图",
                    "This editor version does not support exporting long images",
                ),
            ),
        )
        val js = """
            (function(){
              try {
                if (!window.EdgeEverEditor || typeof window.EdgeEverEditor.exportImage !== 'function') {
                  window.webkit.messageHandlers.edgeever.postMessage({type:'imageExportError', requestId:$reqIdLiteral, message:$unsupportedExportMsgLiteral});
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

    /** Captures the non-empty editor selection (or viewer DOM fallback) and keeps its range in the JS runtime. */
    suspend fun captureSelection(): AiEditorSelection? = suspendCancellableCoroutine { cont ->
        val now = System.currentTimeMillis()
        val latched = latchedActionModeSelection
        latchedActionModeSelection = null
        if (latched != null && now - latched.capturedAtMs in 0L..LATCHED_SELECTION_TTL_MS) {
            cont.resume(latched.selection)
            return@suspendCancellableCoroutine
        }
        val liveFallback = liveCapturedSelection
        if (!isReady) {
            cont.resume(
                resolveLiveOrLatchedSelection(
                    live = null,
                    latched = liveFallback?.selection,
                    latchedAtMs = liveFallback?.capturedAtMs ?: 0L,
                    nowMs = now,
                ),
            )
            return@suspendCancellableCoroutine
        }
        evaluateJavascript(CAPTURE_SELECTION_JS) { value ->
            val resolved = resolveLiveOrLatchedSelection(
                live = parseCapturedEditorSelection(value),
                latched = liveFallback?.selection,
                latchedAtMs = liveFallback?.capturedAtMs ?: 0L,
                nowMs = System.currentTimeMillis(),
            )
            if (cont.isActive) cont.resume(resolved)
        }
    }

    /** Inserts after or replaces the range previously captured by [captureSelection]. */
    suspend fun applySelectionDraft(markdown: String, append: Boolean): Boolean = suspendCancellableCoroutine { cont ->
        if (!isReady || markdown.isEmpty()) {
            cont.resume(false)
            return@suspendCancellableCoroutine
        }
        val markdownB64 = markdown.toBase64()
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

    /**
     * Temporarily switches TipTap in-place from viewer to editor to apply a previously captured
     * selection draft without losing `pendingAiSelection` or `documentFingerprint`, then restores
     * viewer mode, blurs `.ProseMirror`, and restores `scrollTop` across current frame and double-rAF.
     */
    suspend fun applySelectionDraftFromViewer(
        markdown: String,
        append: Boolean,
        dark: Boolean,
        locale: String = AppI18n.apiLocale,
    ): Pair<String, String>? = suspendCancellableCoroutine { cont ->
        if (!isReady || markdown.isBlank()) {
            cont.resume(null)
            return@suspendCancellableCoroutine
        }
        val markdownB64 = markdown.toBase64()
        val modeValue = if (append) "append" else "replace"
        val themeName = if (dark) "dark" else "light"
        val localeLiteral = EdgeJson.encodeToString(JsonPrimitive(locale))
        val js = """
            (function(){
              function dec(b64){
                var bin = atob(b64);
                var bytes = new Uint8Array(bin.length);
                for (var i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
                return new TextDecoder('utf-8').decode(bytes);
              }
              var ed = window.EdgeEverEditor;
              if (!ed || typeof ed.configure !== 'function' || typeof ed.applySelectionDraft !== 'function') return null;
              var editorEl = document.getElementById('editor');
              var prevScrollTop = editorEl ? (editorEl.scrollTop || 0) : 0;
              var applied = false;
              var out = null;
              try {
                ed.configure({ mode: 'editor', locale: $localeLiteral, theme: '$themeName' });
                var mdText = dec('$markdownB64');
                applied = ed.applySelectionDraft(mdText, '$modeValue') === true;
                if (applied) {
                  out = JSON.stringify({
                    applied: true,
                    md: ed.getMarkdown(),
                    json: ed.getDocument()
                  });
                }
              } catch (_) {
                out = null;
              } finally {
                try {
                  ed.configure({ mode: 'viewer', locale: $localeLiteral, theme: '$themeName' });
                } catch (_) {}
                var restoreViewer = function () {
                  try {
                    var pm = (editorEl && editorEl.querySelector('.ProseMirror')) || document.querySelector('.ProseMirror');
                    if (pm && typeof pm.blur === 'function') pm.blur();
                    if (document.activeElement && pm && pm.contains(document.activeElement) && typeof document.activeElement.blur === 'function') {
                      document.activeElement.blur();
                    }
                    if (applied) {
                      window.__edgenotesLastCaptured = null;
                      var s = window.getSelection();
                      if (s && s.rangeCount > 0) s.removeAllRanges();
                    }
                  } catch (_) {}
                  try {
                    if (editorEl) editorEl.scrollTop = prevScrollTop;
                  } catch (_) {}
                };
                restoreViewer();
                requestAnimationFrame(function () {
                  restoreViewer();
                  requestAnimationFrame(function () {
                    restoreViewer();
                  });
                });
              }
              return out;
            })();
        """.trimIndent()
        evaluateJavascript(js) { value ->
            if (cont.isActive) cont.resume(parseApplyFromViewerSnapshot(value))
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

    override fun startActionMode(callback: ActionMode.Callback?): ActionMode? =
        super.startActionMode(callback?.let(::wrapActionModeCallback))

    override fun startActionMode(callback: ActionMode.Callback?, type: Int): ActionMode? =
        super.startActionMode(callback?.let(::wrapActionModeCallback), type)

    private interface WrappedAskAiCallback

    private inner class AskAiCallbackDelegate(
        private val delegate: ActionMode.Callback,
    ) {
        private var askAiTriggered = false

        fun onCreateActionMode(mode: ActionMode?, menu: Menu?): Boolean {
            askAiTriggered = false
            if (!delegate.onCreateActionMode(mode, menu)) return false
            syncAskAiMenuItem(menu)
            return true
        }

        fun onPrepareActionMode(mode: ActionMode?, menu: Menu?): Boolean {
            val delegateChanged = delegate.onPrepareActionMode(mode, menu)
            val askAiChanged = syncAskAiMenuItem(menu)
            return delegateChanged || askAiChanged
        }

        fun onActionItemClicked(mode: ActionMode?, item: MenuItem?): Boolean {
            if (item?.itemId == MENU_ID_ASK_AI) {
                if (!askAiTriggered) {
                    askAiTriggered = true
                    handleAskAiActionModeClick(mode)
                }
                return true
            }
            return delegate.onActionItemClicked(mode, item)
        }

        fun onDestroyActionMode(mode: ActionMode?) {
            delegate.onDestroyActionMode(mode)
        }
    }

    private fun handleAskAiActionModeClick(mode: ActionMode?) {
        if (!isReady) {
            latchedActionModeSelection = null
            listener?.onAskAiSelection()
            mode?.finish()
            return
        }
        var completed = false
        val finishAndNotify: (AiEditorSelection?) -> Unit = { captured ->
            if (!completed) {
                completed = true
                pendingCaptureTimeout = null
                val resolved = resolveLiveOrLatchedSelection(
                    live = captured,
                    latched = liveCapturedSelection?.selection,
                    latchedAtMs = liveCapturedSelection?.capturedAtMs ?: 0L,
                    nowMs = System.currentTimeMillis(),
                )
                latchedActionModeSelection = resolved?.let {
                    LatchedSelection(it, System.currentTimeMillis())
                }
                listener?.onAskAiSelection()
                mode?.finish()
            }
        }
        val timeout = Runnable { finishAndNotify(null) }
        pendingCaptureTimeout?.let { main.removeCallbacks(it) }
        pendingCaptureTimeout = timeout
        main.postDelayed(timeout, ACTION_MODE_CAPTURE_TIMEOUT_MS)
        evaluateJavascript(CAPTURE_SELECTION_JS) { value ->
            main.removeCallbacks(timeout)
            finishAndNotify(parseCapturedEditorSelection(value))
        }
    }

    private fun syncAskAiMenuItem(menu: Menu?): Boolean {
        if (menu == null) return false
        val existing = menu.findItem(MENU_ID_ASK_AI)
        val askAiTitle = AppI18n.t("询问 AI", "Ask AI")
        return when (
            resolveAskAiMenuSyncOp(
                canAskAi = canAskAiSelection(),
                itemExists = existing != null,
                itemVisible = existing?.isVisible ?: false,
                itemEnabled = existing?.isEnabled ?: false,
            )
        ) {
            AskAiMenuSyncOp.Add -> {
                menu.add(Menu.NONE, MENU_ID_ASK_AI, Menu.FIRST, askAiTitle)
                    .setShowAsActionFlags(MenuItem.SHOW_AS_ACTION_ALWAYS or MenuItem.SHOW_AS_ACTION_WITH_TEXT)
                true
            }
            AskAiMenuSyncOp.Reveal -> {
                existing?.title = askAiTitle
                existing?.isVisible = true
                existing?.isEnabled = true
                true
            }
            AskAiMenuSyncOp.Remove -> {
                menu.removeItem(MENU_ID_ASK_AI)
                true
            }
            AskAiMenuSyncOp.None -> {
                if (existing != null && existing.title != askAiTitle) {
                    existing.title = askAiTitle
                    true
                } else {
                    false
                }
            }
        }
    }

    private fun wrapActionModeCallback(callback: ActionMode.Callback): ActionMode.Callback {
        if (callback is WrappedAskAiCallback) return callback
        val helper = AskAiCallbackDelegate(callback)
        return if (callback is ActionMode.Callback2) {
            object : ActionMode.Callback2(), WrappedAskAiCallback {
                override fun onCreateActionMode(mode: ActionMode?, menu: Menu?) = helper.onCreateActionMode(mode, menu)
                override fun onPrepareActionMode(mode: ActionMode?, menu: Menu?) = helper.onPrepareActionMode(mode, menu)
                override fun onActionItemClicked(mode: ActionMode?, item: MenuItem?) = helper.onActionItemClicked(mode, item)
                override fun onDestroyActionMode(mode: ActionMode?) = helper.onDestroyActionMode(mode)
                override fun onGetContentRect(mode: ActionMode?, view: View?, outRect: Rect?) {
                    callback.onGetContentRect(mode, view, outRect)
                }
            }
        } else {
            object : ActionMode.Callback, WrappedAskAiCallback {
                override fun onCreateActionMode(mode: ActionMode?, menu: Menu?) = helper.onCreateActionMode(mode, menu)
                override fun onPrepareActionMode(mode: ActionMode?, menu: Menu?) = helper.onPrepareActionMode(mode, menu)
                override fun onActionItemClicked(mode: ActionMode?, item: MenuItem?) = helper.onActionItemClicked(mode, item)
                override fun onDestroyActionMode(mode: ActionMode?) = helper.onDestroyActionMode(mode)
            }
        }
    }

    private fun String.toBase64(): String =
        Base64.encodeToString(toByteArray(Charsets.UTF_8), Base64.NO_WRAP)

    /** Calls `EdgeEverEditor.<fn>(text)`, passing the text as base64 so no escaping can break the script. */
    private fun callWithText(fn: String, text: String) {
        val b64 = text.toBase64()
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
        pendingCaptureTimeout?.let { main.removeCallbacks(it) }
        pendingCaptureTimeout = null
        clearSelectionLatches()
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
        internal const val MENU_ID_ASK_AI = 0x454E4149
        private const val ACTION_MODE_CAPTURE_TIMEOUT_MS = 500L
        internal const val LATCHED_SELECTION_TTL_MS = 3000L

        internal const val TASK_LIST_LAYOUT_FIX_CSS =
            ".edgeever-prose ul[data-type=\"taskList\"],.ProseMirror ul[data-type=\"taskList\"]{list-style:none;padding-left:0;}" +
                ".edgeever-prose ul[data-type=\"taskList\"] li[data-checked],.ProseMirror ul[data-type=\"taskList\"] li[data-checked],.edgeever-prose ul[data-type=\"taskList\"] li[data-type=\"taskItem\"],.ProseMirror ul[data-type=\"taskList\"] li[data-type=\"taskItem\"]{display:flex;align-items:flex-start;gap:9px;}" +
                ".edgeever-prose ul[data-type=\"taskList\"] li[data-checked]>label,.ProseMirror ul[data-type=\"taskList\"] li[data-checked]>label,.edgeever-prose ul[data-type=\"taskList\"] li[data-type=\"taskItem\"]>label,.ProseMirror ul[data-type=\"taskList\"] li[data-type=\"taskItem\"]>label{display:inline-flex;flex:0 0 auto;align-items:center;height:1.5em;height:1lh;margin:0;}" +
                ".edgeever-prose ul[data-type=\"taskList\"] li[data-checked]>div,.ProseMirror ul[data-type=\"taskList\"] li[data-checked]>div,.edgeever-prose ul[data-type=\"taskList\"] li[data-type=\"taskItem\"]>div,.ProseMirror ul[data-type=\"taskList\"] li[data-type=\"taskItem\"]>div{min-width:0;flex:1 1 auto;}" +
                ".edgeever-prose ul[data-type=\"taskList\"] li[data-checked]>div>p,.ProseMirror ul[data-type=\"taskList\"] li[data-checked]>div>p,.edgeever-prose ul[data-type=\"taskList\"] li[data-type=\"taskItem\"]>div>p,.ProseMirror ul[data-type=\"taskList\"] li[data-type=\"taskItem\"]>div>p,.edgeever-card-body ul[data-type=\"taskList\"] li>div>p{margin-top:0;margin-bottom:0;}" +
                ".edgeever-prose ul[data-type=\"taskList\"] li[data-checked]>div>p+p,.ProseMirror ul[data-type=\"taskList\"] li[data-checked]>div>p+p,.edgeever-prose ul[data-type=\"taskList\"] li[data-type=\"taskItem\"]>div>p+p,.ProseMirror ul[data-type=\"taskList\"] li[data-type=\"taskItem\"]>div>p+p,.edgeever-card-body ul[data-type=\"taskList\"] li>div>p+p{margin-top:6px;}"

        private val TASK_LIST_LAYOUT_FIX_CSS_JS_LITERAL =
            EdgeJson.encodeToString(JsonPrimitive(TASK_LIST_LAYOUT_FIX_CSS))

        private const val CAPTURE_SELECTION_JS =
            "(function(){try{if(typeof window.__edgenotesCaptureLiveSelection==='function'){return window.__edgenotesCaptureLiveSelection(true);}var s=(window.EdgeEverEditor&&typeof window.EdgeEverEditor.captureSelection==='function')?window.EdgeEverEditor.captureSelection():null;if(s)return s;return (typeof window.__edgenotesCaptureDomSelectionFallback==='function')?window.__edgenotesCaptureDomSelectionFallback():null;}catch(_){return null;}})();"

        internal val SHIM = """
            <script>
            (function () {
              function send(message) {
                try { window.$BRIDGE_NAME.postMessage(JSON.stringify(message)); } catch (e) {}
              }
              window.webkit = { messageHandlers: { edgeever: { postMessage: send } } };

              var layoutFixCss = $TASK_LIST_LAYOUT_FIX_CSS_JS_LITERAL;
              function ensureLayoutFixStyle() {
                try {
                  var head = document.head || document.documentElement;
                  if (!head) return;
                  var el = document.getElementById('edgenotes-layout-fix');
                  if (!el) {
                    el = document.createElement('style');
                    el.id = 'edgenotes-layout-fix';
                    el.textContent = layoutFixCss;
                  }
                  head.appendChild(el);
                } catch (_) {}
              }
              ensureLayoutFixStyle();
              if (document.readyState === 'loading') {
                document.addEventListener('DOMContentLoaded', ensureLayoutFixStyle, { once: true });
              }

              function getEditorEl() {
                return document.getElementById('editor');
              }

              function getPmEl() {
                var editorEl = getEditorEl();
                return (editorEl && editorEl.querySelector('.ProseMirror')) || document.querySelector('.ProseMirror');
              }

              function isExcludedTarget(el) {
                return !!(el && el.closest && el.closest('a, button, img, input, textarea, select, .edgeever-image-node, #toolbar'));
              }

              function isInsideNonEditable(node) {
                var el = node && node.nodeType === 1 ? node : (node ? node.parentElement : null);
                return !!(el && el.closest && el.closest('[contenteditable="false"], .edgeever-image-node, .edgeever-x6-diagram'));
              }

              function recordAnchor(e) {
                try {
                  var editorEl = getEditorEl();
                  if (!editorEl) return;
                  var target = e.target && e.target.nodeType === 1 ? e.target : (e.target ? e.target.parentElement : null);
                  if (!target || !editorEl.contains(target)) return;
                  if (isExcludedTarget(target)) return;
                  if (typeof e.clientX !== 'number' || typeof e.clientY !== 'number') return;
                  var editorRect = editorEl.getBoundingClientRect ? editorEl.getBoundingClientRect() : null;
                  window.__edgenotesAnchor = {
                    x: e.clientX,
                    y: e.clientY,
                    editorTop: editorRect ? editorRect.top : 0,
                    scrollTop: editorEl.scrollTop || 0,
                    ts: Date.now()
                  };
                } catch (_) {}
              }

              document.addEventListener('pointerup', recordAnchor, true);
              document.addEventListener('dblclick', recordAnchor, true);

              function caretRangeAtPoint(pm, x, y) {
                try {
                  var range = null;
                  if (typeof document.caretRangeFromPoint === 'function') {
                    range = document.caretRangeFromPoint(x, y);
                  } else if (typeof document.caretPositionFromPoint === 'function') {
                    var pos = document.caretPositionFromPoint(x, y);
                    if (pos && pos.offsetNode) {
                      range = document.createRange();
                      range.setStart(pos.offsetNode, pos.offset);
                      range.collapse(true);
                    }
                  }
                  if (!range || !pm.contains(range.startContainer) || isInsideNonEditable(range.startContainer)) {
                    return null;
                  }
                  if (!range.collapsed) range.collapse(true);
                  return range;
                } catch (_) {
                  return null;
                }
              }

              function firstVisibleTextRange(pm, viewportTop) {
                try {
                  var walker = document.createTreeWalker(pm, NodeFilter.SHOW_TEXT, null);
                  var firstNonEmpty = null;
                  var node;
                  while ((node = walker.nextNode())) {
                    if (!node.nodeValue || !node.nodeValue.trim()) continue;
                    if (isInsideNonEditable(node)) continue;
                    if (!firstNonEmpty) firstNonEmpty = node;
                    var probe = document.createRange();
                    probe.selectNodeContents(node);
                    var rect = probe.getBoundingClientRect();
                    if (rect && rect.height > 0 && rect.bottom >= viewportTop) {
                      var r = document.createRange();
                      r.setStart(node, 0);
                      r.collapse(true);
                      return r;
                    }
                  }
                  if (firstNonEmpty) {
                    var fallback = document.createRange();
                    fallback.setStart(firstNonEmpty, 0);
                    fallback.collapse(true);
                    return fallback;
                  }
                } catch (_) {}
                return null;
              }

              window.__edgenotesPlaceCaretAtAnchorOrViewport = function (prevScrollTop, isNewEmpty) {
                var targetScroll = isNewEmpty ? 0 : (Number.isFinite(prevScrollTop) ? prevScrollTop : 0);
                var editorEl = getEditorEl();
                if (editorEl) editorEl.scrollTop = targetScroll;
                requestAnimationFrame(function () {
                  var ed1 = getEditorEl();
                  if (ed1) ed1.scrollTop = targetScroll;
                  requestAnimationFrame(function () {
                    try {
                      var ed2 = getEditorEl();
                      if (ed2) ed2.scrollTop = targetScroll;
                      var pm = getPmEl();
                      if (!pm) return;
                      var sel = window.getSelection();
                      var range = null;

                      if (isNewEmpty) {
                        window.__edgenotesAnchor = null;
                        range = document.createRange();
                        range.setStart(pm.firstElementChild || pm, 0);
                        range.collapse(true);
                      } else {
                        var anchor = window.__edgenotesAnchor;
                        window.__edgenotesAnchor = null;
                        var rect = ed2 ? ed2.getBoundingClientRect() : pm.getBoundingClientRect();
                        if (
                          anchor &&
                          typeof anchor.x === 'number' &&
                          typeof anchor.y === 'number' &&
                          (Date.now() - anchor.ts <= 5000) &&
                          Math.abs((anchor.scrollTop || 0) - targetScroll) < 80
                        ) {
                          var deltaTop = rect ? (rect.top - (typeof anchor.editorTop === 'number' ? anchor.editorTop : 0)) : 0;
                          var shiftedY = anchor.y + deltaTop;
                          var clampedY = rect && rect.height > 16
                            ? Math.max(rect.top + 8, Math.min(rect.bottom - 8, shiftedY))
                            : shiftedY;
                          range = caretRangeAtPoint(pm, anchor.x, clampedY);
                        }
                        if (!range && rect) {
                          var px = Math.min(rect.right - 8, rect.left + 28);
                          var ys = [
                            rect.top + 36,
                            rect.top + 72,
                            rect.top + 120,
                            rect.top + rect.height * 0.35
                          ];
                          var fallbackPmRange = null;
                          for (var i = 0; i < ys.length; i++) {
                            var py = ys[i];
                            if (py >= rect.top && py <= rect.bottom) {
                              var candidate = caretRangeAtPoint(pm, px, py);
                              if (candidate) {
                                if (candidate.startContainer !== pm) {
                                  range = candidate;
                                  break;
                                }
                                if (!fallbackPmRange) fallbackPmRange = candidate;
                              }
                            }
                          }
                          if (!range) range = fallbackPmRange;
                        }
                        if (!range) {
                          range = firstVisibleTextRange(pm, rect ? rect.top : 0);
                        }
                        if (!range) {
                          range = document.createRange();
                          range.setStart(pm.firstElementChild || pm, 0);
                          range.collapse(true);
                        }
                      }

                      if (document.activeElement !== pm && typeof pm.focus === 'function') {
                        pm.focus({ preventScroll: true });
                      }
                      if (range && sel) {
                        sel.removeAllRanges();
                        sel.addRange(range);
                      }
                      if (typeof pm.focus === 'function') {
                        pm.focus({ preventScroll: true });
                      }
                      if (ed2) ed2.scrollTop = targetScroll;
                    } catch (_) {}
                  });
                });
              };

              var selTimer = null;
              var lastHasSelection = false;
              var lastCharCount = 0;
              var lastCapturedJson = null;

              function selectionMatchesDom(pmCapturedJson, domText) {
                try {
                  var obj = JSON.parse(pmCapturedJson);
                  var pmNorm = ((obj && (obj.text || obj.markdown)) || '').replace(/\s+/g, '');
                  var domNorm = (domText || '').replace(/\s+/g, '');
                  if (!pmNorm) return false;
                  if (!domNorm) return true;
                  if (pmNorm === domNorm) return true;
                  var pmSample = pmNorm.slice(0, Math.min(8, pmNorm.length));
                  var domSample = domNorm.slice(0, Math.min(8, domNorm.length));
                  return pmNorm.indexOf(domSample) !== -1 || domNorm.indexOf(pmSample) !== -1;
                } catch (_) {
                  return false;
                }
              }

              window.__edgenotesCaptureDomSelectionFallback = function () {
                try {
                  var pm = getPmEl();
                  var sel = window.getSelection();
                  if (!pm || pm.hidden || !sel || sel.rangeCount === 0 || sel.isCollapsed) return null;
                  var range = sel.getRangeAt(0);
                  if (range.collapsed || !pm.contains(range.commonAncestorContainer)) return null;
                  var txt = (sel.toString() || '').trim();
                  if (!txt) return null;
                  return JSON.stringify({ from: -1, to: -1, markdown: txt, text: txt });
                } catch (_) {
                  return null;
                }
              };

              window.__edgenotesCaptureLiveSelection = function (allowCachedFallback) {
                try {
                  var pm = getPmEl();
                  var sel = window.getSelection();
                  var hasDomSel = false;
                  var domText = '';
                  if (pm && !pm.hidden && sel && sel.rangeCount > 0 && !sel.isCollapsed) {
                    var range = sel.getRangeAt(0);
                    if (!range.collapsed && pm.contains(range.commonAncestorContainer)) {
                      domText = (sel.toString() || '').trim();
                      hasDomSel = domText.length > 0;
                    }
                  }
                  if (hasDomSel) {
                    var captured = null;
                    if (window.EdgeEverEditor && typeof window.EdgeEverEditor.captureSelection === 'function') {
                      var pmCaptured = window.EdgeEverEditor.captureSelection();
                      if (pmCaptured) {
                        var isEditorMode = document.body && document.body.classList && document.body.classList.contains('editor-mode');
                        if (isEditorMode || selectionMatchesDom(pmCaptured, domText)) {
                          captured = pmCaptured;
                        }
                      }
                    }
                    if (!captured && typeof window.__edgenotesCaptureDomSelectionFallback === 'function') {
                      captured = window.__edgenotesCaptureDomSelectionFallback();
                    }
                    if (captured) {
                      window.__edgenotesLastCaptured = { raw: captured, ts: Date.now() };
                      return captured;
                    }
                  }
                  if (allowCachedFallback && window.__edgenotesLastCaptured && (Date.now() - window.__edgenotesLastCaptured.ts <= 3000)) {
                    return window.__edgenotesLastCaptured.raw;
                  }
                } catch (_) {}
                return null;
              };

              function emitSelectionState() {
                selTimer = null;
                var hasSelection = false;
                var charCount = 0;
                var capturedJson = null;
                try {
                  var pm = getPmEl();
                  var sel = window.getSelection();
                  if (pm && !pm.hidden && sel && sel.rangeCount > 0 && !sel.isCollapsed) {
                    var range = sel.getRangeAt(0);
                    if (!range.collapsed && pm.contains(range.commonAncestorContainer)) {
                      var normalized = (sel.toString() || '').replace(/\s+/g, ' ').trim();
                      charCount = normalized.length;
                      hasSelection = charCount > 0;
                      if (hasSelection) {
                        capturedJson = window.__edgenotesCaptureLiveSelection(false);
                      }
                    }
                  }
                } catch (_) {
                  hasSelection = false;
                  charCount = 0;
                  capturedJson = null;
                }
                if (hasSelection !== lastHasSelection || charCount !== lastCharCount || (hasSelection && capturedJson !== lastCapturedJson)) {
                  lastHasSelection = hasSelection;
                  lastCharCount = charCount;
                  lastCapturedJson = capturedJson;
                  send({
                    type: 'selectionState',
                    hasSelection: hasSelection,
                    charCount: charCount,
                    capturedJson: capturedJson
                  });
                }
              }

              document.addEventListener('selectionchange', function () {
                if (selTimer) clearTimeout(selTimer);
                selTimer = setTimeout(emitSelectionState, 80);
              });
            })();
            </script>
        """.trimIndent()
    }
}
