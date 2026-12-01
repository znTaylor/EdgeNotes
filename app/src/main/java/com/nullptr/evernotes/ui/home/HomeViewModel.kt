package com.nullptr.evernotes.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nullptr.evernotes.AppContainer
import com.nullptr.evernotes.data.LocalWorkspaceRules
import com.nullptr.evernotes.data.MemoTags
import com.nullptr.evernotes.data.NotesRepository
import com.nullptr.evernotes.data.TemplateSeed
import com.nullptr.evernotes.data.api.Notebook
import com.nullptr.evernotes.data.api.TagSummary
import com.nullptr.evernotes.data.api.isInbox
import com.nullptr.evernotes.data.db.MemoListRow
import com.nullptr.evernotes.data.session.Session
import com.nullptr.evernotes.data.sync.describe
import com.nullptr.evernotes.i18n.AppI18n
import com.nullptr.evernotes.ui.theme.ThemeMode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface HomeSection {
    data object All : HomeSection
    data class Notebook(val id: String) : HomeSection
    data object Trash : HomeSection
}

internal fun resolveHomeMissingNotebookMessage(isLocal: Boolean): String =
    if (isLocal) {
        AppI18n.t(
            "还没有笔记本，请在侧边栏新建一个笔记本。",
            "No notebooks yet. Please create one from the sidebar.",
        )
    } else {
        AppI18n.t(
            "还没有笔记本。请先同步，或在侧边栏新建一个笔记本。",
            "No notebooks yet. Please sync first, or create one from the sidebar.",
        )
    }

