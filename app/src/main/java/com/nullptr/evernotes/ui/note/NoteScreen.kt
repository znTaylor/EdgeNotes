package com.nullptr.evernotes.ui.note

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nullptr.evernotes.AppContainer
import com.nullptr.evernotes.BuildConfig
import com.nullptr.evernotes.data.LocalWorkspaceRules
import com.nullptr.evernotes.data.db.OutboxEntity
import com.nullptr.evernotes.editor.AiEditorSelection
import com.nullptr.evernotes.editor.EditorContentSource
import com.nullptr.evernotes.editor.EditorSelectionState
import com.nullptr.evernotes.editor.ImageExportBuffer
import com.nullptr.evernotes.editor.NoteEditorView
import com.nullptr.evernotes.editor.NoteWordCount
import com.nullptr.evernotes.editor.ResourceDocumentCodec
import com.nullptr.evernotes.editor.ResourceTarget
import com.nullptr.evernotes.i18n.AppI18n
import com.nullptr.evernotes.i18n.LocalAppLanguage
import com.nullptr.evernotes.i18n.tr
import com.nullptr.evernotes.outliner.MindMapView
import com.nullptr.evernotes.outliner.OutlineTextSelection
import com.nullptr.evernotes.outliner.OutlinerEditorView
import com.nullptr.evernotes.ui.common.ConflictResolutionDialog
import com.nullptr.evernotes.ui.common.ModernBanner
import com.nullptr.evernotes.ui.common.ModernSearchField
import com.nullptr.evernotes.ui.common.ModernTextField
import com.nullptr.evernotes.ui.common.NotebookPickerSheet
import com.nullptr.evernotes.ui.common.displayTitle
import com.nullptr.evernotes.ui.common.formatRelative
import com.nullptr.evernotes.ui.theme.LocalDarkTheme
import com.nullptr.evernotes.ui.theme.LocalEditorThemeStyle
import com.nullptr.evernotes.ui.theme.LocalNoteFontFamily
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

private data class ImagePreviewState(val source: String, val alt: String)
private data class PdfPreviewState(val file: File, val filename: String)

internal fun resolveNotePermanentDeleteMessage(isLocal: Boolean): String =
    if (isLocal) {
        AppI18n.t(
            "彻底删除后无法恢复，确定删除吗？",
            "This note will be permanently deleted and cannot be recovered. Delete?",
        )
    } else {
        AppI18n.t(
            "彻底删除后无法恢复（需联网），确定删除吗？",
            "This note will be permanently deleted and cannot be recovered (requires internet). Delete?",
        )
    }

