package com.nullptr.evernotes.ui.note

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nullptr.evernotes.AppContainer
import com.nullptr.evernotes.data.api.EdgeJson
import com.nullptr.evernotes.data.api.MemoDetail
import com.nullptr.evernotes.data.sync.describe
import com.nullptr.evernotes.editor.EditorContentSource
import com.nullptr.evernotes.editor.EditorContentSource.Mode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What the editor WebView should show. [seq] changes whenever the content must be re-pushed. */
data class EditorRequest(val mode: Mode, val decision: EditorContentSource.Decision, val seq: Int)

@OptIn(ExperimentalCoroutinesApi::class)
class NoteViewModel(
    private val container: AppContainer,
    initialId: String,
    startEditing: Boolean,
) : ViewModel() {
    private val repo = container.notes
    private val scope = container.sessions.session.value?.scope

    private val memoId = MutableStateFlow(initialId)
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

    private val _request = MutableStateFlow<EditorRequest?>(null)
    val request: StateFlow<EditorRequest?> = _request.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages

    // Last values written to storage, to skip no-op saves.
    private var savedTitle = ""
    private var savedMarkdown = ""
    private var pendingMarkdown: String? = null
    private var pendingJson: String? = null
    private var bodyDirty = false
    private var saveJob: Job? = null
    private val saveMutex = Mutex()
    private var seq = 0
    private var wantsEditing = startEditing

    init {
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
    }

    private fun onMemoLoaded(row: MemoDetail) {
        val first = memo == null
        memo = row
        missing = false
        readOnlyReason = when {
            row.isDeleted -> "这条笔记在回收站中"
            else -> EditorContentSource.blocksRichTextEdit(row.contentMarkdown)?.let { "${it}请在网页端编辑" }
        }
        if (first) {
            title = row.title.orEmpty()
            savedTitle = title
            savedMarkdown = row.contentMarkdown
            if (wantsEditing && readOnlyReason == null) startEditing() else pushViewer(row)
        } else if (!editing) {
            // Server or sync updates refresh the reader; never while the user is typing.
            title = row.title.orEmpty()
            savedTitle = title
            savedMarkdown = row.contentMarkdown
            pushViewer(row)
        }
    }

    private fun pushViewer(row: MemoDetail) {
        val decision = EditorContentSource.resolve(Mode.Viewer, jsonOf(row), row.contentMarkdown)
        val current = _request.value
        if (current != null && current.mode == Mode.Viewer && current.decision == decision) return
        _request.value = EditorRequest(Mode.Viewer, decision, ++seq)
    }

    fun startEditing() {
        val row = memo ?: return
        if (readOnlyReason != null) {
            _messages.tryEmit(readOnlyReason!!)
            return
        }
        editing = true
        val decision = EditorContentSource.resolve(Mode.Editor, jsonOf(row), row.contentMarkdown)
        _request.value = EditorRequest(Mode.Editor, decision, ++seq)
    }

    fun onTitleChange(value: String) {
        title = value.take(160)
        scheduleSave()
    }

    fun onEditorChange(markdown: String, json: String) {
        if (!editing) return
        bodyDirty = true
        pendingMarkdown = markdown
        pendingJson = json
        scheduleSave()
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
    private suspend fun save(snapshot: Pair<String, String>? = null) = saveMutex.withLock {
        val s = scope ?: return@withLock
        if (bodyDirty) snapshot?.let { (md, json) -> pendingMarkdown = md; pendingJson = json }
        val markdown = if (bodyDirty) pendingMarkdown ?: savedMarkdown else savedMarkdown
        if (title == savedTitle && markdown == savedMarkdown) return@withLock
        try {
            repo.saveLocal(s, memoId.value, title, markdown, if (bodyDirty) pendingJson else null)
            savedTitle = title
            savedMarkdown = markdown
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _messages.emit("保存失败：${describe(e)}")
        }
    }

    /** Leaves edit mode after saving the editor's final state. */
    fun finishEditing(snapshot: Pair<String, String>?) {
        viewModelScope.launch {
            saveJob?.cancel()
            save(snapshot)
            editing = false
            bodyDirty = false
            pendingMarkdown = null
            pendingJson = null
            memo?.let { row ->
                val latest = scope?.let { repo.resolveMemo(it, row.id) } ?: row
                memo = latest
                _request.value = EditorRequest(Mode.Viewer, EditorContentSource.resolve(Mode.Viewer, jsonOf(latest), latest.contentMarkdown), ++seq)
            }
            container.sync.requestSync(300)
        }
    }

    /** Called when the screen closes: saves, and drops a new note that was left empty. */
    suspend fun onLeave(snapshot: Pair<String, String>?) {
        saveJob?.cancel()
        if (editing) save(snapshot)
        val s = scope ?: return
        val row = repo.resolveMemo(s, memoId.value) ?: return
        val empty = row.title.isNullOrBlank() && row.contentMarkdown.isBlank()
        if (empty && row.id.startsWith("local:")) repo.discardLocal(s, row.id)
        else container.sync.requestSync(300)
    }

    /** Saves without leaving the screen (app sent to background). */
    fun saveInBackground(snapshot: Pair<String, String>?) {
        if (!editing) return
        container.appScope.launch { save(snapshot) }
    }

    fun delete(onDone: () -> Unit) {
        val session = container.sessions.session.value ?: return
        viewModelScope.launch {
            saveJob?.cancel()
            runCatching { repo.deleteMemo(session, memoId.value) }
                .onSuccess { onDone() }
                .onFailure { _messages.emit("删除失败：${describe(it)}") }
        }
    }

    private fun jsonOf(row: MemoDetail): String = EdgeJson.encodeToString(kotlinx.serialization.json.JsonElement.serializer(), row.contentJson)
}
