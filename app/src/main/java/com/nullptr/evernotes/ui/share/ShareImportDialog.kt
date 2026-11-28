package com.nullptr.evernotes.ui.share

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.nullptr.evernotes.ui.common.ModernTextField
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.nullptr.evernotes.AppContainer
import com.nullptr.evernotes.data.MemoTags
import com.nullptr.evernotes.data.NotesRepository
import com.nullptr.evernotes.data.api.EdgeJson
import com.nullptr.evernotes.data.api.isInbox
import com.nullptr.evernotes.data.session.Session
import com.nullptr.evernotes.data.share.PendingSharePayload
import com.nullptr.evernotes.data.share.RenderedWebPage
import com.nullptr.evernotes.data.share.StagedSharedImage
import com.nullptr.evernotes.data.share.WebClipDraft
import com.nullptr.evernotes.data.share.WebClipper
import com.nullptr.evernotes.data.sync.describe
import com.nullptr.evernotes.editor.ImageCompressor
import com.nullptr.evernotes.ui.common.NotebookPickerSheet
import com.nullptr.evernotes.ui.note.TagPickerSheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File

@Serializable
private data class WebViewClipMessage(
    val status: String = "",
    val title: String = "",
    val contentHtml: String = "",
    val finalUrl: String = "",
    val message: String? = null,
)

internal fun resolveShareImportMissingNotebookError(isLocal: Boolean): String =
    if (isLocal) "暂无可用笔记本，请先在首页新建笔记本" else "暂无可用笔记本，请先同步或新建笔记本"

internal fun resolveShareImportImageProgress(
    isLocal: Boolean,
    isOnline: Boolean,
    indexOneBased: Int,
    total: Int,
): String = when {
    isLocal -> "正在保存图片 ($indexOneBased/$total)…"
    isOnline -> "正在上传图片 ($indexOneBased/$total)…"
    else -> "正在暂存离线图片 ($indexOneBased/$total)…"
}

