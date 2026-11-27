package com.nullptr.evernotes.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nullptr.evernotes.AppContainer
import com.nullptr.evernotes.data.NotesRepository
import com.nullptr.evernotes.data.api.Notebook
import com.nullptr.evernotes.data.db.MemoListRow
import com.nullptr.evernotes.data.sync.describe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class HomeViewModel(private val container: AppContainer) : ViewModel() {
    private val repo = container.notes
    private val session = container.sessions.session

    val user = session.map { it?.user }.stateIn(viewModelScope, SharingStarted.Eagerly, session.value?.user)
    val baseUrl = session.map { it?.baseUrl }.stateIn(viewModelScope, SharingStarted.Eagerly, session.value?.baseUrl)
    val syncState = container.sync.state

    /** null = all notes. Starts at the notebook chosen last time. */
    val selectedNotebookId = MutableStateFlow(session.value?.scope?.let(container.uiPreferences::lastNotebookId))
    val query = MutableStateFlow("")
    val expanded = MutableStateFlow<Set<String>>(emptySet())

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages

    private val _openNote = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val openNote: SharedFlow<String> = _openNote

    val notebooks: StateFlow<List<Notebook>> = session
        .flatMapLatest { s -> if (s == null) flowOf(emptyList()) else repo.notebooks(s.scope) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val tree = combine(notebooks, expanded) { list, open -> NotesRepository.flattenTree(list, open) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val memos: StateFlow<List<MemoListRow>> = combine(session, selectedNotebookId, query.debounce(200), notebooks) { s, nb, q, all ->
        Triple(s, nb?.let { NotesRepository.subtreeIds(all, it) }, q)
    }.flatMapLatest { (s, ids, q) ->
        if (s == null) emptyFlow() else repo.memos(s.scope, ids, q)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun selectNotebook(id: String?) {
        selectedNotebookId.value = id
        session.value?.scope?.let { container.uiPreferences.setLastNotebookId(it, id) }
    }

    init {
        // Fall back to all notes if the remembered notebook was deleted (on any device).
        // An empty list means the first sync has not finished yet, so it is not checked.
        viewModelScope.launch {
            notebooks.collect { list ->
                val selected = selectedNotebookId.value
                if (selected != null && list.isNotEmpty() && list.none { it.id == selected }) selectNotebook(null)
            }
        }
        // Show the remembered notebook's parents expanded so it is visible in the sidebar.
        viewModelScope.launch {
            val all = notebooks.first { it.isNotEmpty() }
            val byId = all.associateBy { it.id }
            var parent = selectedNotebookId.value?.let { byId[it]?.parentId }
            val open = mutableSetOf<String>()
            while (parent != null && parent in byId && open.add(parent)) parent = byId[parent]?.parentId
            if (open.isNotEmpty()) expanded.value = expanded.value + open
        }
    }

    fun toggleExpanded(id: String) {
        expanded.value = expanded.value.let { if (id in it) it - id else it + id }
    }

    fun refresh() {
        viewModelScope.launch { container.sync.syncNow(force = true) }
    }

    fun createNote() {
        val s = session.value ?: return
        val target = selectedNotebookId.value ?: notebooks.value.firstOrNull()?.id
        if (target == null) {
            _messages.tryEmit("还没有笔记本。请先同步，或在侧边栏新建一个笔记本。")
            return
        }
        viewModelScope.launch {
            val memo = repo.createLocalMemo(s.scope, target)
            _openNote.emit(memo.id)
        }
    }

    fun createNotebook(name: String) {
        val s = session.value ?: return
        if (name.isBlank()) return
        viewModelScope.launch {
            runCatching { repo.createNotebook(s, name, parentId = null) }
                .onSuccess { selectNotebook(it.id) }
                .onFailure { _messages.emit("新建笔记本失败：${describe(it)}") }
        }
    }

    fun deleteNote(id: String) {
        val s = session.value ?: return
        viewModelScope.launch {
            runCatching { repo.deleteMemo(s, id) }
                .onSuccess { _messages.emit("已移到回收站") }
                .onFailure { _messages.emit("删除失败：${describe(it)}") }
        }
    }
}