internal fun shouldAllowHomeRefresh(session: Session?): Boolean =
    session != null && !session.isLocal

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class HomeViewModel(private val container: AppContainer) : ViewModel() {
    val repo: NotesRepository = container.notes
    val sessionState: StateFlow<Session?> = container.sessions.session
    val isLocalMode: StateFlow<Boolean> = sessionState
        .map { it?.isLocal == true }
        .stateIn(viewModelScope, SharingStarted.Eagerly, sessionState.value?.isLocal == true)

    val user = sessionState.map { it?.user }.stateIn(viewModelScope, SharingStarted.Eagerly, sessionState.value?.user)
    val baseUrl = sessionState.map { it?.baseUrl }.stateIn(viewModelScope, SharingStarted.Eagerly, sessionState.value?.baseUrl)
    val syncState = container.sync.state

    private val _section = MutableStateFlow<HomeSection>(
        sessionState.value?.scope?.let(container.uiPreferences::lastNotebookId)?.let(HomeSection::Notebook)
            ?: HomeSection.All,
    )
    val section: StateFlow<HomeSection> = _section.asStateFlow()

    val selectedNotebookId: StateFlow<String?> = section
        .map { (it as? HomeSection.Notebook)?.id }
        .stateIn(viewModelScope, SharingStarted.Eagerly, (_section.value as? HomeSection.Notebook)?.id)

    val selectedTag = MutableStateFlow<String?>(null)
    val query = MutableStateFlow("")
    val expanded = MutableStateFlow<Set<String>>(emptySet())

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages

    private val _openNote = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val openNote: SharedFlow<String> = _openNote

    val notebooks: StateFlow<List<Notebook>> = sessionState
        .flatMapLatest { s -> if (s == null) flowOf(emptyList()) else repo.notebooks(s.scope) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val tree = combine(notebooks, expanded) { list, open -> NotesRepository.flattenTree(list, open) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val tags: StateFlow<List<TagSummary>> = sessionState
        .flatMapLatest { s -> if (s == null) flowOf(emptyList()) else repo.tags(s.scope) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val trashCount: StateFlow<Int> = sessionState
        .flatMapLatest { s -> if (s == null) flowOf(0) else repo.deletedCount(s.scope) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    private data class QueryParams(
        val session: Session?,
        val section: HomeSection,
        val notebookIds: List<String>?,
        val tag: String?,
        val query: String,
    )

    val memos: StateFlow<List<MemoListRow>> = combine(
        sessionState,
        section,
        selectedTag,
        query.debounce(200),
        notebooks,
    ) { s, sec, tag, q, all ->
        val ids = (sec as? HomeSection.Notebook)?.let { NotesRepository.subtreeIds(all, it.id) }
        QueryParams(s, sec, ids, tag, q)
    }.flatMapLatest { params ->
        val s = params.session ?: return@flatMapLatest emptyFlow()
        when (params.section) {
            HomeSection.Trash -> repo.deletedMemos(s.scope, params.query)
            HomeSection.All, is HomeSection.Notebook -> repo.memos(
                scope = s.scope,
                notebookIds = params.notebookIds,
                query = params.query,
                tag = params.tag,
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        // Fall back to all notes if the remembered notebook was deleted (on any device).
        // An empty list means the first sync has not finished yet, so it is not checked.
        viewModelScope.launch {
            notebooks.collect { list ->
                val activeNb = (section.value as? HomeSection.Notebook)?.id
                if (activeNb != null && list.isNotEmpty() && list.none { it.id == activeNb }) {
                    selectAll()
                }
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

    fun selectAll() {
        _section.value = HomeSection.All
        sessionState.value?.scope?.let { container.uiPreferences.setLastNotebookId(it, null) }
    }

    fun selectNotebook(id: String?) {
        if (id == null) {
            selectAll()
            return
        }
        _section.value = HomeSection.Notebook(id)
        sessionState.value?.scope?.let { container.uiPreferences.setLastNotebookId(it, id) }
    }

    fun selectTrash() {
        selectedTag.value = null
        _section.value = HomeSection.Trash
    }

    fun selectTag(tag: String?) {
        selectedTag.value = tag
        if (_section.value is HomeSection.Trash) {
            _section.value = HomeSection.All
        }
    }

    fun toggleExpanded(id: String) {
        expanded.value = expanded.value.let { if (id in it) it - id else it + id }
    }

    fun refresh() {
        if (!shouldAllowHomeRefresh(sessionState.value)) return
        viewModelScope.launch { container.sync.syncNow(force = true) }
    }

    private fun resolveTargetNotebookId(): String? =
        selectedNotebookId.value
            ?: notebooks.value.firstOrNull { it.isInbox() }?.id
            ?: notebooks.value.firstOrNull()?.id

    fun createNote() {
        val s = sessionState.value ?: return
        val target = resolveTargetNotebookId()
        if (target == null) {
            _messages.tryEmit(resolveHomeMissingNotebookMessage(s.isLocal))
            return
        }
        val initialTags = selectedTag.value?.let { listOf(it) }.orEmpty()
        viewModelScope.launch {
            val memo = repo.createLocalMemo(s.scope, target, tags = initialTags)
            _openNote.emit(memo.id)
        }
    }

    fun createNoteFromTemplate(seed: TemplateSeed) {
        val s = sessionState.value ?: return
        if (!LocalWorkspaceRules.capabilitiesFor(s).cloudTemplates) return
        val target = resolveTargetNotebookId()
        if (target == null) {
            _messages.tryEmit(resolveHomeMissingNotebookMessage(s.isLocal))
            return
        }
        viewModelScope.launch {
            runCatching { repo.createMemoFromTemplate(s, target, seed) }
                .onSuccess { _openNote.emit(it.id) }
                .onFailure {
                    _messages.emit(
                        AppI18n.t(
                            "从模板新建失败：${describe(it)}",
                            "Failed to create from template: ${describe(it)}",
                        ),
                    )
                }
        }
    }

    fun createNotebook(name: String, parentId: String? = null) {
        val s = sessionState.value ?: return
        if (name.isBlank()) return
        viewModelScope.launch {
            runCatching { repo.createNotebook(s, name, parentId = parentId) }
                .onSuccess {
                    if (parentId != null) expanded.value = expanded.value + parentId
                    selectNotebook(it.id)
                }
                .onFailure {
                    _messages.emit(
                        AppI18n.t(
                            "新建笔记本失败：${describe(it)}",
                            "Failed to create notebook: ${describe(it)}",
                        ),
                    )
                }
        }
    }

    fun renameNotebook(id: String, newName: String) {
        val s = sessionState.value ?: return
        if (newName.isBlank()) return
        viewModelScope.launch {
            runCatching { repo.renameNotebook(s, id, newName) }
                .onSuccess { _messages.emit(AppI18n.t("已重命名笔记本", "Notebook renamed")) }
                .onFailure {
                    _messages.emit(
                        AppI18n.t(
                            "重命名失败：${describe(it)}",
                            "Rename failed: ${describe(it)}",
                        ),
                    )
                }
        }
    }

    fun deleteNotebook(id: String) {
        val s = sessionState.value ?: return
        viewModelScope.launch {
            runCatching { repo.deleteNotebook(s, id) }
                .onSuccess {
                    _messages.emit(
                        AppI18n.t(
                            "已删除笔记本（笔记已移入回收站）",
                            "Notebook deleted (notes moved to Trash)",
                        ),
                    )
                }
                .onFailure {
                    _messages.emit(
                        AppI18n.t(
                            "删除笔记本失败：${describe(it)}",
                            "Failed to delete notebook: ${describe(it)}",
                        ),
                    )
                }
        }
    }

    fun togglePin(memoId: String) {
        val s = sessionState.value ?: return
        viewModelScope.launch {
            runCatching { repo.togglePin(s, memoId) }
                .onSuccess { updated ->
                    if (updated != null) {
                        _messages.emit(
                            if (updated.isPinned) AppI18n.t("已置顶", "Pinned")
                            else AppI18n.t("已取消置顶", "Unpinned"),
                        )
                    }
                }
                .onFailure {
                    _messages.emit(
                        AppI18n.t(
                            "操作失败：${describe(it)}",
                            "Action failed: ${describe(it)}",
                        ),
                    )
                }
        }
    }

    fun moveNote(memoId: String, targetNotebookId: String) {
        val s = sessionState.value ?: return
        viewModelScope.launch {
            runCatching { repo.moveMemo(s, memoId, targetNotebookId) }
                .onSuccess { _messages.emit(AppI18n.t("已移动到目标笔记本", "Moved to notebook")) }
                .onFailure {
                    _messages.emit(
                        AppI18n.t(
                            "移动失败：${describe(it)}",
                            "Move failed: ${describe(it)}",
                        ),
                    )
                }
        }
    }

    fun deleteNote(id: String) {
        val s = sessionState.value ?: return
        viewModelScope.launch {
            runCatching { repo.deleteMemo(s, id) }
                .onSuccess { _messages.emit(AppI18n.t("已移到回收站", "Moved to Trash")) }
                .onFailure {
                    _messages.emit(
                        AppI18n.t(
                            "删除失败：${describe(it)}",
                            "Delete failed: ${describe(it)}",
                        ),
                    )
                }
        }
    }

    fun restoreNote(id: String) {
        val s = sessionState.value ?: return
        viewModelScope.launch {
            runCatching { repo.restoreMemo(s, id) }
                .onSuccess { _messages.emit(AppI18n.t("已从回收站恢复", "Restored from Trash")) }
                .onFailure {
                    _messages.emit(
                        AppI18n.t(
                            "恢复失败：${describe(it)}",
                            "Restore failed: ${describe(it)}",
                        ),
                    )
                }
        }
    }

    fun permanentDeleteNote(id: String) {
        val s = sessionState.value ?: return
        viewModelScope.launch {
            runCatching { repo.permanentDeleteMemo(s, id) }
                .onSuccess { _messages.emit(AppI18n.t("已彻底删除", "Permanently deleted")) }
                .onFailure {
                    _messages.emit(
                        AppI18n.t(
                            "彻底删除失败：${describe(it)}",
                            "Permanent delete failed: ${describe(it)}",
                        ),
                    )
                }
        }
    }

    fun emptyTrash() {
        val s = sessionState.value ?: return
        viewModelScope.launch {
            runCatching { repo.emptyTrash(s) }
                .onSuccess { count ->
                    _messages.emit(
                        AppI18n.t(
                            "已清空回收站（共删除 $count 条）",
                            if (count == 1) "Trash emptied (1 note deleted)" else "Trash emptied ($count notes deleted)",
                        ),
                    )
                }
                .onFailure {
                    _messages.emit(
                        AppI18n.t(
                            "清空失败：${describe(it)}",
                            "Empty Trash failed: ${describe(it)}",
                        ),
                    )
                }
        }
    }

    fun renameTag(oldTag: String, newName: String) {
        val s = sessionState.value ?: return
        val clean = newName.trim().trimStart('#').trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            runCatching { repo.renameTag(s, oldTag, clean) }
                .onSuccess {
                    if (selectedTag.value != null && MemoTags.hasExactTag(listOf(oldTag), selectedTag.value!!)) {
                        selectedTag.value = clean
                    }
                    _messages.emit(
                        AppI18n.t(
                            "已将标签 #$oldTag 重命名为 #$clean",
                            "Renamed tag #$oldTag to #$clean",
                        ),
                    )
                }
                .onFailure {
                    _messages.emit(
                        AppI18n.t(
                            "重命名标签失败：${describe(it)}",
                            "Failed to rename tag: ${describe(it)}",
                        ),
                    )
                }
        }
    }

    fun deleteTag(tag: String) {
        val s = sessionState.value ?: return
        viewModelScope.launch {
            runCatching { repo.deleteTag(s, tag) }
                .onSuccess {
                    if (selectedTag.value != null && MemoTags.hasExactTag(listOf(tag), selectedTag.value!!)) {
                        selectedTag.value = null
                    }
                    _messages.emit(
                        AppI18n.t(
                            "已从笔记中移除标签 #$tag",
                            "Removed tag #$tag from notes",
                        ),
                    )
                }
                .onFailure {
                    _messages.emit(
                        AppI18n.t(
                            "移除标签失败：${describe(it)}",
                            "Failed to remove tag: ${describe(it)}",
                        ),
                    )
                }
        }
    }

    fun batchMoveNotes(memoIds: List<String>, targetNotebookId: String, onDone: () -> Unit) {
        val s = sessionState.value ?: return
        if (memoIds.isEmpty()) return
        viewModelScope.launch {
            val res = repo.batchMoveMemos(s, memoIds, targetNotebookId)
            if (res.failed == 0) {
                _messages.emit(
                    AppI18n.t(
                        "已移动 ${res.succeeded} 条笔记",
                        if (res.succeeded == 1) "Moved 1 note" else "Moved ${res.succeeded} notes",
                    ),
                )
            } else {
                _messages.emit(
                    AppI18n.t(
                        "移动完成：成功 ${res.succeeded} 条，失败 ${res.failed} 条",
                        "Move complete: ${res.succeeded} succeeded, ${res.failed} failed",
                    ),
                )
            }
            onDone()
        }
    }

    fun batchAddTags(memoIds: List<String>, tagsToAdd: List<String>, onDone: () -> Unit) {
        val s = sessionState.value ?: return
        if (memoIds.isEmpty() || tagsToAdd.isEmpty()) return
        viewModelScope.launch {
            val res = repo.batchAddTagsToMemos(s, memoIds, tagsToAdd)
            if (res.failed == 0) {
                _messages.emit(
                    AppI18n.t(
                        "已为 ${res.succeeded} 条笔记添加标签",
                        if (res.succeeded == 1) "Added tags to 1 note" else "Added tags to ${res.succeeded} notes",
                    ),
                )
            } else {
                _messages.emit(
                    AppI18n.t(
                        "批量加标签完成：成功 ${res.succeeded} 条，失败 ${res.failed} 条",
                        "Batch tag complete: ${res.succeeded} succeeded, ${res.failed} failed",
                    ),
                )
            }
            onDone()
        }
    }

    fun batchDeleteNotes(memoIds: List<String>, onDone: () -> Unit) {
        val s = sessionState.value ?: return
        if (memoIds.isEmpty()) return
        viewModelScope.launch {
            val res = repo.batchDeleteMemos(s, memoIds)
            if (res.failed == 0) {
                _messages.emit(
                    AppI18n.t(
                        "已将 ${res.succeeded} 条笔记移入回收站",
                        if (res.succeeded == 1) "Moved 1 note to Trash" else "Moved ${res.succeeded} notes to Trash",
                    ),
                )
            } else {
                _messages.emit(
                    AppI18n.t(
                        "批量删除完成：成功 ${res.succeeded} 条，失败 ${res.failed} 条",
                        "Batch delete complete: ${res.succeeded} succeeded, ${res.failed} failed",
                    ),
                )
            }
            onDone()
        }
    }

    fun batchRestoreNotes(memoIds: List<String>, onDone: () -> Unit) {
        val s = sessionState.value ?: return
        if (memoIds.isEmpty()) return
        viewModelScope.launch {
            val res = repo.batchRestoreMemos(s, memoIds)
            if (res.failed == 0) {
                _messages.emit(
                    AppI18n.t(
                        "已恢复 ${res.succeeded} 条笔记",
                        if (res.succeeded == 1) "Restored 1 note" else "Restored ${res.succeeded} notes",
                    ),
                )
            } else {
                _messages.emit(
                    AppI18n.t(
                        "批量恢复完成：成功 ${res.succeeded} 条，失败 ${res.failed} 条",
                        "Batch restore complete: ${res.succeeded} succeeded, ${res.failed} failed",
                    ),
                )
            }
            onDone()
        }
    }

    fun batchPermanentDeleteNotes(memoIds: List<String>, onDone: () -> Unit) {
        val s = sessionState.value ?: return
        if (memoIds.isEmpty()) return
        viewModelScope.launch {
            val res = repo.batchPermanentDeleteMemos(s, memoIds)
            if (res.failed == 0) {
                _messages.emit(
                    AppI18n.t(
                        "已彻底删除 ${res.succeeded} 条笔记",
                        if (res.succeeded == 1) "Permanently deleted 1 note" else "Permanently deleted ${res.succeeded} notes",
                    ),
                )
            } else {
                _messages.emit(
                    AppI18n.t(
                        "批量彻底删除完成：成功 ${res.succeeded} 条，失败 ${res.failed} 条",
                        "Batch permanent delete complete: ${res.succeeded} succeeded, ${res.failed} failed",
                    ),
                )
            }
            onDone()
        }
    }

    fun toggleDarkMode(currentlyDark: Boolean) {
        container.uiPreferences.setThemeMode(if (currentlyDark) ThemeMode.Light else ThemeMode.Dark)
    }
}
