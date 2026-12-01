package com.nullptr.evernotes.ui.note

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nullptr.evernotes.AppContainer
import com.nullptr.evernotes.data.DefaultEditorMode
import com.nullptr.evernotes.data.LocalWorkspaceRules
import com.nullptr.evernotes.data.MemoTags
import com.nullptr.evernotes.data.NotesRepository
import com.nullptr.evernotes.outliner.OutlineController
import com.nullptr.evernotes.outliner.OutlineNode
import com.nullptr.evernotes.outliner.OutlineTextSelection
import com.nullptr.evernotes.outliner.VisibleOutlineItem
import com.nullptr.evernotes.data.api.AiTagSuggestion
import com.nullptr.evernotes.data.api.AiTagSuggestionsBody
import com.nullptr.evernotes.data.api.EdgeJson
import com.nullptr.evernotes.data.api.MemoDetail
import com.nullptr.evernotes.data.api.Notebook
import com.nullptr.evernotes.data.api.TagSummary
import com.nullptr.evernotes.data.db.OutboxEntity
import com.nullptr.evernotes.data.session.Session
import com.nullptr.evernotes.data.sync.PendingResourceStore
import com.nullptr.evernotes.data.sync.describe
import com.nullptr.evernotes.editor.AiEditorSelection
import com.nullptr.evernotes.editor.EditorContentSource
import com.nullptr.evernotes.editor.EditorContentSource.Mode
import com.nullptr.evernotes.editor.ImageCompressor
import com.nullptr.evernotes.editor.NoteWordCount
import com.nullptr.evernotes.editor.PreparedUploadFile
import com.nullptr.evernotes.editor.ResourceDocumentCodec
import com.nullptr.evernotes.editor.ResourceTarget
import com.nullptr.evernotes.editor.SelectionMarkdownReplacer
import com.nullptr.evernotes.i18n.AppI18n
import com.nullptr.evernotes.ui.common.displayTitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement

/** Presentation and editing surface inside [NoteScreen]. */
enum class NoteViewMode {
    RichText,
    Outliner,
    MindMap,
    ;

    fun localizedLabel(): String = when (this) {
        RichText -> AppI18n.t("富文本", "Rich Text")
        Outliner -> AppI18n.t("大纲", "Outliner")
        MindMap -> AppI18n.t("导图", "Mind Map")
    }
}

/** What the editor WebView should show. [seq] changes whenever the content must be re-pushed. */
data class EditorRequest(val mode: Mode, val decision: EditorContentSource.Decision, val seq: Int)

data class UploadProgress(val label: String, val fraction: Float? = null)

enum class NoticeAction { UndoAi, OpenCreatedNote }

data class NoteNotice(
    val message: String,
    val actionLabel: String? = null,
    val action: NoticeAction? = null,
    val targetMemoId: String? = null,
)

internal enum class PartialApplyRoute {
    OutlinerPartial,
    RichEditorPartial,
    RichViewerPartial,
    UniqueMarkdownFallback,
    AbortSelectionInvalid,
}

internal enum class AiUndoKind {
    FullDoc,
    RichTextSelection,
    OutlinerSelection,
}

/**
 * Selects the safe partial-AI writeback route without ever falling back to whole-document replacement.
 */
internal fun resolvePartialApplyRoute(
    viewMode: NoteViewMode,
    editing: Boolean,
    hasOutlinerSelection: Boolean,
    richSelectionFrom: Int?,
    hasUniqueMarkdownMatch: Boolean,
): PartialApplyRoute = when (viewMode) {
    NoteViewMode.Outliner ->
        if (editing && hasOutlinerSelection) PartialApplyRoute.OutlinerPartial
        else PartialApplyRoute.AbortSelectionInvalid
    NoteViewMode.RichText -> when {
        richSelectionFrom == null -> PartialApplyRoute.AbortSelectionInvalid
        richSelectionFrom >= 0 && editing -> PartialApplyRoute.RichEditorPartial
        richSelectionFrom >= 0 && !editing -> PartialApplyRoute.RichViewerPartial
        hasUniqueMarkdownMatch -> PartialApplyRoute.UniqueMarkdownFallback
        else -> PartialApplyRoute.AbortSelectionInvalid
    }
    NoteViewMode.MindMap -> PartialApplyRoute.AbortSelectionInvalid
}

/**
 * Resolves which outline node should receive focus when entering edit mode, prioritizing an explicit
 * double-tap or viewport target over row zero.
 */
internal fun resolveOutlineEditTarget(
    preferredNodeId: String?,
    visibleItems: List<VisibleOutlineItem>,
    currentFocusId: String?,
    zoomedRoot: OutlineNode?,
): OutlineNode? {
    val editableZoomRoot = zoomedRoot?.takeIf { it.rawBlock == null }
    fun findEditable(id: String?): OutlineNode? {
        if (id == null) return null
        visibleItems.firstOrNull { it.node.id == id && it.node.rawBlock == null }?.node?.let { return it }
        if (editableZoomRoot?.id == id) return editableZoomRoot
        return null
    }
    return findEditable(preferredNodeId)
        ?: findEditable(currentFocusId)
        ?: visibleItems.firstOrNull { it.node.rawBlock == null }?.node
        ?: editableZoomRoot
}

private data class AiUndoSnapshot(
    val markdown: String,
    val json: String?,
    val kind: AiUndoKind,
)

internal fun resolveImageProgressLabel(isLocal: Boolean, isOnline: Boolean, suffix: String): String = when {
    isLocal -> AppI18n.t("正在保存图片$suffix…", "Saving image$suffix…")
    isOnline -> AppI18n.t("正在上传图片$suffix…", "Uploading image$suffix…")
    else -> AppI18n.t("正在保存离线图片$suffix…", "Staging offline image$suffix…")
}

internal fun resolveAttachmentProgressLabel(isLocal: Boolean, isOnline: Boolean, filename: String): String = when {
    isLocal -> AppI18n.t("正在保存 $filename…", "Saving $filename…")
    isOnline -> AppI18n.t("正在上传 $filename…", "Uploading $filename…")
    else -> AppI18n.t("正在暂存 $filename…", "Staging $filename…")
}

internal fun resolveVoiceProgressLabel(isLocal: Boolean, isOnline: Boolean, filename: String): String = when {
    isLocal -> AppI18n.t("正在保存录音 $filename…", "Saving recording $filename…")
    isOnline -> AppI18n.t("正在上传录音 $filename…", "Uploading recording $filename…")
    else -> AppI18n.t("正在暂存录音 $filename…", "Staging recording $filename…")
}

internal fun shouldRequestSyncOnNoteMutation(scope: String?, session: Session?): Boolean =
    scope != null && !Session.isLocalScope(scope) && session?.isLocal != true