internal fun resolveShareImportImagesHint(isLocal: Boolean, count: Int): String =
    if (isLocal) "图片（$count 张，保存时自动压缩并保存到本机）" else "图片（$count 张，保存时自动压缩上传）"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareImportDialog(
    payload: PendingSharePayload,
    session: Session,
    container: AppContainer,
    onSaved: (memoId: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isLocalMode = session.isLocal
    val notebooksFlow = remember(session.scope) { container.notes.notebooks(session.scope) }
    val tagsFlow = remember(session.scope) { container.notes.tags(session.scope) }
    val notebooks by notebooksFlow.collectAsState(initial = emptyList())
    val allTags by tagsFlow.collectAsState(initial = emptyList())

    val webUrl = payload.webUrl
    val hasWebUrl = !webUrl.isNullOrBlank()
    val initialAutoClip = remember(payload.id) { WebClipper.shouldAutoClipUrl(payload.text, webUrl) }

    var clipMode by remember(payload.id) { mutableStateOf(initialAutoClip) }
    var clipping by remember(payload.id) { mutableStateOf(false) }
    var useWebViewCapture by remember(payload.id) {
        mutableStateOf(webUrl != null && WebClipper.isWeChatArticle(webUrl))
    }
    var clipTrigger by remember(payload.id) { mutableIntStateOf(0) }
    var clippedDraft by remember(payload.id) { mutableStateOf<WebClipDraft?>(null) }

    var title by remember(payload.id) {
        mutableStateOf(
            payload.subject.orEmpty().ifBlank {
                if (payload.images.isNotEmpty() && payload.text.isNullOrBlank()) "图片分享" else ""
            },
        )
    }
    var bodyMarkdown by remember(payload.id) { mutableStateOf(payload.text.orEmpty()) }
    var selectedTags by remember(payload.id) { mutableStateOf<List<String>>(emptyList()) }
    var selectedNotebookId by remember(payload.id) {
        mutableStateOf(container.uiPreferences.lastNotebookId(session.scope))
    }
    var remainingImages by remember(payload.id) { mutableStateOf(payload.images) }

    var showNotebookPicker by remember { mutableStateOf(false) }
    var showTagPicker by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var saveStatus by remember { mutableStateOf<String?>(null) }
    var saveError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(notebooks) {
        if (notebooks.isEmpty()) return@LaunchedEffect
        val valid = selectedNotebookId != null && notebooks.any { it.id == selectedNotebookId }
        if (!valid) {
            selectedNotebookId = notebooks.firstOrNull { it.isInbox() }?.id ?: notebooks.first().id
        }
    }

    LaunchedEffect(payload.id, clipMode, clipTrigger) {
        if (!clipMode || webUrl == null) {
            clipping = false
            return@LaunchedEffect
        }
        val cached = clippedDraft
        if (cached != null && clipTrigger == 0) {
            title = cached.title
            bodyMarkdown = cached.contentMarkdown
            selectedTags = MemoTags.normalize(cached.tags)
            clipping = false
            return@LaunchedEffect
        }
        if (useWebViewCapture) {
            clipping = true
            return@LaunchedEffect
        }
        clipping = true
        val draft = WebClipper.fetchAndClip(webUrl, container.http)
        clippedDraft = draft
        title = draft.title
        bodyMarkdown = draft.contentMarkdown
        selectedTags = MemoTags.normalize(draft.tags)
        clipping = false
    }

    val selectedNotebookName = notebooks.firstOrNull { it.id == selectedNotebookId }?.name
        ?: "默认笔记本"

    Dialog(
        onDismissRequest = { if (!saving) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    navigationIcon = {
                        IconButton(enabled = !saving, onClick = onDismiss) {
                            Icon(Icons.Default.Close, contentDescription = "取消")
                        }
                    },
                    title = { Text(if (hasWebUrl && clipMode) "网页剪藏" else "保存到 EdgeNotes") },
                    actions = {
                        TextButton(
                            enabled = !saving && !clipping,
                            onClick = {
                                val targetNb = selectedNotebookId
                                    ?: notebooks.firstOrNull { it.isInbox() }?.id
                                    ?: notebooks.firstOrNull()?.id
                                if (targetNb == null) {
                                    saveError = resolveShareImportMissingNotebookError(isLocalMode)
                                    return@TextButton
                                }
                                if (title.isBlank() && bodyMarkdown.isBlank() && remainingImages.isEmpty()) {
                                    saveError = "分享内容为空"
                                    return@TextButton
                                }
                                saving = true
                                saveError = null
                                scope.launch {
                                    try {
                                        saveStatus = "正在创建笔记…"
                                        val created = container.notes.createLocalMemo(
                                            scope = session.scope,
                                            notebookId = targetNb,
                                            title = title,
                                            contentMarkdown = bodyMarkdown,
                                            tags = selectedTags,
                                        )
                                        var currentMemoId = created.id
                                        if (remainingImages.isNotEmpty()) {
                                            val compress = container.uiPreferences.compressImages.value
                                            val isOnline = !isLocalMode && NotesRepository.isNetworkLikelyAvailable(context)
                                            val imageMarkdown = mutableListOf<String>()
                                            for ((index, img) in remainingImages.withIndex()) {
                                                saveStatus = "正在处理图片 (${index + 1}/${remainingImages.size})…"
                                                val prepared = ImageCompressor.prepareImageFromFile(
                                                    file = img.file,
                                                    displayName = img.filename,
                                                    mimeTypeHint = img.mimeType,
                                                    compressEnabled = compress,
                                                    stagingDir = container.resourceCache.stagingDir,
                                                )
                                                saveStatus = resolveShareImportImageProgress(
                                                    isLocal = isLocalMode,
                                                    isOnline = isOnline,
                                                    indexOneBased = index + 1,
                                                    total = remainingImages.size,
                                                )
                                                val inserted = container.notes.uploadOrStageResource(
                                                    session = session,
                                                    memoId = currentMemoId,
                                                    prepared = prepared,
                                                    isOnline = isOnline,
                                                ) { _, _ -> }
                                                currentMemoId = inserted.resolvedMemoId
                                                val escapedAlt = inserted.filename
                                                    .replace("[", "\\[")
                                                    .replace("]", "\\]")
                                                imageMarkdown += "![$escapedAlt](${inserted.url})"
                                            }
                                            val mergedBody = listOf(bodyMarkdown.trimEnd(), imageMarkdown.joinToString("\n\n"))
                                                .filter { it.isNotEmpty() }
                                                .joinToString("\n\n")
                                            container.notes.saveLocal(
                                                scope = session.scope,
                                                memoId = currentMemoId,
                                                title = title,
                                                markdown = mergedBody,
                                                contentJson = null,
                                            )
                                        }
                                        if (!isLocalMode) {
                                            container.sync.requestSync(200)
                                        }
                                        onSaved(currentMemoId)
                                    } catch (e: Throwable) {
                                        saving = false
                                        saveStatus = null
                                        saveError = describe(e)
                                    }
                                }
                            },
                        ) {
                            Text(if (saving) "保存中…" else "保存")
                        }
                    },
                )
            },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                if (clipMode && clipping && useWebViewCapture && webUrl != null) {
                    WebClipCaptureHost(
                        url = webUrl,
                        triggerSeq = clipTrigger,
                        onCaptured = { page ->
                            val draft = WebClipper.buildRendered(webUrl, page)
                            clippedDraft = draft
                            title = draft.title
                            bodyMarkdown = draft.contentMarkdown
                            selectedTags = MemoTags.normalize(draft.tags)
                            clipping = false
                        },
                        onFailed = {
                            val draft = WebClipper.fallback(webUrl)
                            clippedDraft = draft
                            title = draft.title
                            bodyMarkdown = draft.contentMarkdown
                            selectedTags = MemoTags.normalize(draft.tags)
                            clipping = false
                        },
                    )
                }

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .imePadding()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    if (clipping || saving) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(6.dp))
                        Text(
                            saveStatus ?: "正在抓取网页正文…",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.height(8.dp))
                    }

                    saveError?.let {
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                        ) {
                            Text(
                                it,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(10.dp),
                            )
                        }
                    }

                    if (hasWebUrl && webUrl != null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = clipMode,
                                enabled = !saving,
                                onClick = {
                                    clipTrigger = 0
                                    clipMode = true
                                },
                                leadingIcon = { Icon(Icons.Default.Language, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                label = { Text("网页剪藏") },
                            )
                            FilterChip(
                                selected = !clipMode,
                                enabled = !saving,
                                onClick = {
                                    clipMode = false
                                    clipping = false
                                    title = payload.subject.orEmpty()
                                    bodyMarkdown = payload.text.orEmpty()
                                    selectedTags = emptyList()
                                },
                                label = { Text("仅保存文字") },
                            )
                        }
                        if (clipMode && clippedDraft?.isFallback == true && !clipping) {
                            Spacer(Modifier.height(6.dp))
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                ) {
                                    Text(
                                        "静态抓取未能提取正文，可尝试页面渲染抓取。",
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(
                                        enabled = !saving,
                                        onClick = {
                                            useWebViewCapture = true
                                            clipTrigger += 1
                                        },
                                    ) {
                                        Text("渲染抓取")
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        AssistChip(
                            onClick = { if (!saving) showNotebookPicker = true },
                            leadingIcon = { Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            label = { Text(selectedNotebookName) },
                        )
                        AssistChip(
                            onClick = { if (!saving) showTagPicker = true },
                            leadingIcon = { Icon(Icons.Default.Tag, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            label = {
                                Text(
                                    if (selectedTags.isEmpty()) "添加标签"
                                    else selectedTags.joinToString(" ") { "#$it" },
                                )
                            },
                        )
                    }

                    Spacer(Modifier.height(10.dp))

                    ModernTextField(
                        value = title,
                        onValueChange = { title = it.take(160) },
                        label = "标题",
                        singleLine = true,
                        enabled = !saving,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    if (remainingImages.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        Text(
                            resolveShareImportImagesHint(isLocalMode, remainingImages.size),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(remainingImages, key = { it.id }) { item ->
                                SharedImageThumbnailCard(
                                    image = item,
                                    canRemove = !saving,
                                    onRemove = {
                                        remainingImages = remainingImages.filterNot { it.id == item.id }
                                    },
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))

                    ModernTextField(
                        value = bodyMarkdown,
                        onValueChange = { bodyMarkdown = it },
                        label = "正文 (Markdown)",
                        enabled = !saving,
                        minLines = 8,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }

    if (showNotebookPicker) {
        NotebookPickerSheet(
            title = "保存到笔记本",
            notebooks = notebooks,
            selectedNotebookId = selectedNotebookId,
            onSelect = { nb -> selectedNotebookId = nb.id },
            onDismiss = { showNotebookPicker = false },
        )
    }

    if (showTagPicker) {
        TagPickerSheet(
            initialTags = selectedTags,
            allTags = allTags,
            onConfirm = { tags -> selectedTags = tags },
            onDismiss = { showTagPicker = false },
        )
    }
}

@Composable
private fun SharedImageThumbnailCard(
    image: StagedSharedImage,
    canRemove: Boolean,
    onRemove: () -> Unit,
) {
    val bitmap by produceState<Bitmap?>(initialValue = null, key1 = image.file.absolutePath) {
        value = withContext(Dispatchers.IO) { decodeThumbnail(image.file, 240) }
    }
    Box(modifier = Modifier.size(92.dp)) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            tonalElevation = 1.dp,
            modifier = Modifier.fillMaxSize(),
        ) {
            val bmp = bitmap
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = image.filename,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                }
            }
        }
        if (canRemove) {
            Surface(
                color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.65f),
                shape = CircleShape,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp)
                    .size(22.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onRemove),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = "移除图片",
                        tint = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
    }
}

private fun decodeThumbnail(file: File, targetPx: Int): Bitmap? {
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, opts)
    if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
    var sample = 1
    while (maxOf(opts.outWidth / sample, opts.outHeight / sample) > targetPx * 2) {
        sample *= 2
    }
    val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
    return BitmapFactory.decodeFile(file.absolutePath, decodeOpts)
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun WebClipCaptureHost(
    url: String,
    triggerSeq: Int,
    onCaptured: (RenderedWebPage) -> Unit,
    onFailed: (String) -> Unit,
) {
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    var settled by remember(url, triggerSeq) { mutableStateOf(false) }

    LaunchedEffect(url, triggerSeq) {
        delay(20_000L)
        if (!settled) {
            settled = true
            onFailed("网页加载超时")
        }
    }

    AndroidView(
        factory = { ctx ->
            WebView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(1, 1)
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.setSupportMultipleWindows(false)

                val bridge = object {
                    @JavascriptInterface
                    fun postResult(jsonStr: String) {
                        mainHandler.post {
                            if (settled) return@post
                            val parsed = runCatching {
                                EdgeJson.decodeFromString(WebViewClipMessage.serializer(), jsonStr)
                            }.getOrNull()
                            if (parsed == null) {
                                settled = true
                                onFailed("网页内容解析失败")
                                return@post
                            }
                            if (parsed.status == "captured" && parsed.contentHtml.isNotBlank()) {
                                settled = true
                                onCaptured(
                                    RenderedWebPage(
                                        title = parsed.title,
                                        contentHtml = parsed.contentHtml,
                                        finalUrl = parsed.finalUrl.ifBlank { url },
                                    ),
                                )
                            } else {
                                settled = true
                                onFailed(parsed.message ?: "未找到可剪藏的正文")
                            }
                        }
                    }
                }
                addJavascriptInterface(bridge, "edgeNotesClip")
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, loadedUrl: String?) {
                        if (!settled) {
                            view.evaluateJavascript(WebClipper.WECHAT_CAPTURE_JS, null)
                        }
                    }

                    override fun onReceivedError(
                        view: WebView,
                        request: WebResourceRequest,
                        error: WebResourceError,
                    ) {
                        if (request.isForMainFrame && !settled) {
                            settled = true
                            onFailed(error.description?.toString() ?: "网页加载失败")
                        }
                    }
                }
                loadUrl(url)
            }
        },
        update = { view ->
            if (view.url != url) {
                view.loadUrl(url)
            }
        },
        onRelease = { view ->
            view.stopLoading()
            view.removeJavascriptInterface("edgeNotesClip")
            view.destroy()
        },
        modifier = Modifier.size(1.dp).alpha(0f),
    )
}