internal fun resolveNoteMissingMessage(isLocal: Boolean): String =
    if (isLocal) {
        AppI18n.t("找不到这条笔记。", "This note could not be found.")
    } else {
        AppI18n.t("本地没有这条笔记，请先同步。", "This note is not on this device. Please sync first.")
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NoteScreen(
    vm: NoteViewModel,
    container: AppContainer,
    onBack: () -> Unit,
    onOpenNote: (String) -> Unit = {},
    onOpenCompanion: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val dark = LocalDarkTheme.current
    val editorTheme = LocalEditorThemeStyle.current
    val appLang = LocalAppLanguage.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val activeSession by container.sessions.session.collectAsState()
    val caps = remember(activeSession) { LocalWorkspaceRules.capabilitiesFor(activeSession) }
    val isLocalMode = activeSession?.isLocal == true
    val request by vm.request.collectAsState()
    val notebooks by vm.notebooks.collectAsState()
    val allTags by vm.allTags.collectAsState()
    val outboxItem by vm.outboxItem.collectAsState()

    var editorView by remember { mutableStateOf<NoteEditorView?>(null) }
    var ready by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmPermanentDelete by remember { mutableStateOf(false) }

    var showInsertSheet by remember { mutableStateOf(false) }
    var showNotebookPicker by remember { mutableStateOf(false) }
    var showTagPicker by remember { mutableStateOf(false) }
    var showRevisions by remember { mutableStateOf(false) }
    var showSaveTemplateDialog by remember { mutableStateOf(false) }
    var showAiSheet by remember { mutableStateOf(false) }
    var aiSheetSourceMarkdown by remember { mutableStateOf("") }
    var aiSheetSelection by remember { mutableStateOf<AiEditorSelection?>(null) }
    var aiSheetOutlinerSelection by remember { mutableStateOf<OutlineTextSelection?>(null) }
    var recentOutlineSelection by remember { mutableStateOf<Pair<OutlineTextSelection, Long>?>(null) }
    var richSelectionState by remember { mutableStateOf(EditorSelectionState()) }
    var firstVisibleOutlineNodeId by remember { mutableStateOf<String?>(null) }
    var openingAi by remember { mutableStateOf(false) }
    var imagePreview by remember { mutableStateOf<ImagePreviewState?>(null) }
    var pdfPreview by remember { mutableStateOf<PdfPreviewState?>(null) }
    var activeResourceTarget by remember { mutableStateOf<ResourceTarget?>(null) }
    var pendingCameraPath by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingSaveAsFile by remember { mutableStateOf<Pair<File, String>?>(null) }
    var pendingSaveMarkdown by remember { mutableStateOf<Pair<String, String>?>(null) }

    var showSearchBar by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var searchMatchIndex by remember { mutableIntStateOf(0) }
    var searchMatchCount by remember { mutableIntStateOf(0) }
    var revealedOutlineNodeId by remember { mutableStateOf<String?>(null) }

    var showShareSheet by remember { mutableStateOf(false) }
    var shareMarkdownSnapshot by remember { mutableStateOf("") }
    val imageExportBuffer = remember { ImageExportBuffer() }
    var exportingImage by remember { mutableStateOf(false) }
    var imageExportResult by remember { mutableStateOf<ImageExportBuffer.Result?>(null) }
    var pendingImageIntent by remember { mutableStateOf(ExportImageIntent.Share) }

    var showVoiceSheet by remember { mutableStateOf(false) }
    var showConflictDialog by remember { mutableStateOf(false) }

    val currentVm by rememberUpdatedState(vm)

    suspend fun takeRichSnapshot(): Pair<String, String>? =
        if (currentVm.viewMode == NoteViewMode.RichText) editorView?.snapshot() else null

    val outlinerSearchMatches = remember(vm.viewMode, vm.outlineState.doc, searchQuery, showSearchBar) {
        if (vm.viewMode == NoteViewMode.Outliner && showSearchBar && searchQuery.isNotBlank()) {
            vm.outlineController.matchingNodeIds(searchQuery)
        } else {
            emptyList()
        }
    }

    LaunchedEffect(vm.viewMode, showSearchBar, outlinerSearchMatches) {
        if (vm.viewMode == NoteViewMode.Outliner) {
            if (showSearchBar && searchQuery.isNotBlank()) {
                searchMatchCount = outlinerSearchMatches.size
                val clamped = if (outlinerSearchMatches.isEmpty()) 0 else searchMatchIndex.coerceIn(0, outlinerSearchMatches.lastIndex)
                searchMatchIndex = clamped
                outlinerSearchMatches.getOrNull(clamped)?.let { vm.revealOutlinerNode(it) }
            } else {
                searchMatchCount = 0
                searchMatchIndex = 0
            }
        }
    }

    LaunchedEffect(revealedOutlineNodeId) {
        if (revealedOutlineNodeId != null) {
            delay(1800)
            revealedOutlineNodeId = null
        }
    }

    fun insertSelectedImages(uris: List<Uri>) {
        if (uris.isEmpty()) return
        currentVm.insertImages(
            context = context,
            uris = uris,
            editorInsert = { src, alt -> editorView?.insertImage(src, alt) == true },
            editorGroup = { sources -> editorView?.groupImages(sources) == true },
            takeSnapshot = { takeRichSnapshot() },
        )
    }

    val takePictureLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val path = pendingCameraPath
        pendingCameraPath = null
        if (success && path != null) {
            val file = File(path)
            if (file.isFile && file.length() > 0L) {
                val uri = FileProvider.getUriForFile(context, "${BuildConfig.APPLICATION_ID}.fileprovider", file)
                insertSelectedImages(listOf(uri))
            }
        } else if (path != null) {
            File(path).delete()
        }
    }

    val pickMediaLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(20),
    ) { uris ->
        insertSelectedImages(uris)
    }

    val fallbackPickImagesLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetMultipleContents(),
    ) { uris ->
        insertSelectedImages(uris)
    }

    val pickFileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            currentVm.insertAttachment(
                context = context,
                uri = uri,
                takeSnapshot = { takeRichSnapshot() },
            )
        }
    }

    val saveAsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val pending = pendingSaveAsFile
        pendingSaveAsFile = null
        if (uri != null && pending != null) {
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            pending.first.inputStream().use { input -> input.copyTo(out) }
                        } ?: error(AppI18n.t("无法写入目标文件", "Unable to write target file"))
                    }
                }.onSuccess {
                    Toast.makeText(
                        context,
                        AppI18n.t("已保存：${pending.second}", "Saved: ${pending.second}"),
                        Toast.LENGTH_SHORT,
                    ).show()
                }.onFailure {
                    Toast.makeText(
                        context,
                        AppI18n.t("保存失败：${it.message}", "Save failed: ${it.message}"),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }
    }

    val saveMarkdownLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/markdown"),
    ) { uri ->
        val pending = pendingSaveMarkdown
        pendingSaveMarkdown = null
        if (uri != null && pending != null) {
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(pending.second.toByteArray(Charsets.UTF_8))
                        } ?: error(AppI18n.t("无法写入目标文件", "Unable to write target file"))
                    }
                }.onSuccess {
                    Toast.makeText(
                        context,
                        AppI18n.t("已导出：${pending.first}", "Exported: ${pending.first}"),
                        Toast.LENGTH_SHORT,
                    ).show()
                }.onFailure {
                    Toast.makeText(
                        context,
                        AppI18n.t("导出失败：${it.message}", "Export failed: ${it.message}"),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }
    }

    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }
    LaunchedEffect(Unit) {
        vm.notices.collect { notice ->
            val result = snackbar.showSnackbar(
                message = notice.message,
                actionLabel = notice.actionLabel,
                withDismissAction = true,
            )
            if (result == SnackbarResult.ActionPerformed) {
                when (notice.action) {
                    NoticeAction.UndoAi -> vm.undoLastAiApply(
                        editorUndo = { vm.viewMode == NoteViewMode.RichText && editorView?.undo() == true },
                        takeSnapshot = { takeRichSnapshot() },
                    )
                    NoticeAction.OpenCreatedNote -> notice.targetMemoId?.let(onOpenNote)
                    null -> Unit
                }
            }
        }
    }

    val noteFont by container.noteFonts.selected.collectAsState()
    val noteFamily = LocalNoteFontFamily.current
    LaunchedEffect(noteFont, ready) {
        if (ready) editorView?.setNoteFont(noteFont)
    }
    LaunchedEffect(editorTheme, ready) {
        if (ready) editorView?.setThemeStyle(editorTheme)
    }

    LaunchedEffect(vm.viewMode, vm.currentMemoId, vm.editing) {
        richSelectionState = EditorSelectionState()
        recentOutlineSelection = null
        if (vm.viewMode != NoteViewMode.Outliner) {
            firstVisibleOutlineNodeId = null
        }
    }

    // Push mode and content whenever the request changes, the editor becomes ready, or language changes.
    val editorPlaceholder = tr("开始输入…", "Start typing…")
    LaunchedEffect(request?.seq, ready, appLang) {
        val view = editorView ?: return@LaunchedEffect
        val req = request ?: return@LaunchedEffect
        if (!ready) return@LaunchedEffect
        richSelectionState = EditorSelectionState()
        if (req.mode == EditorContentSource.Mode.Editor) {
            view.setThemeStyle(editorTheme)
            view.setNoteFont(container.noteFonts.selected.value)
            view.enterEditorPreservingPosition(
                decision = req.decision,
                dark = dark,
                placeholder = editorPlaceholder,
                isNewEmptyNote = currentVm.memo?.contentMarkdown.isNullOrBlank(),
                locale = appLang.apiLocale,
            )
            view.requestFocus()
        } else {
            view.configure(req.mode, dark, editorPlaceholder, locale = appLang.apiLocale)
            view.setThemeStyle(editorTheme)
            view.setNoteFont(container.noteFonts.selected.value)
            view.setContent(req.decision)
        }
        if (showSearchBar && searchQuery.isNotBlank()) {
            view.search(searchQuery, searchMatchIndex)
        }
    }

    fun leave() {
        if (leaving) return
        if (vm.uploadProgress != null) {
            vm.showMessage(AppI18n.t("正在处理附件，请稍候…", "Processing attachment, please wait…"))
            return
        }
        richSelectionState = EditorSelectionState()
        leaving = true
        scope.launch {
            val snapshot = if (vm.editing) takeRichSnapshot() else null
            vm.onLeave(snapshot)
            onBack()
        }
    }

    fun toggleSearchBar() {
        if (showSearchBar) {
            showSearchBar = false
            searchQuery = ""
            searchMatchIndex = 0
            searchMatchCount = 0
            if (vm.viewMode == NoteViewMode.RichText) {
                editorView?.search("", 0)
            }
        } else {
            showSearchBar = true
        }
    }

    BackHandler {
        if (vm.uploadProgress != null) {
            vm.showMessage(AppI18n.t("正在处理附件，请稍候…", "Processing attachment, please wait…"))
        } else if (showSearchBar) {
            toggleSearchBar()
        } else if (vm.viewMode == NoteViewMode.Outliner && vm.outlineController.zoomOut()) {
            // Stepped back one breadcrumb zoom level inside Outliner.
        } else if (vm.editing) {
            scope.launch { vm.finishEditing(takeRichSnapshot()) }
        } else {
            leave()
        }
    }

    // Save when the app goes to the background while editing or after MindMap quick-edits.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                val needsSave = currentVm.editing ||
                    (currentVm.viewMode != NoteViewMode.RichText && currentVm.outlineState.dirty)
                if (needsSave) {
                    scope.launch {
                        val snapshot = if (currentVm.editing) takeRichSnapshot() else null
                        currentVm.saveInBackground(snapshot)
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val memo = vm.memo
    val isTrashed = memo?.isDeleted == true
    val isLocalUnsynced = memo?.id?.startsWith("local:") == true

    fun openRevisions() {
        if (!caps.revisions) return
        if (isLocalUnsynced) {
            vm.showMessage(
                AppI18n.t(
                    "本地草稿尚未同步到服务器，暂无历史版本",
                    "Local drafts must be synced before revision history is available",
                ),
            )
        } else {
            showRevisions = true
        }
    }

    fun openAiAssistant(
        preferSelection: Boolean = false,
        preCapturedOutlineSelection: OutlineTextSelection? = null,
    ) {
        val activeVm = currentVm
        val activeMemo = activeVm.memo
        if (!LocalWorkspaceRules.capabilitiesFor(activeVm.currentSession).aiAssistant) return
        if (openingAi || activeMemo == null || activeMemo.isDeleted) return
        openingAi = true
        scope.launch {
            try {
                val outSel = if (activeVm.viewMode == NoteViewMode.Outliner && activeVm.editing) {
                    val now = System.currentTimeMillis()
                    activeVm.outlineController.currentTextSelection()
                        ?: preCapturedOutlineSelection
                        ?: recentOutlineSelection?.takeIf { now - it.second in 0L..3000L }?.first
                } else {
                    null
                }
                aiSheetOutlinerSelection = outSel
                val sel = if (outSel != null) {
                    AiEditorSelection(
                        from = outSel.start,
                        to = outSel.end,
                        markdown = outSel.text,
                        text = outSel.text,
                    )
                } else if (activeVm.viewMode == NoteViewMode.RichText) {
                    editorView?.captureSelection()
                } else {
                    null
                }
                if (preferSelection && sel == null) {
                    Toast.makeText(
                        context,
                        AppI18n.t("未检测到有效选区，已转为整篇笔记", "No valid selection detected; using entire note"),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
                val md = activeVm.currentMarkdownForAi { takeRichSnapshot() }
                aiSheetSelection = sel
                aiSheetSourceMarkdown = md
                showAiSheet = true
            } finally {
                openingAi = false
            }
        }
    }
    val currentOpenAiAssistant by rememberUpdatedState<(Boolean) -> Unit>({ prefer -> openAiAssistant(prefer) })

    fun openShareSheet() {
        if (memo == null || isTrashed) return
        scope.launch {
            shareMarkdownSnapshot = vm.currentMarkdownForAi { takeRichSnapshot() }
            showShareSheet = true
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
                navigationIcon = {
                    IconButton(onClick = ::leave) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tr("返回", "Back")) }
                },
                title = {
                    if (memo != null && !vm.missing) {
                        NoteViewModePill(
                            selected = vm.viewMode,
                            enabled = !leaving && vm.uploadProgress == null && !vm.switchingMode,
                            dark = dark,
                            onSelect = { target ->
                                if (target != vm.viewMode && !vm.switchingMode) {
                                    if (target == NoteViewMode.MindMap && showSearchBar) {
                                        toggleSearchBar()
                                    } else if (vm.viewMode == NoteViewMode.RichText && showSearchBar) {
                                        editorView?.search("", 0)
                                    }
                                    if (target != NoteViewMode.Outliner) {
                                        revealedOutlineNodeId = null
                                    }
                                    vm.switchViewMode(target) { takeRichSnapshot() }
                                }
                            },
                        )
                    }
                },
                actions = {
                    if (vm.viewMode == NoteViewMode.MindMap) {
                        if (memo != null) {
                            IconButton(
                                onClick = {
                                    if (!vm.switchingMode) {
                                        vm.switchViewMode(NoteViewMode.Outliner) { null }
                                        showSearchBar = true
                                    }
                                },
                                enabled = !leaving && vm.uploadProgress == null && !vm.switchingMode,
                                modifier = Modifier.size(40.dp),
                            ) {
                                Icon(Icons.Default.Search, contentDescription = tr("页内查找", "Find in note"))
                            }
                            if (!isTrashed && caps.aiAssistant) {
                                IconButton(
                                    onClick = { openAiAssistant() },
                                    enabled = !openingAi && !vm.switchingMode,
                                    modifier = Modifier.size(40.dp),
                                ) {
                                    Icon(Icons.Default.AutoAwesome, contentDescription = tr("AI 助手", "AI Assistant"))
                                }
                            }
                        }
                    } else if (vm.editing) {
                        if (memo != null && !isTrashed && caps.aiAssistant) {
                            IconButton(
                                onClick = { openAiAssistant() },
                                enabled = !openingAi && vm.uploadProgress == null && !vm.switchingMode,
                                modifier = Modifier.size(40.dp),
                            ) {
                                Icon(Icons.Default.AutoAwesome, contentDescription = tr("AI 助手", "AI Assistant"))
                            }
                        }
                        if (vm.viewMode == NoteViewMode.RichText) {
                            IconButton(
                                onClick = { showInsertSheet = true },
                                enabled = vm.uploadProgress == null && !vm.switchingMode,
                                modifier = Modifier.size(40.dp),
                            ) {
                                Icon(Icons.Default.AttachFile, contentDescription = tr("插入图片或附件", "Insert image or attachment"))
                            }
                        } else if (!isTrashed && caps.voiceTranscription) {
                            IconButton(
                                onClick = { showVoiceSheet = true },
                                enabled = vm.uploadProgress == null && !vm.switchingMode,
                                modifier = Modifier.size(40.dp),
                            ) {
                                Icon(Icons.Default.Mic, contentDescription = tr("语音速记", "Voice note"))
                            }
                        }
                        IconButton(
                            onClick = { scope.launch { vm.finishEditing(takeRichSnapshot()) } },
                            enabled = vm.uploadProgress == null && !vm.switchingMode,
                            modifier = Modifier.size(40.dp),
                        ) {
                            Icon(Icons.Default.Check, contentDescription = tr("完成", "Done"))
                        }
                    } else if (memo != null) {
                        val searchEnabled = !vm.switchingMode && (vm.viewMode != NoteViewMode.RichText || ready)
                        IconButton(
                            onClick = ::toggleSearchBar,
                            enabled = searchEnabled,
                            modifier = Modifier.size(40.dp),
                        ) {
                            Icon(Icons.Default.Search, contentDescription = tr("页内查找", "Find in note"))
                        }
                        if (!isTrashed) {
                            if (caps.aiAssistant) {
                                IconButton(
                                    onClick = { openAiAssistant() },
                                    enabled = !openingAi && !vm.switchingMode,
                                    modifier = Modifier.size(40.dp),
                                ) {
                                    Icon(Icons.Default.AutoAwesome, contentDescription = tr("AI 助手", "AI Assistant"))
                                }
                            }
                            IconButton(
                                onClick = {
                                    vm.startEditing(
                                        preferredOutlineNodeId = if (vm.viewMode == NoteViewMode.Outliner) {
                                            firstVisibleOutlineNodeId
                                        } else {
                                            null
                                        },
                                    )
                                },
                                enabled = vm.readOnlyReason == null && !vm.switchingMode,
                                modifier = Modifier.size(40.dp),
                            ) {
                                Icon(Icons.Default.Edit, contentDescription = tr("编辑", "Edit"))
                            }
                        }
                    }
                    if (memo != null) {
                        Box {
                            IconButton(
                                onClick = { menu = true },
                                modifier = Modifier.size(40.dp),
                            ) { Icon(Icons.Default.MoreVert, contentDescription = tr("更多", "More")) }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                if (isTrashed) {
                                    DropdownMenuItem(
                                        text = { Text(tr("恢复笔记", "Restore note")) },
                                        onClick = { menu = false; vm.restoreFromTrash() },
                                    )
                                    if (caps.revisions) {
                                        DropdownMenuItem(
                                            text = { Text(tr("历史版本", "Revision history")) },
                                            onClick = { menu = false; openRevisions() },
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = { Text(tr("彻底删除", "Delete permanently"), color = MaterialTheme.colorScheme.error) },
                                        onClick = { menu = false; confirmPermanentDelete = true },
                                    )
                                } else {
                                    if (vm.editing && vm.viewMode != NoteViewMode.MindMap) {
                                        val searchEnabled = !vm.switchingMode && (vm.viewMode != NoteViewMode.RichText || ready)
                                        DropdownMenuItem(
                                            text = { Text(tr("页内查找", "Find in note")) },
                                            enabled = searchEnabled,
                                            onClick = { menu = false; toggleSearchBar() },
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                if (caps.publicShareLink) tr("分享与导出", "Share & export")
                                                else tr("导出笔记", "Export note"),
                                            )
                                        },
                                        onClick = { menu = false; openShareSheet() },
                                    )
                                    if (caps.voiceTranscription) {
                                        DropdownMenuItem(
                                            text = { Text(tr("语音速记", "Voice note")) },
                                            onClick = { menu = false; showVoiceSheet = true },
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = { Text(if (memo.isPinned) tr("取消置顶", "Unpin") else tr("置顶", "Pin")) },
                                        onClick = { menu = false; vm.togglePin() },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(tr("移动到笔记本", "Move to notebook")) },
                                        onClick = { menu = false; showNotebookPicker = true },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(tr("编辑标签", "Edit tags")) },
                                        onClick = { menu = false; showTagPicker = true },
                                    )
                                    if (caps.revisions) {
                                        DropdownMenuItem(
                                            text = { Text(tr("历史版本", "Revision history")) },
                                            onClick = { menu = false; openRevisions() },
                                        )
                                    }
                                    if (caps.cloudTemplates && !isLocalUnsynced) {
                                        DropdownMenuItem(
                                            text = { Text(tr("存为模板", "Save as template")) },
                                            onClick = { menu = false; showSaveTemplateDialog = true },
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = { Text(tr("删除", "Delete")) },
                                        onClick = { menu = false; confirmDelete = true },
                                    )
                                }
                            }
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
            if (showSearchBar) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 8.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                    ) {
                        ModernSearchField(
                            value = searchQuery,
                            onValueChange = { q ->
                                searchQuery = q
                                searchMatchIndex = 0
                                if (vm.viewMode == NoteViewMode.Outliner) {
                                    if (q.isBlank()) {
                                        searchMatchCount = 0
                                    } else {
                                        val matches = vm.outlineController.matchingNodeIds(q)
                                        searchMatchCount = matches.size
                                        matches.firstOrNull()?.let { vm.revealOutlinerNode(it) }
                                    }
                                } else {
                                    if (q.isBlank()) {
                                        searchMatchCount = 0
                                        editorView?.search("", 0)
                                    } else {
                                        editorView?.search(q, 0)
                                    }
                                }
                            },
                            placeholder = tr("在笔记内查找…", "Find in note…"),
                            modifier = Modifier.weight(1f),
                        )
                        if (searchQuery.isNotBlank()) {
                            Spacer(Modifier.width(6.dp))
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            ) {
                                Text(
                                    text = if (searchMatchCount > 0) "${searchMatchIndex + 1}/$searchMatchCount" else "0/0",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                        }
                        IconButton(
                            enabled = searchMatchCount > 0,
                            onClick = {
                                if (vm.viewMode == NoteViewMode.Outliner) {
                                    val count = outlinerSearchMatches.size
                                    if (count > 0) {
                                        val prev = (searchMatchIndex - 1 + count) % count
                                        searchMatchIndex = prev
                                        vm.revealOutlinerNode(outlinerSearchMatches[prev])
                                    }
                                } else {
                                    val prev = (searchMatchIndex - 1 + searchMatchCount) % searchMatchCount
                                    editorView?.search(searchQuery, prev)
                                }
                            },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(Icons.Default.KeyboardArrowUp, contentDescription = tr("上一个匹配", "Previous match"))
                        }
                        IconButton(
                            enabled = searchMatchCount > 0,
                            onClick = {
                                if (vm.viewMode == NoteViewMode.Outliner) {
                                    val count = outlinerSearchMatches.size
                                    if (count > 0) {
                                        val next = (searchMatchIndex + 1) % count
                                        searchMatchIndex = next
                                        vm.revealOutlinerNode(outlinerSearchMatches[next])
                                    }
                                } else {
                                    val next = (searchMatchIndex + 1) % searchMatchCount
                                    editorView?.search(searchQuery, next)
                                }
                            },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(Icons.Default.KeyboardArrowDown, contentDescription = tr("下一个匹配", "Next match"))
                        }
                        IconButton(
                            onClick = ::toggleSearchBar,
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(Icons.Default.Close, contentDescription = tr("关闭查找", "Close find"))
                        }
                    }
                }
            }

            if (!isLocalMode && outboxItem?.status == OutboxEntity.STATUS_CONFLICT) {
                ModernBanner(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                ) {
                    Icon(
                        Icons.Default.WarningAmber,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = tr("该笔记与服务器版本存在同步冲突", "This note has a sync conflict with the server"),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { showConflictDialog = true }) {
                        Text(tr("解决冲突", "Resolve"))
                    }
                }
            }
            if (isTrashed) {
                ModernBanner(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                ) {
                    Text(
                        tr("这条笔记在回收站中", "This note is in Trash"),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = vm::restoreFromTrash) {
                        Text(tr("恢复", "Restore"))
                    }
                    TextButton(onClick = { confirmPermanentDelete = true }) {
                        Text(tr("彻底删除", "Delete permanently"), color = MaterialTheme.colorScheme.error)
                    }
                }
            }

            vm.uploadProgress?.let { progress ->
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                    Text(
                        progress.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    if (progress.fraction != null) {
                        LinearProgressIndicator(
                            progress = { progress.fraction },
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                    }
                }
            }
            if (vm.missing) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(resolveNoteMissingMessage(isLocalMode), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                return@Column
            }

            val displayedWordCount = remember(vm.viewMode, vm.liveWordCount, vm.outlineState.doc) {
                if (vm.viewMode == NoteViewMode.RichText) vm.liveWordCount
                else NoteWordCount.countOutline(vm.outlineState.doc)
            }
            val wordCountLabel = remember(displayedWordCount, appLang) {
                NoteWordCount.formatWordCount(displayedWordCount, appLang)
            }
            val currentNotebookName = memo?.let { m ->
                notebooks.firstOrNull { it.id == m.notebookId }?.let { nb ->
                    LocalWorkspaceRules.displayNotebookName(nb, appLang)
                }
            } ?: tr("笔记本", "Notebook")

            if (vm.editing) {
                TextField(
                    value = vm.title,
                    onValueChange = vm::onTitleChange,
                    placeholder = { Text(tr("标题", "Title"), fontSize = 22.sp, fontFamily = noteFamily) },
                    textStyle = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold, fontFamily = noteFamily, color = MaterialTheme.colorScheme.onSurface),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (memo != null) {
                    NoteMetadataChips(
                        notebookName = currentNotebookName,
                        tags = memo.tags,
                        enabled = true,
                        wordCountText = wordCountLabel,
                        onOpenNotebookPicker = { showNotebookPicker = true },
                        onOpenTagPicker = { showTagPicker = true },
                    )
                }
            } else if (memo != null) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (memo.isPinned) {
                            Icon(
                                Icons.Default.PushPin,
                                contentDescription = tr("已置顶", "Pinned"),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(
                            displayTitle(memo.title, lang = appLang),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            fontFamily = noteFamily,
                        )
                    }
                    val updatedRel = formatRelative(memo.updatedAt, lang = appLang)
                    val meta = listOfNotNull(
                        updatedRel.takeIf { it.isNotEmpty() }?.let { tr("更新于 $it", "Updated $it") },
                        wordCountLabel,
                        vm.readOnlyReason,
                    ).joinToString(" · ")
                    if (meta.isNotEmpty()) {
                        Text(meta, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.outline)
                    }
                }
                NoteMetadataChips(
                    notebookName = currentNotebookName,
                    tags = memo.tags,
                    enabled = !isTrashed,
                    onOpenNotebookPicker = { showNotebookPicker = true },
                    onOpenTagPicker = { showTagPicker = true },
                )
            }
            if (vm.editing) {
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                )
            } else if (memo != null) {
                Spacer(Modifier.height(4.dp))
            }
            val activeOutlinerNodeId = when {
                vm.viewMode == NoteViewMode.Outliner && showSearchBar && searchQuery.isNotBlank() ->
                    outlinerSearchMatches.getOrNull(searchMatchIndex)
                else -> revealedOutlineNodeId
            }
            Box(Modifier.fillMaxWidth().weight(1f)) {
                when (vm.viewMode) {
                    NoteViewMode.RichText -> {
                        AndroidView(
                            factory = { ctx ->
                                NoteEditorView(
                                    ctx,
                                    resourceLoader = { source ->
                                        val session = container.sessions.session.value ?: return@NoteEditorView null
                                        container.resourceCache.loadForWebView(
                                            client = container.clientOrNull(session),
                                            http = container.http,
                                            pendingResources = container.pendingResources,
                                            scope = session.scope,
                                            source = source,
                                        )
                                    },
                                    wenkaiFile = container.noteFonts::wenkaiFileBlocking,
                                ).also { view ->
                                    // WRAP_CONTENT (the AndroidView default) makes WebView size its layout
                                    // viewport to the content, which collapses the editor's height:100% shell to 0.
                                    view.layoutParams = android.view.ViewGroup.LayoutParams(
                                        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                                        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                                    )
                                    view.canAskAiSelection = {
                                        val m = currentVm.memo
                                        m != null && !m.isDeleted && LocalWorkspaceRules.capabilitiesFor(currentVm.currentSession).aiAssistant
                                    }
                                    view.listener = object : NoteEditorView.Listener {
                                        override fun onReady() { ready = true }
                                        override fun onChange(markdown: String, json: String) = currentVm.onEditorChange(markdown, json)
                                        override fun onDoubleTap() { if (!currentVm.editing) currentVm.startEditing() }
                                        override fun onPickImage() {
                                            if (currentVm.editing && currentVm.uploadProgress == null) {
                                                showInsertSheet = true
                                            }
                                        }
                                        override fun onImagePreview(source: String, alt: String) {
                                            imagePreview = ImagePreviewState(source, alt)
                                        }
                                        override fun onResourcePress(targetJson: String) {
                                            ResourceDocumentCodec.parseTarget(targetJson)?.let {
                                                activeResourceTarget = it
                                            }
                                        }
                                        override fun onSearchResult(count: Int, index: Int) {
                                            searchMatchCount = count
                                            searchMatchIndex = if (count > 0) index.coerceIn(0, count - 1) else 0
                                        }
                                        override fun onImageExportEvent(type: String, payload: JsonObject) {
                                            val res = imageExportBuffer.consume(type, payload) ?: return
                                            exportingImage = false
                                            imageExportResult = res
                                        }
                                        override fun onSelectionStateChanged(state: EditorSelectionState) {
                                            richSelectionState = state
                                        }
                                        override fun onAskAiSelection() {
                                            currentOpenAiAssistant(true)
                                        }
                                    }
                                    editorView = view
                                }
                            },
                            onRelease = { view ->
                                ready = false
                                richSelectionState = EditorSelectionState()
                                if (editorView === view) {
                                    editorView = null
                                }
                                view.listener = null
                                view.destroy()
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                        if (!ready) CircularProgressIndicator(Modifier.align(Alignment.Center))
                    }
                    NoteViewMode.Outliner -> {
                        val outlinerModifier = if (!vm.editing && vm.readOnlyReason == null) {
                            Modifier
                                .fillMaxSize()
                                .pointerInput(vm.editing, vm.readOnlyReason) {
                                    detectTapGestures(
                                        onDoubleTap = {
                                            if (!currentVm.editing && currentVm.readOnlyReason == null) {
                                                currentVm.startEditing(preferredOutlineNodeId = firstVisibleOutlineNodeId)
                                            }
                                        },
                                    )
                                }
                        } else {
                            Modifier.fillMaxSize()
                        }
                        Box(modifier = outlinerModifier) {
                            OutlinerEditorView(
                                controller = vm.outlineController,
                                state = vm.outlineState,
                                readOnly = !vm.editing || vm.readOnlyReason != null,
                                searchQuery = if (showSearchBar) searchQuery else "",
                                activeSearchNodeId = activeOutlinerNodeId,
                                onContentMutated = vm::onOutlinerMutated,
                                onSwitchToRichTextForRawBlock = {
                                    if (!vm.switchingMode) {
                                        vm.switchViewMode(NoteViewMode.RichText) { takeRichSnapshot() }
                                    }
                                },
                                onDoubleTapNode = { nodeId ->
                                    if (!currentVm.editing && currentVm.readOnlyReason == null) {
                                        currentVm.startEditing(preferredOutlineNodeId = nodeId)
                                    }
                                },
                                onFirstVisibleEditableNodeChanged = { firstVisibleOutlineNodeId = it },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                    NoteViewMode.MindMap -> {
                        MindMapView(
                            rootTitle = displayTitle(if (vm.editing) vm.title else memo?.title, lang = appLang),
                            controller = vm.outlineController,
                            state = vm.outlineState,
                            readOnly = vm.readOnlyReason != null,
                            onContentMutated = vm::onOutlinerMutated,
                            onJumpToOutlinerNode = { nodeId ->
                                revealedOutlineNodeId = nodeId
                                vm.revealOutlinerNode(nodeId)
                            },
                            onExportError = { err -> vm.showMessage(err) },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }

                val activeOutlineSel = remember(vm.viewMode, vm.editing, vm.outlineState) {
                    if (vm.viewMode == NoteViewMode.Outliner && vm.editing) {
                        vm.outlineController.currentTextSelection()
                    } else {
                        null
                    }
                }
                val floatingSelectionCount = when {
                    vm.viewMode == NoteViewMode.RichText && richSelectionState.hasSelection -> richSelectionState.charCount
                    activeOutlineSel != null -> activeOutlineSel.text.length
                    else -> 0
                }
                var lastFloatingSelectionCount by remember { mutableIntStateOf(0) }
                SideEffect {
                    if (floatingSelectionCount > 0) {
                        lastFloatingSelectionCount = floatingSelectionCount
                    }
                    if (activeOutlineSel != null) {
                        recentOutlineSelection = activeOutlineSel to System.currentTimeMillis()
                    }
                }
                val showFloatingAskAi = caps.aiAssistant &&
                    floatingSelectionCount > 0 &&
                    memo != null &&
                    !isTrashed &&
                    !openingAi &&
                    !showAiSheet

                FloatingAskAiPill(
                    visible = showFloatingAskAi,
                    charCount = lastFloatingSelectionCount,
                    onClick = {
                        openAiAssistant(
                            preferSelection = true,
                            preCapturedOutlineSelection = activeOutlineSel,
                        )
                    },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(
                            bottom = if (vm.editing) 64.dp else 20.dp,
                            end = 16.dp,
                        ),
                )
            }
        }
    }

    if (showInsertSheet) {
        ModalBottomSheet(onDismissRequest = { showInsertSheet = false }) {
            Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
                Text(
                    tr("插入图片或附件", "Insert Image or Attachment"),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
                InsertOptionRow(
                    icon = Icons.Default.CameraAlt,
                    title = tr("拍照", "Take photo"),
                    subtitle = tr("调用系统相机拍摄照片并插入", "Take a photo with the camera and insert it"),
                    onClick = {
                        showInsertSheet = false
                        val photoFile = container.resourceCache.createCameraPhotoFile()
                        pendingCameraPath = photoFile.absolutePath
                        val uri = FileProvider.getUriForFile(context, "${BuildConfig.APPLICATION_ID}.fileprovider", photoFile)
                        try {
                            takePictureLauncher.launch(uri)
                        } catch (_: ActivityNotFoundException) {
                            pendingCameraPath = null
                            photoFile.delete()
                            vm.showMessage(AppI18n.t("设备上没有可用的相机应用", "No camera app available on this device"))
                        }
                    },
                )
                InsertOptionRow(
                    icon = Icons.Default.PhotoLibrary,
                    title = tr("从相册选择", "Choose from gallery"),
                    subtitle = tr("支持一次选择多张图片", "Select one or more images"),
                    onClick = {
                        showInsertSheet = false
                        try {
                            pickMediaLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                            )
                        } catch (_: ActivityNotFoundException) {
                            fallbackPickImagesLauncher.launch("image/*")
                        }
                    },
                )
                InsertOptionRow(
                    icon = Icons.AutoMirrored.Filled.InsertDriveFile,
                    title = tr("选择文件", "Choose file"),
                    subtitle = tr("插入 PDF、文档、压缩包等附件（最大 1 GB）", "Attach PDFs, documents, archives, etc. (up to 1 GB)"),
                    onClick = {
                        showInsertSheet = false
                        try {
                            pickFileLauncher.launch(arrayOf("*/*"))
                        } catch (_: ActivityNotFoundException) {
                            vm.showMessage(AppI18n.t("设备上没有可用的文件选择器", "No file picker available on this device"))
                        }
                    },
                )
                if (caps.voiceTranscription) {
                    InsertOptionRow(
                        icon = Icons.Default.Mic,
                        title = tr("语音速记", "Voice note"),
                        subtitle = tr("录音并自动转写为文字，可选附带音频", "Record and transcribe to text, with optional audio"),
                        onClick = {
                            showInsertSheet = false
                            showVoiceSheet = true
                        },
                    )
                }
            }
        }
    }

    if (showNotebookPicker && memo != null) {
        NotebookPickerSheet(
            title = tr("移动到笔记本", "Move to Notebook"),
            notebooks = notebooks,
            selectedNotebookId = memo.notebookId,
            onSelect = { nb ->
                vm.moveToNotebook(nb.id) { takeRichSnapshot() }
            },
            onDismiss = { showNotebookPicker = false },
        )
    }

    if (showTagPicker && memo != null) {
        TagPickerSheet(
            initialTags = memo.tags,
            allTags = allTags,
            onConfirm = { newTags ->
                vm.updateTags(newTags) { takeRichSnapshot() }
            },
            onDismiss = { showTagPicker = false },
            onSuggestTags = if (caps.aiTagSuggestions && !isTrashed) {
                { vm.suggestAiTags { takeRichSnapshot() } }
            } else null,
        )
    }

    val sessionForAi = vm.currentSession
    if (caps.aiAssistant && showAiSheet && memo != null && sessionForAi != null) {
        AiAssistantSheet(
            container = container,
            session = sessionForAi,
            memoId = memo.id,
            noteTitle = if (vm.editing) vm.title else memo.title.orEmpty(),
            noteMarkdown = aiSheetSourceMarkdown,
            currentTags = memo.tags,
            selection = aiSheetSelection,
            canMutateMemo = vm.readOnlyReason == null && !isTrashed,
            onApply = { draft, mode, selectionMode ->
                val outSel = aiSheetOutlinerSelection
                val richSel = aiSheetSelection
                showAiSheet = false
                aiSheetOutlinerSelection = null
                aiSheetSelection = null
                vm.applyAiDraft(
                    draftMarkdown = draft,
                    mode = mode,
                    selectionMode = selectionMode,
                    outlinerSelection = outSel,
                    richSelection = richSel,
                    editorApplySelection = { text, append ->
                        vm.viewMode == NoteViewMode.RichText && editorView?.applySelectionDraft(text, append) == true
                    },
                    viewerApplySelection = { draftText, append ->
                        if (vm.viewMode == NoteViewMode.RichText) {
                            editorView?.applySelectionDraftFromViewer(draftText, append, dark, locale = appLang.apiLocale)
                        } else {
                            null
                        }
                    },
                    takeSnapshot = { takeRichSnapshot() },
                )
            },
            onSaveAsNewNote = { draft, actionLabel ->
                showAiSheet = false
                aiSheetOutlinerSelection = null
                aiSheetSelection = null
                vm.saveAiDraftAsNewNote(draft, actionLabel)
            },
            onAddTag = { tag ->
                vm.addSuggestedTag(tag) { takeRichSnapshot() }
            },
            onOpenCompanion = {
                showAiSheet = false
                aiSheetOutlinerSelection = null
                aiSheetSelection = null
                onOpenCompanion(memo.id)
            },
            onDismiss = {
                showAiSheet = false
                aiSheetOutlinerSelection = null
                aiSheetSelection = null
            },
        )
    }

    val currentSession = vm.currentSession
    if (showShareSheet && memo != null && currentSession != null) {
        ShareAndExportSheet(
            container = container,
            session = currentSession,
            memo = memo,
            notebookName = notebooks.firstOrNull { it.id == memo.notebookId }?.let { nb ->
                LocalWorkspaceRules.displayNotebookName(nb, appLang)
            } ?: tr("笔记本", "Notebook"),
            markdownForExport = shareMarkdownSnapshot,
            canExportLongImage = !vm.editing && ready && vm.viewMode == NoteViewMode.RichText,
            exportingImage = exportingImage,
            exportedImageResult = imageExportResult,
            pendingImageIntent = pendingImageIntent,
            onConsumeExportResult = { imageExportResult = null },
            onRequestExportImage = { requestJson, intent ->
                val reqId = requestJson["requestId"]?.jsonPrimitive?.contentOrNull.orEmpty()
                pendingImageIntent = intent
                exportingImage = true
                imageExportResult = null
                imageExportBuffer.start(reqId)
                editorView?.exportNoteImage(requestJson)
            },
            onRequestSaveImage = { file, suggestedName, _ ->
                pendingSaveAsFile = file to suggestedName
                saveAsLauncher.launch(suggestedName)
            },
            onRequestSaveMarkdown = { suggestedName, markdown ->
                pendingSaveMarkdown = suggestedName to markdown
                saveMarkdownLauncher.launch(suggestedName)
            },
            onDismiss = {
                if (exportingImage) {
                    imageExportBuffer.cancel()
                    exportingImage = false
                }
                showShareSheet = false
            },
        )
    }

    if (caps.voiceTranscription && showVoiceSheet && currentSession != null) {
        VoiceNoteSheet(
            container = container,
            session = currentSession,
            canInsertIntoCurrentNote = memo != null && !isTrashed && vm.readOnlyReason == null,
            onInsertIntoNote = { transcript, audioFile ->
                showVoiceSheet = false
                vm.insertVoiceNote(context, transcript, audioFile) { takeRichSnapshot() }
            },
            onCreateNewNote = { transcript, audioFile ->
                showVoiceSheet = false
                vm.saveVoiceAsNewNote(context, transcript, audioFile)
            },
            onDismiss = { showVoiceSheet = false },
        )
    }

    val activeConflict = outboxItem
    if (!isLocalMode && showConflictDialog && currentSession != null && activeConflict != null) {
        ConflictResolutionDialog(
            session = currentSession,
            item = activeConflict,
            repo = vm.repo,
            onResolved = { message ->
                showConflictDialog = false
                vm.showMessage(message)
            },
            onDismiss = { showConflictDialog = false },
        )
    }
    if (caps.revisions && showRevisions && memo != null && currentSession != null) {
        RevisionsDialog(
            session = currentSession,
            memoId = vm.currentMemoId,
            memoTitle = memo.title,
            isDeleted = memo.isDeleted,
            repo = vm.repo,
            onRestored = vm::onRevisionRestored,
            onDismiss = { showRevisions = false },
        )
    }

    if (caps.cloudTemplates && showSaveTemplateDialog && memo != null) {
        var tplName by remember(memo.id, appLang) { mutableStateOf(displayTitle(memo.title, lang = appLang)) }
        var tplDesc by remember(memo.id) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showSaveTemplateDialog = false },
            title = { Text(tr("存为模板", "Save as Template")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ModernTextField(
                        value = tplName,
                        onValueChange = { tplName = it },
                        label = tr("模板名称", "Template name"),
                        singleLine = true,
                    )
                    ModernTextField(
                        value = tplDesc,
                        onValueChange = { tplDesc = it },
                        label = tr("描述（可选）", "Description (optional)"),
                        singleLine = true,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = tplName.isNotBlank(),
                    onClick = {
                        showSaveTemplateDialog = false
                        vm.saveAsTemplate(tplName, tplDesc) { takeRichSnapshot() }
                    },
                ) { Text(tr("保存", "Save")) }
            },
            dismissButton = {
                TextButton(onClick = { showSaveTemplateDialog = false }) { Text(tr("取消", "Cancel")) }
            },
        )
    }

    imagePreview?.let { preview ->
        ImagePreviewDialog(
            source = preview.source,
            alt = preview.alt,
            container = container,
            onOpenActions = { target -> activeResourceTarget = target },
            onDismiss = { imagePreview = null },
        )
    }

    pdfPreview?.let { pdf ->
        PdfPreviewDialog(
            file = pdf.file,
            filename = pdf.filename,
            onOpenExternal = {
                scope.launch {
                    runCatching {
                        val shareFile = withContext(Dispatchers.IO) {
                            container.resourceCache.prepareShareableFile(pdf.file, "pdf", pdf.filename, "application/pdf")
                        }
                        val uri = FileProvider.getUriForFile(context, "${BuildConfig.APPLICATION_ID}.fileprovider", shareFile)
                        val intent = Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(uri, "application/pdf")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(intent, pdf.filename))
                    }.onFailure {
                        Toast.makeText(context, AppI18n.t("没有可用的 PDF 阅读器", "No PDF viewer app available"), Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onShare = {
                scope.launch {
                    runCatching {
                        val shareFile = withContext(Dispatchers.IO) {
                            container.resourceCache.prepareShareableFile(pdf.file, "pdf", pdf.filename, "application/pdf")
                        }
                        val uri = FileProvider.getUriForFile(context, "${BuildConfig.APPLICATION_ID}.fileprovider", shareFile)
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "application/pdf"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(intent, AppI18n.t("分享 ${pdf.filename}", "Share ${pdf.filename}")))
                    }.onFailure {
                        Toast.makeText(
                            context,
                            AppI18n.t("分享失败：${it.message}", "Share failed: ${it.message}"),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
            },
            onSaveAs = {
                scope.launch {
                    runCatching {
                        val shareFile = withContext(Dispatchers.IO) {
                            container.resourceCache.prepareShareableFile(pdf.file, "pdf", pdf.filename, "application/pdf")
                        }
                        val suggested = ResourceDocumentCodec.ensureExtension(
                            ResourceDocumentCodec.sanitizeFilename(pdf.filename).ifEmpty { "document" },
                            "application/pdf",
                        )
                        pendingSaveAsFile = shareFile to suggested
                        saveAsLauncher.launch(suggested)
                    }.onFailure {
                        Toast.makeText(
                            context,
                            AppI18n.t("保存失败：${it.message}", "Save failed: ${it.message}"),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
            },
            onDismiss = { pdfPreview = null },
        )
    }

    activeResourceTarget?.let { target ->
        ResourceActionSheet(
            target = target,
            container = container,
            canMutate = vm.readOnlyReason == null,
            onOpenPdf = { file, filename -> pdfPreview = PdfPreviewState(file, filename) },
            onPreviewImage = { src, alt -> imagePreview = ImagePreviewState(src, alt) },
            onRequestSaveAs = { file, suggested, _ ->
                pendingSaveAsFile = file to suggested
                saveAsLauncher.launch(suggested)
            },
            onRename = { resTarget, newName ->
                vm.renameResource(resTarget, newName) { takeRichSnapshot() }
                imagePreview = null
            },
            onDelete = { resTarget ->
                vm.deleteResource(resTarget) { takeRichSnapshot() }
                imagePreview = null
            },
            onTranscribeAudio = if (caps.voiceTranscription && !isTrashed && vm.readOnlyReason == null && currentSession != null) {
                { resTarget, rawFile, mimeType ->
                    vm.transcribeResource(resTarget, rawFile, mimeType) { takeRichSnapshot() }
                }
            } else null,
            onDismiss = { activeResourceTarget = null },
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(tr("移到回收站？", "Move to Trash?")) },
            text = { Text(tr("笔记会移到回收站，可在回收站中随时恢复。", "This note will be moved to Trash and can be restored anytime.")) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    vm.delete(onBack)
                }) { Text(tr("删除", "Move to Trash")) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(tr("取消", "Cancel")) } },
        )
    }

    if (confirmPermanentDelete) {
        AlertDialog(
            onDismissRequest = { confirmPermanentDelete = false },
            title = { Text(tr("彻底删除笔记？", "Delete permanently?")) },
            text = { Text(resolveNotePermanentDeleteMessage(isLocalMode)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmPermanentDelete = false
                    vm.permanentDelete(onBack)
                }) { Text(tr("彻底删除", "Delete permanently"), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmPermanentDelete = false }) { Text(tr("取消", "Cancel")) } },
        )
    }
}

@Composable
private fun NoteViewModePill(
    selected: NoteViewMode,
    enabled: Boolean,
    dark: Boolean,
    onSelect: (NoteViewMode) -> Unit,
) {
    val segmentWidth = 36.dp
    val segmentHeight = 28.dp
    val innerPad = 3.dp
    val selectedIndex = NoteViewMode.entries.indexOf(selected).coerceAtLeast(0)
    val thumbOffset by animateDpAsState(
        targetValue = segmentWidth * selectedIndex,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "mode_pill_offset",
    )

    Surface(
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = if (dark) 0.9f else 0.78f),
        border = BorderStroke(
            0.5.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (dark) 0.35f else 0.25f),
        ),
        modifier = Modifier.height(segmentHeight + innerPad * 2),
    ) {
        Box(modifier = Modifier.padding(innerPad)) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = if (dark) MaterialTheme.colorScheme.surfaceBright else MaterialTheme.colorScheme.surface,
                shadowElevation = 2.dp,
                border = if (dark) BorderStroke(0.5.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f)) else null,
                modifier = Modifier
                    .offset(x = thumbOffset)
                    .size(width = segmentWidth, height = segmentHeight),
            ) {}

            Row(verticalAlignment = Alignment.CenterVertically) {
                NoteViewMode.entries.forEach { mode ->
                    val isSelected = mode == selected
                    val icon = when (mode) {
                        NoteViewMode.RichText -> Icons.AutoMirrored.Outlined.Article
                        NoteViewMode.Outliner -> Icons.AutoMirrored.Filled.FormatListBulleted
                        NoteViewMode.MindMap -> Icons.Default.AccountTree
                    }
                    val tint = when {
                        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
                        isSelected -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
                    }
                    val interactionSource = remember(mode) { MutableInteractionSource() }
                    val modeLabel = when (mode) {
                        NoteViewMode.RichText -> tr("富文本", "Rich Text")
                        NoteViewMode.Outliner -> tr("大纲", "Outliner")
                        NoteViewMode.MindMap -> tr("导图", "Mind Map")
                    }
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(width = segmentWidth, height = segmentHeight)
                            .semantics {
                                this.role = Role.Tab
                                this.selected = isSelected
                            }
                            .clickable(
                                interactionSource = interactionSource,
                                indication = null,
                                enabled = enabled,
                                onClick = { onSelect(mode) },
                            ),
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = modeLabel,
                            tint = tint,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NoteMetadataChips(
    notebookName: String,
    tags: List<String>,
    enabled: Boolean,
    wordCountText: String? = null,
    onOpenNotebookPicker: () -> Unit,
    onOpenTagPicker: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState())
                .padding(start = 16.dp, end = if (wordCountText != null) 8.dp else 16.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                onClick = onOpenNotebookPicker,
                enabled = enabled,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(15.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(6.dp))
                    Text(notebookName, style = MaterialTheme.typography.labelLarge)
                }
            }
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = if (tags.isEmpty()) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                onClick = onOpenTagPicker,
                enabled = enabled,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Icon(
                        Icons.Default.Tag,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                        tint = if (tags.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (tags.isEmpty()) tr("添加标签", "Add tags") else tags.joinToString(" ") { "#$it" },
                        style = MaterialTheme.typography.labelLarge,
                        color = if (tags.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
        if (wordCountText != null) {
            Text(
                text = wordCountText,
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.outline,
                maxLines = 1,
                modifier = Modifier.padding(end = 16.dp),
            )
        }
    }
}

@Composable
private fun InsertOptionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(16.dp))
        Column {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun FloatingAskAiPill(
    visible: Boolean,
    charCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + scaleIn(initialScale = 0.92f),
        exit = fadeOut() + scaleOut(targetScale = 0.92f),
        modifier = modifier,
    ) {
        Surface(
            onClick = onClick,
            shape = RoundedCornerShape(999.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            shadowElevation = 6.dp,
            border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)),
            modifier = Modifier.focusProperties { canFocus = false },
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.AutoAwesome,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = tr("询问 AI · $charCount 字", "Ask AI · $charCount chars"),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}