@OptIn(ExperimentalCoroutinesApi::class)
class NoteViewModel(
    private val container: AppContainer,
    initialId: String,
    startEditing: Boolean,
) : ViewModel() {
    val repo: NotesRepository = container.notes
    private val scope = container.sessions.session.value?.scope

    private val memoId = MutableStateFlow(initialId)
    val currentMemoId: String get() = memoId.value
    val currentSession: Session? get() = container.sessions.session.value

    var memo by mutableStateOf<MemoDetail?>(null)
        private set
    var missing by mutableStateOf(false)
        private set
    var editing by mutableStateOf(false)
        private set
    var title by mutableStateOf("")
        private set
    var readOnlyReason by mutableStateOf<String?>(null)
        private set
    var uploadProgress by mutableStateOf<UploadProgress?>(null)
        private set
    var viewMode by mutableStateOf(NoteViewMode.RichText)
        private set
    var switchingMode by mutableStateOf(false)
        private set
    var liveWordCount by mutableIntStateOf(0)
        private set

    val outlineController = OutlineController()
    var outlineState by mutableStateOf(outlineController.state)
        private set

    val notebooks: StateFlow<List<Notebook>> = if (scope == null) {
        MutableStateFlow(emptyList())
    } else {
        repo.notebooks(scope).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    }

    val allTags: StateFlow<List<TagSummary>> = if (scope == null) {
        MutableStateFlow(emptyList())
    } else {
        repo.tags(scope).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    }

    val outboxItem: StateFlow<OutboxEntity?> = if (scope == null) {
        MutableStateFlow(null)
    } else {
        memoId.flatMapLatest { id -> repo.observeMemoOutbox(scope, id) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    }

    private val _request = MutableStateFlow<EditorRequest?>(null)
    val request: StateFlow<EditorRequest?> = _request.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages

    private val _notices = MutableSharedFlow<NoteNotice>(extraBufferCapacity = 4)
    val notices: SharedFlow<NoteNotice> = _notices

    private var lastAiUndo: AiUndoSnapshot? = null

    // Last values written to storage, to skip no-op saves.
    private var savedTitle = ""
    private var savedMarkdown = ""
    private var savedJson: String? = null
    private var pendingMarkdown: String? = null
    private var pendingJson: String? = null
    private var bodyDirty = false
    private var saveJob: Job? = null
    private var wordCountJob: Job? = null
    private var switchModeJob: Job? = null
    private val saveMutex = Mutex()
    private var seq = 0
    private var wantsEditing = startEditing

    init {
        outlineController.onStateChanged = { outlineState = it }
        viewModelScope.launch {
            memoId.flatMapLatest { id -> if (scope == null) flowOf(null) else repo.memo(scope, id) }
                .collectLatest { row ->
                    if (row == null) {
                        // An offline-created note gets a new id once it syncs.
                        val resolved = scope?.let { repo.resolveMemo(it, memoId.value) }
                        if (resolved != null && resolved.id != memoId.value) memoId.value = resolved.id
                        else if (memo == null) missing = true
                        return@collectLatest
                    }
                    onMemoLoaded(row)
                }
        }
        viewModelScope.launch {
            container.sync.resourceRewrites.collect { event ->
                if (event.scope != scope || event.memoId != memoId.value) return@collect
                val prevSaved = savedMarkdown
                savedMarkdown = PendingResourceStore.rewriteUrls(savedMarkdown, event.replacements)
                savedJson = savedJson?.let { PendingResourceStore.rewriteUrls(it, event.replacements) }
                pendingMarkdown = pendingMarkdown?.let { PendingResourceStore.rewriteUrls(it, event.replacements) }
                pendingJson = pendingJson?.let { PendingResourceStore.rewriteUrls(it, event.replacements) }
                if (viewMode != NoteViewMode.RichText && !outlineController.state.dirty && savedMarkdown != prevSaved) {
                    outlineController.load(savedMarkdown, markClean = true)
                }
                if (!editing && !bodyDirty) {
                    refreshWordCountNow()
                }
            }
        }
    }

    private fun onMemoLoaded(row: MemoDetail) {
        val first = memo == null
        memo = row
        missing = false
        readOnlyReason = when {
            row.isDeleted -> AppI18n.t("这条笔记在回收站中", "This note is in Trash")
            else -> EditorContentSource.blocksRichTextEdit(row.contentMarkdown)?.let {
                AppI18n.t("${it}请在网页端编辑", "$it can only be edited on the web")
            }
        }
        if (row.isDeleted && editing) {
            editing = false
        }
        if (first) {
            title = row.title.orEmpty()
            savedTitle = title
            savedMarkdown = row.contentMarkdown
            savedJson = jsonOf(row)
            if (wantsEditing && readOnlyReason == null) {
                if (container.uiPreferences.defaultEditorMode.value == DefaultEditorMode.Outliner) {
                    outlineController.load(row.contentMarkdown, markClean = true)
                    viewMode = NoteViewMode.Outliner
                }
                refreshWordCountNow(row.contentMarkdown)
                startEditing()
            } else {
                refreshWordCountNow(row.contentMarkdown)
                pushViewer(row)
            }
        } else if (!editing) {
            // Server or sync updates refresh the reader; never while the user is typing
            // or while MindMap has unsaved direct quick-edits.
            if (viewMode != NoteViewMode.RichText) {
                if (!outlineController.state.dirty && !bodyDirty) {
                    val markdownChanged = row.contentMarkdown != savedMarkdown
                    title = row.title.orEmpty()
                    savedTitle = title
                    savedMarkdown = row.contentMarkdown
                    savedJson = jsonOf(row)
                    pendingMarkdown = null
                    pendingJson = null
                    if (markdownChanged) {
                        outlineController.load(row.contentMarkdown, markClean = true)
                    }
                    refreshWordCountNow(row.contentMarkdown)
                }
            } else {
                title = row.title.orEmpty()
                savedTitle = title
                savedMarkdown = row.contentMarkdown
                savedJson = jsonOf(row)
                if (!bodyDirty) {
                    pendingMarkdown = null
                    pendingJson = null
                }
                refreshWordCountNow(row.contentMarkdown)
                pushViewer(row)
            }
        }
    }

    private fun pushViewer(row: MemoDetail) {
        val decision = EditorContentSource.resolve(Mode.Viewer, jsonOf(row), row.contentMarkdown)
        val current = _request.value
        if (current != null && current.mode == Mode.Viewer && current.decision == decision) return
        _request.value = EditorRequest(Mode.Viewer, decision, ++seq)
    }

    fun startEditing(preferredOutlineNodeId: String? = null) {
        val row = memo ?: return
        if (readOnlyReason != null) {
            _messages.tryEmit(readOnlyReason!!)
            return
        }
        editing = true
        when (viewMode) {
            NoteViewMode.RichText -> {
                val decision = EditorContentSource.resolve(Mode.Editor, jsonOf(row), row.contentMarkdown)
                _request.value = EditorRequest(Mode.Editor, decision, ++seq)
            }
            NoteViewMode.Outliner -> {
                focusFirstEditableOutlineNode(preferredOutlineNodeId)
            }
            NoteViewMode.MindMap -> {
                viewMode = NoteViewMode.Outliner
                focusFirstEditableOutlineNode(preferredOutlineNodeId)
            }
        }
    }

    fun switchViewMode(
        target: NoteViewMode,
        richSnapshot: suspend () -> Pair<String, String>?,
    ) {
        if (target == viewMode || switchingMode || switchModeJob?.isActive == true) return
        val row = memo ?: return
        switchingMode = true
        val job = viewModelScope.launch {
            try {
                val previous = viewMode
                if (previous == NoteViewMode.RichText) {
                    saveJob?.cancel()
                    val snap = if (editing) richSnapshot() else null
                    val savedOk = if (editing && readOnlyReason == null) save(snap) else true
                    if (!savedOk) return@launch
                    val latest = scope?.let { repo.resolveMemo(it, memoId.value) }
                    memo = latest ?: row
                    if (latest != null) {
                        savedTitle = latest.title.orEmpty()
                        savedMarkdown = latest.contentMarkdown
                        savedJson = jsonOf(latest)
                    }
                    val effectiveMd = latest?.contentMarkdown ?: if (editing && bodyDirty) {
                        snap?.first ?: pendingMarkdown ?: savedMarkdown
                    } else {
                        savedMarkdown
                    }
                    outlineController.load(effectiveMd, markClean = true)
                    bodyDirty = false
                    pendingMarkdown = null
                    pendingJson = null
                    if (target == NoteViewMode.MindMap) {
                        editing = false
                        title = savedTitle
                    }
                    viewMode = target
                    refreshWordCountNow()
                    if (target == NoteViewMode.Outliner && editing && readOnlyReason == null) {
                        focusFirstEditableOutlineNode()
                    }
                } else if (target == NoteViewMode.RichText) {
                    saveJob?.cancel()
                    val needsSave = readOnlyReason == null &&
                        (outlineController.state.dirty || bodyDirty || (editing && title != savedTitle))
                    val savedOk = if (needsSave) save(null) else true
                    if (!savedOk) return@launch
                    bodyDirty = false
                    pendingMarkdown = null
                    pendingJson = null
                    val latest = scope?.let { repo.resolveMemo(it, memoId.value) } ?: row
                    memo = latest
                    savedTitle = latest.title.orEmpty()
                    savedMarkdown = latest.contentMarkdown
                    savedJson = jsonOf(latest)
                    viewMode = NoteViewMode.RichText
                    refreshWordCountNow(latest.contentMarkdown)
                    if (editing && readOnlyReason == null) {
                        val decision = EditorContentSource.resolve(Mode.Editor, savedJson.orEmpty(), latest.contentMarkdown)
                        _request.value = EditorRequest(Mode.Editor, decision, ++seq)
                    } else {
                        editing = false
                        val decision = EditorContentSource.resolve(Mode.Viewer, savedJson.orEmpty(), latest.contentMarkdown)
                        _request.value = EditorRequest(Mode.Viewer, decision, ++seq)
                    }
                } else if (target == NoteViewMode.MindMap) {
                    saveJob?.cancel()
                    val needsSave = readOnlyReason == null &&
                        (outlineController.state.dirty || bodyDirty || (editing && title != savedTitle))
                    val savedOk = if (needsSave) save(null) else true
                    if (!savedOk) return@launch
                    val latest = scope?.let { repo.resolveMemo(it, memoId.value) } ?: row
                    memo = latest
                    savedTitle = latest.title.orEmpty()
                    savedMarkdown = latest.contentMarkdown
                    savedJson = jsonOf(latest)
                    if (!outlineController.state.dirty) {
                        bodyDirty = false
                        pendingMarkdown = null
                        pendingJson = null
                    }
                    if (editing) {
                        editing = false
                        outlineController.focusNode(null)
                        title = savedTitle
                    }
                    viewMode = NoteViewMode.MindMap
                    refreshWordCountNow()
                } else {
                    viewMode = target
                    refreshWordCountNow()
                    if (editing && readOnlyReason == null) {
                        focusFirstEditableOutlineNode()
                    }
                }
            } finally {
                switchingMode = false
            }
        }
        if (job.isCancelled) {
            switchingMode = false
        }
        switchModeJob = job
    }

    fun onOutlinerMutated() {
        if (readOnlyReason != null) return
        if (!outlineController.state.dirty) return
        bodyDirty = true
        pendingMarkdown = outlineController.serializeMarkdown()
        pendingJson = null
        refreshWordCountNow()
        scheduleSave()
    }

    fun revealOutlinerNode(nodeId: String) {
        outlineController.ensureVisible(nodeId)
        if (viewMode == NoteViewMode.MindMap) {
            viewMode = NoteViewMode.Outliner
            refreshWordCountNow()
        }
    }

    private fun focusFirstEditableOutlineNode(preferredNodeId: String? = null) {
        val visible = outlineController.visibleItems()
        val zoomedRoot = outlineController.zoomedRootNode()?.takeIf { it.rawBlock == null }
        val currentFocusId = outlineController.state.focusedNodeId
        val target = resolveOutlineEditTarget(
            preferredNodeId = preferredNodeId,
            visibleItems = visible,
            currentFocusId = currentFocusId,
            zoomedRoot = zoomedRoot,
        ) ?: return
        if (target.id == currentFocusId) return
        outlineController.focusNode(target.id, target.text.length, target.text.length)
    }

    fun onTitleChange(value: String) {
        if (readOnlyReason != null) return
        title = value.take(160)
        scheduleSave()
    }

    fun onEditorChange(markdown: String, json: String) {
        if (!editing || viewMode != NoteViewMode.RichText) return
        bodyDirty = true
        pendingMarkdown = markdown
        pendingJson = json
        scheduleRichWordCount(markdown)
        scheduleSave()
    }

    private fun refreshWordCountNow(markdownOverride: String? = null) {
        wordCountJob?.cancel()
        liveWordCount = if (viewMode == NoteViewMode.RichText) {
            NoteWordCount.countMarkdown(markdownOverride ?: pendingMarkdown ?: savedMarkdown)
        } else {
            NoteWordCount.countOutline(outlineController.state.doc)
        }
    }

    private fun scheduleRichWordCount(markdown: String) {
        wordCountJob?.cancel()
        wordCountJob = viewModelScope.launch {
            delay(150)
            val count = withContext(Dispatchers.Default) {
                NoteWordCount.countMarkdown(markdown)
            }
            if (viewMode == NoteViewMode.RichText) {
                liveWordCount = count
            }
        }
    }

    private fun scheduleSave() {
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(800)
            save()
        }
    }

    /**
     * Writes the current title and body locally (the outbox uploads it).
     * The body is only taken from the editor after the user changed it: TipTap's Markdown
     * serialization differs slightly from the server's, so comparing text alone would
     * create a new revision every time a note is merely opened for editing.
     */
    private suspend fun save(snapshot: Pair<String, String>? = null): Boolean = saveMutex.withLock {
        val s = scope ?: return@withLock false
        if (readOnlyReason != null) return@withLock true
        val inOutlineMode = viewMode != NoteViewMode.RichText
        val outlinerRevAtSave = outlineController.state.revision
        val savedOutliner = inOutlineMode && outlineController.state.dirty
        if (savedOutliner) {
            pendingMarkdown = outlineController.serializeMarkdown()
            pendingJson = null
            bodyDirty = true
        } else if (bodyDirty) {
            snapshot?.let { (md, json) -> pendingMarkdown = md; pendingJson = json }
        }
        val markdown = if (bodyDirty) pendingMarkdown ?: savedMarkdown else savedMarkdown
        val json = if (bodyDirty) pendingJson else null
        if (title == savedTitle && markdown == savedMarkdown && (json == null || json == savedJson)) {
            if (savedOutliner && outlineController.state.revision == outlinerRevAtSave) {
                outlineController.markSaved()
                bodyDirty = false
                pendingMarkdown = null
                pendingJson = null
            }
            refreshWordCountNow(markdown)
            return@withLock true
        }
        try {
            val prevSavedMarkdown = savedMarkdown
            repo.saveLocal(s, memoId.value, title, markdown, json)
            savedTitle = title
            savedMarkdown = markdown
            refreshWordCountNow(markdown)
            if (json != null) {
                savedJson = json
            } else if (markdown != prevSavedMarkdown) {
                savedJson = null
            }
            if (inOutlineMode && (!savedOutliner || outlineController.state.revision == outlinerRevAtSave)) {
                if (savedOutliner) {
                    outlineController.markSaved()
                }
                if (!outlineController.state.dirty) {
                    bodyDirty = false
                    pendingMarkdown = null
                    pendingJson = null
                }
            }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _messages.emit(AppI18n.t("保存失败：${describe(e)}", "Save failed: ${describe(e)}"))
            false
        }
    }

    fun togglePin() {
        val session = currentSession ?: return
        viewModelScope.launch {
            runCatching { repo.togglePin(session, memoId.value) }
                .onSuccess { updated ->
                    if (updated != null) {
                        if (updated.id != memoId.value) memoId.value = updated.id
                        memo = updated
                        _messages.emit(if (updated.isPinned) AppI18n.t("已置顶", "Pinned") else AppI18n.t("已取消置顶", "Unpinned"))
                    }
                }
                .onFailure { _messages.emit(AppI18n.t("操作失败：${describe(it)}", "Action failed: ${describe(it)}")) }
        }
    }

    private suspend fun savePendingIfNeeded(takeSnapshot: suspend () -> Pair<String, String>?) {
        saveJob?.cancel()
        val hasOutlineDirty = viewMode != NoteViewMode.RichText && outlineController.state.dirty
        if (editing || hasOutlineDirty) {
            save(if (viewMode == NoteViewMode.RichText) takeSnapshot() else null)
        }
    }

    private suspend fun effectiveMarkdownForMutation(
        row: MemoDetail,
        takeSnapshot: suspend () -> Pair<String, String>?,
    ): Pair<String, String?> {
        if (viewMode != NoteViewMode.RichText) {
            return if (outlineController.state.dirty) {
                outlineController.serializeMarkdown() to null
            } else {
                savedMarkdown to (savedJson ?: jsonOf(row))
            }
        }
        val preSnap = if (editing) takeSnapshot() else null
        val prevMd = preSnap?.first ?: if (bodyDirty) pendingMarkdown ?: savedMarkdown else row.contentMarkdown
        val prevJson = preSnap?.second?.takeIf { it.isNotBlank() } ?: if (bodyDirty) pendingJson else jsonOf(row)
        return prevMd to prevJson
    }

    fun moveToNotebook(targetNotebookId: String, takeSnapshot: suspend () -> Pair<String, String>?) {
        val session = currentSession ?: return
        viewModelScope.launch {
            savePendingIfNeeded(takeSnapshot)
            runCatching { repo.moveMemo(session, memoId.value, targetNotebookId) }
                .onSuccess { updated ->
                    if (updated != null) {
                        memo = updated
                        _messages.emit(AppI18n.t("已移动到目标笔记本", "Moved to notebook"))
                    }
                }
                .onFailure { _messages.emit(AppI18n.t("移动失败：${describe(it)}", "Move failed: ${describe(it)}")) }
        }
    }

    fun updateTags(tags: List<String>, takeSnapshot: suspend () -> Pair<String, String>?) {
        val session = currentSession ?: return
        viewModelScope.launch {
            savePendingIfNeeded(takeSnapshot)
            runCatching { repo.updateMemoTags(session, memoId.value, tags) }
                .onSuccess { updated ->
                    if (updated != null) {
                        memo = updated
                        _messages.emit(AppI18n.t("标签已更新", "Tags updated"))
                    }
                }
                .onFailure { _messages.emit(AppI18n.t("更新标签失败：${describe(it)}", "Failed to update tags: ${describe(it)}")) }
        }
    }

    fun restoreFromTrash() {
        val session = currentSession ?: return
        viewModelScope.launch {
            runCatching { repo.restoreMemo(session, memoId.value) }
                .onSuccess { restored ->
                    onMemoLoaded(restored)
                    _messages.emit(AppI18n.t("已从回收站恢复", "Restored from Trash"))
                }
                .onFailure { _messages.emit(AppI18n.t("恢复失败：${describe(it)}", "Restore failed: ${describe(it)}")) }
        }
    }

    fun permanentDelete(onDone: () -> Unit) {
        val session = currentSession ?: return
        viewModelScope.launch {
            saveJob?.cancel()
            runCatching { repo.permanentDeleteMemo(session, memoId.value) }
                .onSuccess { onDone() }
                .onFailure { _messages.emit(AppI18n.t("彻底删除失败：${describe(it)}", "Permanent delete failed: ${describe(it)}")) }
        }
    }

    fun onRevisionRestored(restored: MemoDetail) {
        editing = false
        applyExternalDocMutation(restored)
        _messages.tryEmit(AppI18n.t("已恢复到版本 ${restored.revision}", "Restored to version ${restored.revision}"))
    }

    fun saveAsTemplate(name: String, description: String?, takeSnapshot: suspend () -> Pair<String, String>?) {
        val session = currentSession ?: return
        if (!LocalWorkspaceRules.capabilitiesFor(session).cloudTemplates) return
        viewModelScope.launch {
            savePendingIfNeeded(takeSnapshot)
            runCatching { repo.createTemplateFromMemo(session, memoId.value, name, description) }
                .onSuccess { _messages.emit(AppI18n.t("已保存为模板「${it.name}」", "Saved as template \"${it.name}\"")) }
                .onFailure { _messages.emit(AppI18n.t("保存模板失败：${describe(it)}", "Failed to save template: ${describe(it)}")) }
        }
    }

    fun insertImages(
        context: Context,
        uris: List<Uri>,
        editorInsert: suspend (src: String, alt: String) -> Boolean,
        editorGroup: suspend (List<String>) -> Boolean,
        takeSnapshot: suspend () -> Pair<String, String>?,
    ) {
        if (uris.isEmpty() || uploadProgress != null || !editing) return
        val session = currentSession ?: return
        val appContext = context.applicationContext
        viewModelScope.launch {
            val compress = container.uiPreferences.compressImages.value
            val isLocal = session.isLocal
            val isOnline = !isLocal && NotesRepository.isNetworkLikelyAvailable(appContext)
            val insertedUrls = mutableListOf<String>()
            var stagedCount = 0
            var firstError: String? = null

            try {
                for ((index, uri) in uris.withIndex()) {
                    val suffix = if (uris.size > 1) " (${index + 1}/${uris.size})" else ""
                    uploadProgress = UploadProgress(AppI18n.t("正在处理图片$suffix…", "Processing image$suffix…"))
                    val prepared = ImageCompressor.prepareImageFromUri(
                        context = appContext,
                        uri = uri,
                        compressEnabled = compress,
                        stagingDir = container.resourceCache.stagingDir,
                    )
                    uploadProgress = UploadProgress(
                        label = resolveImageProgressLabel(isLocal = isLocal, isOnline = isOnline, suffix = suffix),
                        fraction = if (isOnline) 0f else null,
                    )
                    val inserted = repo.uploadOrStageResource(
                        session = session,
                        memoId = memoId.value,
                        prepared = prepared,
                        isOnline = isOnline,
                    ) { uploaded, total ->
                        if (total > 0L) {
                            uploadProgress = UploadProgress(
                                label = AppI18n.t("正在上传图片$suffix…", "Uploading image$suffix…"),
                                fraction = (uploaded.toFloat() / total.toFloat()).coerceIn(0f, 1f),
                            )
                        }
                    }
                    if (inserted.resolvedMemoId != memoId.value) memoId.value = inserted.resolvedMemoId
                    if (inserted.isOfflineStaged) stagedCount += 1

                    val ok = editorInsert(inserted.url, inserted.filename)
                    if (ok) {
                        insertedUrls += inserted.url
                    } else if (firstError == null) {
                        firstError = AppI18n.t("编辑器未能插入图片", "Editor failed to insert image")
                    }
                }

                if (insertedUrls.isNotEmpty()) {
                    editorGroup(insertedUrls)
                    bodyDirty = true
                    save(takeSnapshot())
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                firstError = describe(e)
            } finally {
                uploadProgress = null
            }

            when {
                firstError != null -> _messages.emit(AppI18n.t("插入图片失败：$firstError", "Failed to insert image: $firstError"))
                !isLocal && stagedCount > 0 -> _messages.emit(
                    AppI18n.t(
                        "当前离线，已暂存 $stagedCount 张图片到本机，联网后自动上传",
                        "Offline: staged $stagedCount image(s) locally; will upload when online",
                    ),
                )
            }
        }
    }

    fun insertAttachment(
        context: Context,
        uri: Uri,
        takeSnapshot: suspend () -> Pair<String, String>?,
    ) {
        if (uploadProgress != null || !editing) return
        val session = currentSession ?: return
        val appContext = context.applicationContext
        viewModelScope.launch {
            var stagedOffline = false
            val isLocal = session.isLocal
            try {
                uploadProgress = UploadProgress(AppI18n.t("正在读取文件…", "Reading file…"))
                val prepared = ImageCompressor.prepareAttachmentFromUri(
                    context = appContext,
                    uri = uri,
                    stagingDir = container.resourceCache.stagingDir,
                )
                val isOnline = !isLocal && NotesRepository.isNetworkLikelyAvailable(appContext)
                uploadProgress = UploadProgress(
                    label = resolveAttachmentProgressLabel(isLocal = isLocal, isOnline = isOnline, filename = prepared.filename),
                    fraction = if (isOnline) 0f else null,
                )
                val inserted = repo.uploadOrStageResource(
                    session = session,
                    memoId = memoId.value,
                    prepared = prepared,
                    isOnline = isOnline,
                ) { uploaded, total ->
                    if (total > 0L) {
                        uploadProgress = UploadProgress(
                            label = AppI18n.t("正在上传 ${prepared.filename}…", "Uploading ${prepared.filename}…"),
                            fraction = (uploaded.toFloat() / total.toFloat()).coerceIn(0f, 1f),
                        )
                    }
                }
                if (inserted.resolvedMemoId != memoId.value) memoId.value = inserted.resolvedMemoId
                stagedOffline = inserted.isOfflineStaged

                val snap = takeSnapshot()
                val baseJson = snap?.second?.takeIf { it.isNotBlank() }
                    ?: memo?.let(::jsonOf)
                    ?: """{"type":"doc","content":[{"type":"paragraph"}]}"""
                val baseMd = snap?.first ?: memo?.contentMarkdown.orEmpty()
                val nextJson = ResourceDocumentCodec.appendAttachmentToDoc(
                    contentJson = baseJson,
                    url = inserted.url,
                    filename = inserted.filename,
                    mimeType = inserted.mimeType,
                    byteSize = inserted.byteSize,
                )
                val nextMd = ResourceDocumentCodec.appendAttachmentToMarkdown(
                    markdown = baseMd,
                    url = inserted.url,
                    filename = inserted.filename,
                )
                pendingMarkdown = nextMd
                pendingJson = nextJson
                bodyDirty = true
                save(nextMd to nextJson)
                _request.value = EditorRequest(
                    mode = Mode.Editor,
                    decision = EditorContentSource.Decision(useJson = true, payload = nextJson),
                    seq = ++seq,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _messages.emit(AppI18n.t("插入附件失败：${describe(e)}", "Failed to attach file: ${describe(e)}"))
                return@launch
            } finally {
                uploadProgress = null
            }
            if (!isLocal && stagedOffline) {
                _messages.emit(AppI18n.t("当前离线，附件已暂存本机，联网后自动上传", "Offline: attachment staged locally; will upload when online"))
            }
        }
    }

    suspend fun renameResource(
        target: ResourceTarget,
        newFilename: String,
        takeSnapshot: suspend () -> Pair<String, String>?,
    ) {
        val session = currentSession ?: error(AppI18n.t("登录已失效", "Session expired"))
        savePendingIfNeeded(takeSnapshot)
        val snap = if (editing && viewMode == NoteViewMode.RichText) takeSnapshot() else null
        val updated = repo.renameResource(session, memoId.value, target, newFilename, snap) ?: return
        applyExternalDocMutation(updated)
    }

    suspend fun deleteResource(
        target: ResourceTarget,
        takeSnapshot: suspend () -> Pair<String, String>?,
    ) {
        val session = currentSession ?: error(AppI18n.t("登录已失效", "Session expired"))
        savePendingIfNeeded(takeSnapshot)
        val snap = if (editing && viewMode == NoteViewMode.RichText) takeSnapshot() else null
        val updated = repo.deleteResource(session, memoId.value, target, snap) ?: return
        applyExternalDocMutation(updated)
    }

    private fun applyExternalDocMutation(updated: MemoDetail) {
        memo = updated
        title = updated.title.orEmpty()
        savedTitle = title
        savedMarkdown = updated.contentMarkdown
        savedJson = jsonOf(updated)
        bodyDirty = false
        pendingMarkdown = null
        pendingJson = null
        if (viewMode != NoteViewMode.RichText) {
            outlineController.load(updated.contentMarkdown, markClean = true)
            if (editing && viewMode == NoteViewMode.Outliner && readOnlyReason == null) {
                focusFirstEditableOutlineNode()
            }
        } else {
            val mode = if (editing) Mode.Editor else Mode.Viewer
            val decision = EditorContentSource.resolve(mode, savedJson.orEmpty(), updated.contentMarkdown)
            _request.value = EditorRequest(mode, decision, ++seq)
        }
        refreshWordCountNow(updated.contentMarkdown)
    }

    private fun applyFallbackMarkdownMutation(nextMarkdown: String, nextJson: String? = null) {
        savedMarkdown = nextMarkdown
        savedJson = nextJson
        bodyDirty = false
        pendingMarkdown = null
        pendingJson = null
        if (viewMode != NoteViewMode.RichText) {
            outlineController.load(nextMarkdown, markClean = true)
        } else {
            val editorMode = if (editing) Mode.Editor else Mode.Viewer
            _request.value = EditorRequest(
                editorMode,
                EditorContentSource.resolve(editorMode, nextJson.orEmpty(), nextMarkdown),
                ++seq,
            )
        }
        refreshWordCountNow(nextMarkdown)
    }

    private suspend fun commitFullDocMutation(
        scopeId: String,
        prevMd: String,
        prevJson: String?,
        nextMarkdown: String,
        noticeMessage: String,
    ) {
        lastAiUndo = AiUndoSnapshot(prevMd, prevJson, AiUndoKind.FullDoc)
        repo.saveLocal(scopeId, memoId.value, title, nextMarkdown, contentJson = null)
        val updated = repo.resolveMemo(scopeId, memoId.value)
        if (updated != null) {
            applyExternalDocMutation(updated)
        } else {
            applyFallbackMarkdownMutation(nextMarkdown, null)
        }
        _notices.emit(NoteNotice(noticeMessage, actionLabel = AppI18n.t("撤销", "Undo"), action = NoticeAction.UndoAi))
    }

    fun showMessage(message: String) {
        _messages.tryEmit(message)
    }

    suspend fun currentMarkdownForAi(takeSnapshot: suspend () -> Pair<String, String>?): String {
        if (viewMode != NoteViewMode.RichText) {
            return if (outlineController.state.dirty) {
                outlineController.serializeMarkdown()
            } else {
                savedMarkdown
            }
        }
        if (editing) {
            takeSnapshot()?.first?.let { return it }
        }
        return pendingMarkdown ?: memo?.contentMarkdown ?: savedMarkdown
    }

    fun applyAiDraft(
        draftMarkdown: String,
        mode: AiApplyMode,
        selectionMode: Boolean,
        outlinerSelection: OutlineTextSelection? = null,
        richSelection: AiEditorSelection? = null,
        editorApplySelection: suspend (String, Boolean) -> Boolean,
        viewerApplySelection: suspend (String, Boolean) -> Pair<String, String>? = { _, _ -> null },
        takeSnapshot: suspend () -> Pair<String, String>?,
    ) {
        val s = scope ?: return
        val row = memo ?: return
        if (readOnlyReason != null) {
            _messages.tryEmit(readOnlyReason!!)
            return
        }
        val cleanDraft = draftMarkdown.trim()
        if (cleanDraft.isEmpty()) return

        viewModelScope.launch {
            saveJob?.cancel()
            val (prevMd, prevJson) = effectiveMarkdownForMutation(row, takeSnapshot)

            if (selectionMode) {
                val append = mode == AiApplyMode.Append
                val selectedText = richSelection?.let { it.markdown.ifBlank { it.text } }.orEmpty()
                val fallbackMarkdown = if (richSelection != null && richSelection.from < 0) {
                    SelectionMarkdownReplacer.replaceUniqueSelection(
                        fullMarkdown = prevMd,
                        selectedText = selectedText,
                        replacement = cleanDraft,
                        append = append,
                    )
                } else {
                    null
                }
                val route = resolvePartialApplyRoute(
                    viewMode = viewMode,
                    editing = editing,
                    hasOutlinerSelection = outlinerSelection != null,
                    richSelectionFrom = richSelection?.from,
                    hasUniqueMarkdownMatch = fallbackMarkdown != null,
                )
                when (route) {
                    PartialApplyRoute.OutlinerPartial -> {
                        val sel = outlinerSelection!!
                        val applied = outlineController.replaceSelection(
                            nodeId = sel.nodeId,
                            start = sel.start,
                            end = sel.end,
                            replacement = cleanDraft,
                            append = append,
                        )
                        if (applied) {
                            lastAiUndo = AiUndoSnapshot(prevMd, prevJson, AiUndoKind.OutlinerSelection)
                            onOutlinerMutated()
                            _notices.emit(
                                NoteNotice(
                                    AppI18n.t("已应用到选中内容", "Applied to selection"),
                                    actionLabel = AppI18n.t("撤销", "Undo"),
                                    action = NoticeAction.UndoAi,
                                ),
                            )
                        } else {
                            _messages.emit(AppI18n.t("选区已失效，请重新选中后再试。", "Selection expired. Please select again and retry."))
                        }
                    }
                    PartialApplyRoute.RichEditorPartial -> {
                        val applied = editorApplySelection(cleanDraft, append)
                        if (applied) {
                            val postSnap = takeSnapshot()
                            val nextMd = postSnap?.first ?: prevMd
                            val nextJson = postSnap?.second ?: prevJson
                            pendingMarkdown = nextMd
                            pendingJson = nextJson
                            bodyDirty = true
                            refreshWordCountNow(nextMd)
                            lastAiUndo = AiUndoSnapshot(prevMd, prevJson, AiUndoKind.RichTextSelection)
                            save(postSnap)
                            _notices.emit(
                                NoteNotice(
                                    AppI18n.t("已应用到选中内容", "Applied to selection"),
                                    actionLabel = AppI18n.t("撤销", "Undo"),
                                    action = NoticeAction.UndoAi,
                                ),
                            )
                        } else {
                            _messages.emit(AppI18n.t("选区已失效，请重新选中后再试。", "Selection expired. Please select again and retry."))
                        }
                    }
                    PartialApplyRoute.RichViewerPartial -> {
                        val postSnap = viewerApplySelection(cleanDraft, append)
                        if (postSnap != null) {
                            val canonicalJson = runCatching {
                                EdgeJson.encodeToString(JsonElement.serializer(), EdgeJson.parseToJsonElement(postSnap.second))
                            }.getOrDefault(postSnap.second)
                            lastAiUndo = AiUndoSnapshot(prevMd, prevJson, AiUndoKind.RichTextSelection)
                            savedMarkdown = postSnap.first
                            savedJson = canonicalJson
                            pendingMarkdown = postSnap.first
                            pendingJson = canonicalJson
                            bodyDirty = false
                            refreshWordCountNow(postSnap.first)
                            // Update _request without incrementing seq so WebView does not reload or lose scroll.
                            _request.value = EditorRequest(
                                Mode.Viewer,
                                EditorContentSource.resolve(Mode.Viewer, canonicalJson, postSnap.first),
                                seq,
                            )
                            runCatching { EdgeJson.parseToJsonElement(canonicalJson) }.getOrNull()?.let { parsedJson ->
                                memo = memo?.copy(contentMarkdown = postSnap.first, contentJson = parsedJson)
                            }
                            repo.saveLocal(s, memoId.value, title, postSnap.first, postSnap.second)
                            _notices.emit(
                                NoteNotice(
                                    AppI18n.t("已应用到选中内容", "Applied to selection"),
                                    actionLabel = AppI18n.t("撤销", "Undo"),
                                    action = NoticeAction.UndoAi,
                                ),
                            )
                        } else {
                            _messages.emit(AppI18n.t("选区已失效，请重新选中后再试。", "Selection expired. Please select again and retry."))
                        }
                    }
                    PartialApplyRoute.UniqueMarkdownFallback -> {
                        if (fallbackMarkdown != null) {
                            commitFullDocMutation(s, prevMd, prevJson, fallbackMarkdown, AppI18n.t("已应用到选中内容", "Applied to selection"))
                        } else {
                            _messages.emit(
                                AppI18n.t(
                                    "选区包含复杂格式或正文存在多处相同内容，请进入编辑态或扩大选区后再试。",
                                    "Selection contains complex formatting or appears multiple times. Enter edit mode or expand your selection.",
                                ),
                            )
                        }
                    }
                    PartialApplyRoute.AbortSelectionInvalid -> {
                        val msg = if (viewMode == NoteViewMode.RichText && richSelection != null && richSelection.from < 0) {
                            AppI18n.t(
                                "选区包含复杂格式或正文存在多处相同内容，请进入编辑态或扩大选区后再试。",
                                "Selection contains complex formatting or appears multiple times. Enter edit mode or expand your selection.",
                            )
                        } else {
                            AppI18n.t("选区已失效，请重新选中后再试。", "Selection expired. Please select again and retry.")
                        }
                        _messages.emit(msg)
                    }
                }
                return@launch
            }

            val nextMarkdown = when (mode) {
                AiApplyMode.Append -> {
                    val base = prevMd.trimEnd()
                    if (base.isEmpty()) cleanDraft else "$base\n\n$cleanDraft"
                }
                AiApplyMode.Replace -> cleanDraft
            }
            val msg = if (mode == AiApplyMode.Replace) {
                AppI18n.t("已替换笔记正文", "Replaced note content")
            } else {
                AppI18n.t("已追加到笔记末尾", "Appended to note")
            }
            commitFullDocMutation(s, prevMd, prevJson, nextMarkdown, msg)
        }
    }

    fun undoLastAiApply(
        editorUndo: suspend () -> Boolean,
        takeSnapshot: suspend () -> Pair<String, String>?,
    ) {
        val undo = lastAiUndo ?: return
        val s = scope ?: return
        viewModelScope.launch {
            saveJob?.cancel()
            lastAiUndo = null
            when (undo.kind) {
                AiUndoKind.RichTextSelection -> {
                    if (editing && viewMode == NoteViewMode.RichText && editorUndo()) {
                        val postSnap = takeSnapshot()
                        if (postSnap != null) {
                            pendingMarkdown = postSnap.first
                            pendingJson = postSnap.second
                            bodyDirty = true
                            refreshWordCountNow(postSnap.first)
                            save(postSnap)
                            _messages.emit(AppI18n.t("已撤销 AI 修改", "Reverted AI edit"))
                            return@launch
                        }
                    }
                }
                AiUndoKind.OutlinerSelection -> {
                    if (viewMode != NoteViewMode.RichText && outlineController.undo()) {
                        onOutlinerMutated()
                        if (!editing) {
                            save(null)
                        }
                        _messages.emit(AppI18n.t("已撤销 AI 修改", "Reverted AI edit"))
                        return@launch
                    }
                }
                AiUndoKind.FullDoc -> Unit
            }
            repo.saveLocal(s, memoId.value, title, undo.markdown, undo.json)
            val updated = repo.resolveMemo(s, memoId.value)
            if (updated != null) {
                applyExternalDocMutation(updated)
            } else {
                applyFallbackMarkdownMutation(undo.markdown, undo.json)
            }
            _messages.emit(AppI18n.t("已撤销 AI 修改", "Reverted AI edit"))
        }
    }

    fun saveAiDraftAsNewNote(draftMarkdown: String, actionLabel: String) {
        val s = scope ?: return
        val targetNotebookId = memo?.notebookId ?: notebooks.value.firstOrNull()?.id ?: return
        val cleanLabel = actionLabel.substringBefore('：').substringBefore(':').take(20)
        val newTitle = "${displayTitle(memo?.title)} · $cleanLabel".take(160)
        viewModelScope.launch {
            runCatching {
                repo.createLocalMemo(
                    scope = s,
                    notebookId = targetNotebookId,
                    title = newTitle,
                    contentMarkdown = draftMarkdown.trim(),
                    tags = memo?.tags.orEmpty(),
                )
            }.onSuccess { created ->
                _notices.emit(
                    NoteNotice(
                        message = AppI18n.t("已存为新笔记", "Saved as new note"),
                        actionLabel = AppI18n.t("打开", "Open"),
                        action = NoticeAction.OpenCreatedNote,
                        targetMemoId = created.id,
                    ),
                )
            }.onFailure {
                _messages.emit(AppI18n.t("创建新笔记失败：${describe(it)}", "Failed to create note: ${describe(it)}"))
            }
        }
    }

    fun addSuggestedTag(tag: String, takeSnapshot: suspend () -> Pair<String, String>?) {
        val current = memo ?: return
        val merged = MemoTags.normalize(current.tags + tag)
        if (merged.size == current.tags.size) return
        updateTags(merged, takeSnapshot)
    }

    suspend fun suggestAiTags(takeSnapshot: suspend () -> Pair<String, String>?): List<AiTagSuggestion> {
        val session = currentSession ?: error(AppI18n.t("请先登录", "Please sign in first"))
        if (!LocalWorkspaceRules.capabilitiesFor(session).aiTagSuggestions) return emptyList()
        val body = currentMarkdownForAi(takeSnapshot)
        return container.ai.suggestTags(
            session = session,
            input = AiTagSuggestionsBody(
                title = if (editing) title else memo?.title.orEmpty(),
                contentMarkdown = body,
                currentTags = memo?.tags.orEmpty(),
                locale = AppI18n.apiLocale,
            ),
        )
    }

    fun insertVoiceNote(
        context: Context,
        transcript: String,
        audioFile: File?,
        takeSnapshot: suspend () -> Pair<String, String>?,
    ) {
        val cleanTranscript = transcript.trim()
        if (cleanTranscript.isEmpty() && audioFile == null) return
        val session = currentSession ?: run {
            audioFile?.delete()
            return
        }
        if (readOnlyReason != null) {
            audioFile?.delete()
            _messages.tryEmit(readOnlyReason!!)
            return
        }
        if (audioFile != null && uploadProgress != null) {
            audioFile.delete()
            _messages.tryEmit(AppI18n.t("正在处理其他附件，请稍候…", "Processing another attachment, please wait…"))
            return
        }
        val appContext = context.applicationContext
        viewModelScope.launch {
            saveJob?.cancel()
            val row = memo ?: repo.resolveMemo(session.scope, memoId.value) ?: run {
                audioFile?.delete()
                return@launch
            }
            val (prevMd, prevJson) = effectiveMarkdownForMutation(row, takeSnapshot)
            var stagedOffline = false
            try {
                var nextMd = if (cleanTranscript.isNotEmpty()) {
                    val base = prevMd.trimEnd()
                    if (base.isEmpty()) cleanTranscript else "$base\n\n$cleanTranscript"
                } else {
                    prevMd
                }
                var nextJson: String? = if (cleanTranscript.isEmpty()) prevJson else null

                if (audioFile != null && audioFile.isFile && audioFile.length() > 0L) {
                    val prepared = PreparedUploadFile(
                        file = audioFile,
                        filename = audioFile.name,
                        mimeType = "audio/mp4",
                        byteSize = audioFile.length(),
                        isImage = false,
                    )
                    val isLocal = session.isLocal
                    val isOnline = !isLocal && NotesRepository.isNetworkLikelyAvailable(appContext)
                    uploadProgress = UploadProgress(
                        label = resolveVoiceProgressLabel(isLocal = isLocal, isOnline = isOnline, filename = prepared.filename),
                        fraction = if (isOnline) 0f else null,
                    )
                    val inserted = repo.uploadOrStageResource(
                        session = session,
                        memoId = memoId.value,
                        prepared = prepared,
                        isOnline = isOnline,
                    ) { uploaded, total ->
                        if (total > 0L) {
                            uploadProgress = UploadProgress(
                                label = AppI18n.t("正在上传录音 ${prepared.filename}…", "Uploading recording ${prepared.filename}…"),
                                fraction = (uploaded.toFloat() / total.toFloat()).coerceIn(0f, 1f),
                            )
                        }
                    }
                    if (inserted.resolvedMemoId != memoId.value) memoId.value = inserted.resolvedMemoId
                    stagedOffline = inserted.isOfflineStaged
                    nextMd = ResourceDocumentCodec.appendAttachmentToMarkdown(
                        markdown = nextMd,
                        url = inserted.url,
                        filename = inserted.filename,
                    )
                    if (nextJson != null) {
                        nextJson = ResourceDocumentCodec.appendAttachmentToDoc(
                            contentJson = nextJson,
                            url = inserted.url,
                            filename = inserted.filename,
                            mimeType = inserted.mimeType,
                            byteSize = inserted.byteSize,
                        )
                    }
                }

                lastAiUndo = AiUndoSnapshot(prevMd, prevJson, AiUndoKind.FullDoc)
                repo.saveLocal(session.scope, memoId.value, title, nextMd, contentJson = nextJson)
                val updated = repo.resolveMemo(session.scope, memoId.value)
                if (updated != null) {
                    applyExternalDocMutation(updated)
                } else {
                    applyFallbackMarkdownMutation(nextMd, nextJson)
                }
                val noticeMsg = when {
                    stagedOffline -> AppI18n.t("语音内容已插入，录音已暂存本机", "Voice note inserted; audio staged locally")
                    cleanTranscript.isNotEmpty() -> AppI18n.t("已插入语音转写内容", "Voice transcript inserted")
                    else -> AppI18n.t("已插入录音附件", "Audio recording attached")
                }
                _notices.emit(NoteNotice(noticeMsg, actionLabel = AppI18n.t("撤销", "Undo"), action = NoticeAction.UndoAi))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                withContext(Dispatchers.IO) {
                    if (audioFile?.exists() == true) audioFile.delete()
                }
                _messages.emit(AppI18n.t("插入语音笔记失败：${describe(e)}", "Failed to insert voice note: ${describe(e)}"))
            } finally {
                uploadProgress = null
            }
        }
    }

    fun saveVoiceAsNewNote(context: Context, transcript: String, audioFile: File?) {
        val cleanTranscript = transcript.trim()
        if (cleanTranscript.isEmpty() && audioFile == null) return
        val session = currentSession ?: run {
            audioFile?.delete()
            return
        }
        val s = session.scope
        val targetNotebookId = memo?.notebookId ?: notebooks.value.firstOrNull()?.id ?: run {
            audioFile?.delete()
            _messages.tryEmit(AppI18n.t("未找到可用笔记本", "No notebook available"))
            return
        }
        val appContext = context.applicationContext
        val firstLine = cleanTranscript.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        val newTitle = if (firstLine.isNotEmpty()) firstLine.take(36) else AppI18n.t("语音速记", "Voice Note")
        viewModelScope.launch {
            try {
                val created = repo.createLocalMemo(
                    scope = s,
                    notebookId = targetNotebookId,
                    title = newTitle,
                    contentMarkdown = cleanTranscript,
                    tags = memo?.tags.orEmpty(),
                )
                var finalId = created.id
                if (audioFile != null && audioFile.isFile && audioFile.length() > 0L) {
                    val prepared = PreparedUploadFile(
                        file = audioFile,
                        filename = audioFile.name,
                        mimeType = "audio/mp4",
                        byteSize = audioFile.length(),
                        isImage = false,
                    )
                    val isOnline = !session.isLocal && NotesRepository.isNetworkLikelyAvailable(appContext)
                    val inserted = repo.uploadOrStageResource(
                        session = session,
                        memoId = finalId,
                        prepared = prepared,
                        isOnline = isOnline,
                    )
                    finalId = inserted.resolvedMemoId
                    val nextMd = ResourceDocumentCodec.appendAttachmentToMarkdown(
                        markdown = cleanTranscript,
                        url = inserted.url,
                        filename = inserted.filename,
                    )
                    repo.saveLocal(s, finalId, newTitle, nextMd, contentJson = null)
                }
                _notices.emit(
                    NoteNotice(
                        message = AppI18n.t("已保存为新笔记", "Saved as new note"),
                        actionLabel = AppI18n.t("打开", "Open"),
                        action = NoticeAction.OpenCreatedNote,
                        targetMemoId = finalId,
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                withContext(Dispatchers.IO) {
                    if (audioFile?.exists() == true) audioFile.delete()
                }
                _messages.emit(AppI18n.t("创建语音笔记失败：${describe(e)}", "Failed to create voice note: ${describe(e)}"))
            }
        }
    }

    suspend fun transcribeResource(
        target: ResourceTarget,
        rawFile: File,
        mimeType: String,
        takeSnapshot: suspend () -> Pair<String, String>?,
    ) {
        val session = currentSession ?: error(AppI18n.t("请先登录", "Please sign in first"))
        if (!LocalWorkspaceRules.capabilitiesFor(session).voiceTranscription) {
            error(AppI18n.t("本地模式不支持语音转写", "Voice transcription is not available in local mode"))
        }
        if (readOnlyReason != null) error(readOnlyReason!!)
        val result = if (PendingResourceStore.isLocalResourceId(target.resourceId) || memoId.value.startsWith("local:")) {
            container.speech.transcribeAudioFile(
                session = session,
                file = rawFile,
                mimeType = mimeType,
            )
        } else {
            container.speech.transcribeNoteResource(
                session = session,
                memoId = memoId.value,
                resourceId = target.resourceId,
                localFile = rawFile,
                mimeType = mimeType,
            )
        }
        val heading = "### ${AppI18n.t("语音转写", "Voice Transcript")} (${target.filename})\n\n${result.text.trim()}"
        saveJob?.cancel()
        val row = memo ?: repo.resolveMemo(session.scope, memoId.value) ?: error(AppI18n.t("笔记不存在", "Note not found"))
        val (prevMd, prevJson) = effectiveMarkdownForMutation(row, takeSnapshot)
        val base = prevMd.trimEnd()
        val nextMd = if (base.isEmpty()) heading else "$base\n\n$heading"
        lastAiUndo = AiUndoSnapshot(prevMd, prevJson, AiUndoKind.FullDoc)
        repo.saveLocal(session.scope, memoId.value, title, nextMd, contentJson = null)
        repo.resolveMemo(session.scope, memoId.value)?.let(::applyExternalDocMutation)
        val label = if (result.usedRelay) {
            AppI18n.t("已通过中继完成转写并追加到末尾", "Transcribed via relay and appended to note")
        } else {
            AppI18n.t("已完成语音转写并追加到末尾", "Transcribed and appended to note")
        }
        _notices.emit(NoteNotice(label, actionLabel = AppI18n.t("撤销", "Undo"), action = NoticeAction.UndoAi))
    }

    /** Leaves edit mode after saving the editor's final state. */
    fun finishEditing(snapshot: Pair<String, String>?) {
        viewModelScope.launch {
            switchModeJob?.join()
            saveJob?.cancel()
            val savedOk = save(if (viewMode == NoteViewMode.RichText) snapshot else null)
            editing = false
            if (savedOk) {
                bodyDirty = false
                pendingMarkdown = null
                pendingJson = null
            }
            memo?.let { row ->
                val latest = scope?.let { repo.resolveMemo(it, row.id) } ?: row
                memo = latest
                savedTitle = latest.title.orEmpty()
                savedMarkdown = latest.contentMarkdown
                savedJson = jsonOf(latest)
                refreshWordCountNow(latest.contentMarkdown)
                if (viewMode == NoteViewMode.RichText) {
                    _request.value = EditorRequest(Mode.Viewer, EditorContentSource.resolve(Mode.Viewer, jsonOf(latest), latest.contentMarkdown), ++seq)
                } else {
                    outlineController.focusNode(null)
                }
            }
            if (shouldRequestSyncOnNoteMutation(scope, currentSession)) {
                container.sync.requestSync(300)
            }
        }
    }

    /** Called when the screen closes: saves, and drops a new note that was left empty. */
    suspend fun onLeave(snapshot: Pair<String, String>?) {
        switchModeJob?.join()
        saveJob?.cancel()
        if (editing || (viewMode != NoteViewMode.RichText && outlineController.state.dirty)) {
            save(if (viewMode == NoteViewMode.RichText) snapshot else null)
        }
        val s = scope ?: return
        val row = repo.resolveMemo(s, memoId.value) ?: return
        val json = jsonOf(row)
        val hasMediaOrLink = json.contains("\"image\"") || json.contains("\"link\"")
        val empty = row.title.isNullOrBlank() && row.contentMarkdown.isBlank() && row.tags.isEmpty() && !hasMediaOrLink
        if (empty && row.id.startsWith("local:")) repo.discardLocal(s, row.id)
        else if (shouldRequestSyncOnNoteMutation(s, currentSession)) container.sync.requestSync(300)
    }

    /** Saves without leaving the screen (app sent to background). */
    fun saveInBackground(snapshot: Pair<String, String>?) {
        if (!editing && (viewMode == NoteViewMode.RichText || !outlineController.state.dirty)) return
        saveJob?.cancel()
        container.appScope.launch(Dispatchers.Main.immediate) {
            save(if (viewMode == NoteViewMode.RichText) snapshot else null)
        }
    }

    fun delete(onDone: () -> Unit) {
        val session = currentSession ?: return
        viewModelScope.launch {
            saveJob?.cancel()
            runCatching { repo.deleteMemo(session, memoId.value) }
                .onSuccess { onDone() }
                .onFailure { _messages.emit(AppI18n.t("删除失败：${describe(it)}", "Delete failed: ${describe(it)}")) }
        }
    }

    private fun jsonOf(row: MemoDetail): String = EdgeJson.encodeToString(kotlinx.serialization.json.JsonElement.serializer(), row.contentJson)
}
