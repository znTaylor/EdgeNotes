package com.nullptr.evernotes.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Label
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nullptr.evernotes.data.LocalWorkspaceRules
import com.nullptr.evernotes.data.NotebookNode
import com.nullptr.evernotes.data.api.Notebook
import com.nullptr.evernotes.data.api.isInbox
import com.nullptr.evernotes.data.db.MemoListRow
import com.nullptr.evernotes.i18n.AppI18n
import com.nullptr.evernotes.i18n.LocalAppLanguage
import com.nullptr.evernotes.i18n.tr
import com.nullptr.evernotes.ui.common.ModernSearchField
import com.nullptr.evernotes.ui.common.ModernTextField
import com.nullptr.evernotes.ui.common.NotebookPickerSheet
import com.nullptr.evernotes.ui.common.displayTitle
import com.nullptr.evernotes.ui.common.formatRelative
import com.nullptr.evernotes.ui.note.TagPickerSheet
import com.nullptr.evernotes.ui.theme.LocalDarkTheme
import com.nullptr.evernotes.ui.theme.LocalNoteFontFamily
import kotlinx.coroutines.launch

internal fun resolveHomeDrawerSubtitle(isLocal: Boolean, baseUrl: String?): String =
    if (isLocal) {
        AppI18n.t("仅保存在本机", "Stored on this device only")
    } else {
        baseUrl.orEmpty().removePrefix("https://")
    }

internal fun resolveEmptyTrashMessage(isLocal: Boolean): String =
    if (isLocal) {
        AppI18n.t(
            "将永久删除回收站中的全部笔记，此操作不可恢复。",
            "All notes in Trash will be permanently deleted. This cannot be undone.",
        )
    } else {
        AppI18n.t(
            "将永久删除回收站中的全部笔记，此操作不可恢复（需联网）。",
            "All notes in Trash will be permanently deleted. This cannot be undone (requires internet).",
        )
    }

internal fun resolveBatchPermanentDeleteMessage(isLocal: Boolean, count: Int): String =
    if (isLocal) {
        AppI18n.t(
            "将永久删除选中的 ${count} 条笔记，此操作无法恢复。",
            if (count == 1) {
                "The selected note will be permanently deleted. This cannot be undone."
            } else {
                "The $count selected notes will be permanently deleted. This cannot be undone."
            },
        )
    } else {
        AppI18n.t(
            "将永久删除选中的 ${count} 条笔记，此操作无法恢复（需联网）。",
            if (count == 1) {
                "The selected note will be permanently deleted. This cannot be undone (requires internet)."
            } else {
                "The $count selected notes will be permanently deleted. This cannot be undone (requires internet)."
            },
        )
    }

internal fun resolveSinglePermanentDeleteMessage(isLocal: Boolean): String =
    if (isLocal) {
        AppI18n.t(
            "彻底删除后无法恢复，确定删除吗？",
            "Permanently deleting this note cannot be undone. Delete anyway?",
        )
    } else {
        AppI18n.t(
            "彻底删除后无法恢复（需联网），确定删除吗？",
            "Permanently deleting this note cannot be undone (requires internet). Delete anyway?",
        )
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    vm: HomeViewModel,
    onOpenNote: (id: String, edit: Boolean) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenCompanion: () -> Unit = {},
) {
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val session by vm.sessionState.collectAsState()
    val isLocal by vm.isLocalMode.collectAsState()
    val caps = remember(session) { LocalWorkspaceRules.capabilitiesFor(session) }
    val notebooks by vm.notebooks.collectAsState()
    val tree by vm.tree.collectAsState()
    val memos by vm.memos.collectAsState()
    val section by vm.section.collectAsState()
    val selectedNotebookId by vm.selectedNotebookId.collectAsState()
    val selectedTag by vm.selectedTag.collectAsState()
    val tags by vm.tags.collectAsState()
    val trashCount by vm.trashCount.collectAsState()
    val query by vm.query.collectAsState()
    val sync by vm.syncState.collectAsState()
    val user by vm.user.collectAsState()
    val baseUrl by vm.baseUrl.collectAsState()
    val lang = LocalAppLanguage.current

    var searching by remember { mutableStateOf(false) }
    var newNotebookParentId by remember { mutableStateOf<String?>(null) }
    var showCreateNotebookDialog by remember { mutableStateOf(false) }
    var renameNotebookTarget by remember { mutableStateOf<Notebook?>(null) }
    var deleteNotebookTarget by remember { mutableStateOf<Notebook?>(null) }
    var showTagFilterSheet by remember { mutableStateOf(false) }
    var showTemplatePicker by remember { mutableStateOf(false) }
    var moveMemoTarget by remember { mutableStateOf<MemoListRow?>(null) }
    var confirmEmptyTrash by remember { mutableStateOf(false) }

    // Multi-select batch state
    var selectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showBatchMovePicker by remember { mutableStateOf(false) }
    var showBatchTagPicker by remember { mutableStateOf(false) }
    var confirmBatchDelete by remember { mutableStateOf(false) }
    var confirmBatchPermDelete by remember { mutableStateOf(false) }

    fun exitSelection() {
        selectionMode = false
        selectedIds = emptySet()
    }

    fun toggleSelect(id: String) {
        selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
    }

    LaunchedEffect(section) { exitSelection() }
    BackHandler(enabled = selectionMode) { exitSelection() }

    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }
    LaunchedEffect(Unit) { vm.openNote.collect { onOpenNote(it, true) } }
    if (caps.sync) {
        LaunchedEffect(sync.lastError) { sync.lastError?.let { snackbar.showSnackbar(it) } }
    }

    val inTrash = section is HomeSection.Trash
    val title = when (val s = section) {
        HomeSection.Trash -> tr("回收站", "Trash")
        is HomeSection.Notebook -> notebooks.firstOrNull { it.id == s.id }?.let {
            LocalWorkspaceRules.displayNotebookName(it, lang)
        } ?: tr("全部笔记", "All Notes")
        HomeSection.All -> if (selectedTag != null) "#$selectedTag" else tr("全部笔记", "All Notes")
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet {
                NotebookDrawer(
                    userName = if (isLocal) {
                        tr("本地笔记", "Local Notes")
                    } else {
                        user?.displayName ?: user?.username.orEmpty()
                    },
                    subtitle = resolveHomeDrawerSubtitle(isLocal, baseUrl),
                    showCompanion = caps.aiCompanion,
                    showTemplates = caps.cloudTemplates,
                    totalCount = notebooks.sumOf { it.memoCount },
                    tagCount = tags.size,
                    trashCount = trashCount,
                    tree = tree,
                    section = section,
                    selectedTag = selectedTag,
                    expanded = vm.expanded.collectAsState().value,
                    onSelectAll = {
                        vm.selectTag(null)
                        vm.selectAll()
                        scope.launch { drawerState.close() }
                    },
                    onOpenCompanion = {
                        scope.launch { drawerState.close() }
                        onOpenCompanion()
                    },
                    onOpenTags = {
                        scope.launch { drawerState.close() }
                        showTagFilterSheet = true
                    },
                    onSelectTrash = {
                        vm.selectTrash()
                        scope.launch { drawerState.close() }
                    },
                    onNewFromTemplate = {
                        scope.launch { drawerState.close() }
                        showTemplatePicker = true
                    },
                    onSelectNotebook = { nbId ->
                        vm.selectNotebook(nbId)
                        scope.launch { drawerState.close() }
                    },
                    onToggle = vm::toggleExpanded,
                    onNewNotebook = { parentId ->
                        newNotebookParentId = parentId
                        showCreateNotebookDialog = true
                    },
                    onRenameNotebook = { renameNotebookTarget = it },
                    onDeleteNotebook = { deleteNotebookTarget = it },
                    onSettings = {
                        scope.launch { drawerState.close() }
                        onOpenSettings()
                    },
                    onToggleDarkMode = vm::toggleDarkMode,
                )
            }
        },
    ) {
        Scaffold(
            topBar = {
                Column {
                    if (selectionMode) {
                        TopAppBar(
                            navigationIcon = {
                                IconButton(onClick = ::exitSelection) {
                                    Icon(Icons.Default.Close, contentDescription = tr("退出多选", "Exit selection"))
                                }
                            },
                            title = { Text(tr("已选 ${selectedIds.size} 项", "${selectedIds.size} selected")) },
                            actions = {
                                val allVisibleIds = remember(memos) { memos.map { it.id }.toSet() }
                                val allSelected = allVisibleIds.isNotEmpty() && selectedIds.containsAll(allVisibleIds)
                                IconButton(onClick = {
                                    selectedIds = if (allSelected) emptySet() else allVisibleIds
                                }) {
                                    Icon(
                                        Icons.Default.SelectAll,
                                        contentDescription = if (allSelected) tr("取消全选", "Deselect all") else tr("全选", "Select all"),
                                    )
                                }
                            },
                        )
                    } else {
                        TopAppBar(
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = MaterialTheme.colorScheme.background,
                            ),
                            navigationIcon = {
                                IconButton(onClick = { scope.launch { drawerState.open() } }) {
                                    Icon(Icons.Default.Menu, contentDescription = tr("打开菜单", "Open menu"))
                                }
                            },
                            title = {
                                if (searching) {
                                    ModernSearchField(
                                        value = query,
                                        onValueChange = { vm.query.value = it },
                                        placeholder = if (inTrash) {
                                            tr("在回收站中搜索…", "Search Trash…")
                                        } else {
                                            tr("搜索标题、正文、标签…", "Search title, content, tags…")
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                } else {
                                    Text(
                                        title,
                                        style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            },
                            actions = {
                                if (!inTrash && !searching) {
                                    if (caps.aiCompanion) {
                                        IconButton(onClick = onOpenCompanion) {
                                            Icon(Icons.Default.AutoAwesome, contentDescription = tr("AI 伴侣", "AI Companion"))
                                        }
                                    }
                                    IconButton(onClick = { showTagFilterSheet = true }) {
                                        Icon(
                                            Icons.Default.Tag,
                                            contentDescription = tr("按标签筛选", "Filter by tag"),
                                            tint = if (selectedTag != null) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                        )
                                    }
                                    if (caps.cloudTemplates) {
                                        IconButton(onClick = { showTemplatePicker = true }) {
                                            Icon(Icons.Default.GridView, contentDescription = tr("从模板新建", "New from template"))
                                        }
                                    }
                                }
                                if (inTrash && !searching && memos.isNotEmpty()) {
                                    IconButton(onClick = { confirmEmptyTrash = true }) {
                                        Icon(Icons.Default.DeleteSweep, contentDescription = tr("清空回收站", "Empty Trash"))
                                    }
                                }
                                IconButton(onClick = {
                                    if (searching) vm.query.value = ""
                                    searching = !searching
                                }) {
                                    Icon(
                                        if (searching) Icons.Default.Close else Icons.Default.Search,
                                        contentDescription = if (searching) tr("关闭搜索", "Close search") else tr("搜索", "Search"),
                                    )
                                }
                            },
                        )
                    }
                    if (!inTrash && !selectionMode && selectedTag != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                        ) {
                            InputChip(
                                selected = true,
                                onClick = { vm.selectTag(null) },
                                label = { Text("#$selectedTag") },
                                trailingIcon = {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = tr("清除标签筛选", "Clear tag filter"),
                                        modifier = Modifier.size(16.dp),
                                    )
                                },
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                tr(
                                    "${memos.size} 条匹配",
                                    if (memos.size == 1) "1 match" else "${memos.size} matches",
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (caps.sync) {
                        val progress = sync.progress
                        if (progress != null && progress.total > 0) {
                            LinearProgressIndicator(
                                progress = { progress.loaded.toFloat() / progress.total },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            },
            floatingActionButton = {
                if (!inTrash && !selectionMode) {
                    FloatingActionButton(
                        onClick = vm::createNote,
                        shape = RoundedCornerShape(18.dp),
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ) {
                        Icon(Icons.Default.Add, contentDescription = tr("新建笔记", "New note"))
                    }
                }
            },
            bottomBar = {
                if (selectionMode) {
                    val hasSelection = selectedIds.isNotEmpty()
                    BottomAppBar {
                        if (inTrash) {
                            TextButton(
                                enabled = hasSelection,
                                onClick = {
                                    val ids = selectedIds.toList()
                                    vm.batchRestoreNotes(ids) { exitSelection() }
                                },
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Default.RestoreFromTrash, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(tr("恢复", "Restore"))
                            }
                            TextButton(
                                enabled = hasSelection,
                                onClick = { confirmBatchPermDelete = true },
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(
                                    Icons.Default.DeleteForever,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(tr("彻底删除", "Delete Forever"), color = MaterialTheme.colorScheme.error)
                            }
                        } else {
                            TextButton(
                                enabled = hasSelection,
                                onClick = { showBatchMovePicker = true },
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.AutoMirrored.Filled.DriveFileMove, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(tr("移动", "Move"))
                            }
                            TextButton(
                                enabled = hasSelection,
                                onClick = { showBatchTagPicker = true },
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Default.Label, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(tr("加标签", "Add Tag"))
                            }
                            TextButton(
                                enabled = hasSelection,
                                onClick = { confirmBatchDelete = true },
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(
                                    Icons.Default.Delete,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(tr("删除", "Delete"), color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            },
            snackbarHost = { SnackbarHost(snackbar) },
        ) { padding ->
            val listBody: @Composable () -> Unit = {
                if (memos.isEmpty()) {
                    val syncRunning = caps.sync && sync.running
                    EmptyState(
                        text = when {
                            query.isNotBlank() || selectedTag != null -> tr("没有匹配的笔记", "No matching notes")
                            inTrash -> tr("回收站是空的", "Trash is empty")
                            syncRunning -> tr("正在同步…", "Syncing…")
                            else -> tr("这里还没有笔记，点右下角新建一条", "No notes here yet. Tap + to create one.")
                        },
                        showTemplateAction = caps.cloudTemplates && !inTrash && query.isBlank() && selectedTag == null && notebooks.isNotEmpty() && !syncRunning,
                        onNewFromTemplate = { showTemplatePicker = true },
                    )
                } else {
                    val listState = rememberLazyListState()
                    // LazyColumn keeps the current first item anchored when rows are inserted above it
                    // (initial sync, a note edited elsewhere), which leaves the newest notes off screen.
                    // Stay at the top unless the user has scrolled away from it.
                    var userScrolledAway by remember { mutableStateOf(false) }
                    LaunchedEffect(listState) {
                        snapshotFlow { listState.isScrollInProgress to (listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0) }
                            .collect { (scrolling, atTop) ->
                                if (scrolling) userScrolledAway = !atTop
                                else if (atTop) userScrolledAway = false
                            }
                    }
                    val firstId = memos.firstOrNull()?.id
                    LaunchedEffect(firstId, memos.size, section, selectedTag) {
                        if (!userScrolledAway) listState.scrollToItem(0)
                    }
                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 92.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(memos, key = { it.id }) { memo ->
                            val showNbName = selectedNotebookId == null
                            MemoRow(
                                memo = memo,
                                isLocal = isLocal,
                                notebookName = if (showNbName) {
                                    notebooks.firstOrNull { it.id == memo.notebookId }?.let {
                                        LocalWorkspaceRules.displayNotebookName(it, lang)
                                    }
                                } else {
                                    null
                                },
                                inTrash = inTrash,
                                selectionMode = selectionMode,
                                isSelected = memo.id in selectedIds,
                                onClick = {
                                    if (selectionMode) toggleSelect(memo.id) else onOpenNote(memo.id, false)
                                },
                                onLongClick = {
                                    if (!selectionMode) {
                                        selectionMode = true
                                        selectedIds = setOf(memo.id)
                                    } else {
                                        toggleSelect(memo.id)
                                    }
                                },
                                onTogglePin = { vm.togglePin(memo.id) },
                                onMove = { moveMemoTarget = memo },
                                onDelete = { vm.deleteNote(memo.id) },
                                onRestore = { vm.restoreNote(memo.id) },
                                onPermanentDelete = { vm.permanentDeleteNote(memo.id) },
                            )
                        }
                    }
                }
            }
            if (caps.sync) {
                PullToRefreshBox(
                    isRefreshing = sync.running,
                    onRefresh = vm::refresh,
                    modifier = Modifier.fillMaxSize().padding(padding),
                ) {
                    listBody()
                }
            } else {
                Box(modifier = Modifier.fillMaxSize().padding(padding)) {
                    listBody()
                }
            }
        }
    }

    if (showCreateNotebookDialog) {
        var name by remember { mutableStateOf("") }
        val parentName = newNotebookParentId?.let { pid ->
            notebooks.firstOrNull { it.id == pid }?.let { LocalWorkspaceRules.displayNotebookName(it, lang) }
        }
        AlertDialog(
            onDismissRequest = { showCreateNotebookDialog = false },
            title = {
                Text(
                    if (parentName != null) tr("新建子笔记本", "New Sub-notebook")
                    else tr("新建笔记本", "New Notebook"),
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (parentName != null) {
                        Text(
                            tr("上级笔记本：$parentName", "Parent notebook: $parentName"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    ModernTextField(
                        value = name,
                        onValueChange = { name = it },
                        singleLine = true,
                        label = tr("名称", "Name"),
                        placeholder = tr("输入笔记本名称", "Enter notebook name"),
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = {
                    val parentId = newNotebookParentId
                    showCreateNotebookDialog = false
                    vm.createNotebook(name, parentId)
                    scope.launch { drawerState.close() }
                }) { Text(tr("创建", "Create")) }
            },
            dismissButton = {
                TextButton(onClick = { showCreateNotebookDialog = false }) { Text(tr("取消", "Cancel")) }
            },
        )
    }

    renameNotebookTarget?.let { target ->
        var name by remember(target.id) { mutableStateOf(target.name) }
        AlertDialog(
            onDismissRequest = { renameNotebookTarget = null },
            title = { Text(tr("重命名笔记本", "Rename Notebook")) },
            text = {
                ModernTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    label = tr("名称", "Name"),
                    placeholder = tr("输入笔记本名称", "Enter notebook name"),
                )
            },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = {
                    val next = name.trim()
                    renameNotebookTarget = null
                    vm.renameNotebook(target.id, next)
                }) { Text(tr("保存", "Save")) }
            },
            dismissButton = {
                TextButton(onClick = { renameNotebookTarget = null }) { Text(tr("取消", "Cancel")) }
            },
        )
    }

    deleteNotebookTarget?.let { target ->
        val targetName = LocalWorkspaceRules.displayNotebookName(target, lang)
        AlertDialog(
            onDismissRequest = { deleteNotebookTarget = null },
            title = { Text(tr("删除笔记本「$targetName」？", "Delete notebook \"$targetName\"?")) },
            text = {
                Text(
                    tr(
                        "该笔记本及其子笔记本中的所有笔记会一起移入回收站，可在回收站中恢复。",
                        "All notes in this notebook and its sub-notebooks will be moved to Trash, where they can be restored.",
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    deleteNotebookTarget = null
                    vm.deleteNotebook(target.id)
                }) { Text(tr("删除", "Delete"), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteNotebookTarget = null }) { Text(tr("取消", "Cancel")) }
            },
        )
    }

    if (confirmEmptyTrash) {
        AlertDialog(
            onDismissRequest = { confirmEmptyTrash = false },
            title = { Text(tr("清空回收站？", "Empty Trash?")) },
            text = { Text(resolveEmptyTrashMessage(isLocal)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmEmptyTrash = false
                    vm.emptyTrash()
                }) { Text(tr("清空", "Empty"), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmEmptyTrash = false }) { Text(tr("取消", "Cancel")) }
            },
        )
    }

    if (showTagFilterSheet) {
        TagFilterSheet(
            tags = tags,
            selectedTag = selectedTag,
            onSelectTag = vm::selectTag,
            onRenameTag = vm::renameTag,
            onDeleteTag = vm::deleteTag,
            onDismiss = { showTagFilterSheet = false },
            isLocal = isLocal,
        )
    }

    val currentSession = session
    if (showTemplatePicker && currentSession != null && caps.cloudTemplates) {
        TemplatePickerSheet(
            session = currentSession,
            repo = vm.repo,
            onSelectTemplate = vm::createNoteFromTemplate,
            onDismiss = { showTemplatePicker = false },
        )
    }

    moveMemoTarget?.let { targetMemo ->
        NotebookPickerSheet(
            title = tr("移动到笔记本", "Move to Notebook"),
            notebooks = notebooks,
            selectedNotebookId = targetMemo.notebookId,
            onSelect = { nb ->
                vm.moveNote(targetMemo.id, nb.id)
            },
            onDismiss = { moveMemoTarget = null },
        )
    }

    if (showBatchMovePicker) {
        NotebookPickerSheet(
            title = tr("批量移动到笔记本 (${selectedIds.size})", "Move to Notebook (${selectedIds.size})"),
            notebooks = notebooks,
            selectedNotebookId = selectedNotebookId,
            onSelect = { nb ->
                val ids = selectedIds.toList()
                vm.batchMoveNotes(ids, nb.id) { exitSelection() }
            },
            onDismiss = { showBatchMovePicker = false },
        )
    }

    if (showBatchTagPicker) {
        TagPickerSheet(
            initialTags = emptyList(),
            allTags = tags,
            onConfirm = { picked ->
                val ids = selectedIds.toList()
                showBatchTagPicker = false
                if (picked.isNotEmpty()) {
                    vm.batchAddTags(ids, picked) { exitSelection() }
                } else {
                    exitSelection()
                }
            },
            onDismiss = { showBatchTagPicker = false },
        )
    }

    if (confirmBatchDelete) {
        AlertDialog(
            onDismissRequest = { confirmBatchDelete = false },
            title = { Text(tr("移到回收站？", "Move to Trash?")) },
            text = {
                Text(
                    tr(
                        "确定将选中的 ${selectedIds.size} 条笔记移到回收站吗？",
                        if (selectedIds.size == 1) {
                            "Move the selected note to Trash?"
                        } else {
                            "Move the ${selectedIds.size} selected notes to Trash?"
                        },
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmBatchDelete = false
                    vm.batchDeleteNotes(selectedIds.toList()) { exitSelection() }
                }) { Text(tr("删除", "Delete")) }
            },
            dismissButton = {
                TextButton(onClick = { confirmBatchDelete = false }) { Text(tr("取消", "Cancel")) }
            },
        )
    }

    if (confirmBatchPermDelete) {
        AlertDialog(
            onDismissRequest = { confirmBatchPermDelete = false },
            title = { Text(tr("彻底删除选中笔记？", "Permanently delete selected notes?")) },
            text = { Text(resolveBatchPermanentDeleteMessage(isLocal, selectedIds.size)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmBatchPermDelete = false
                    vm.batchPermanentDeleteNotes(selectedIds.toList()) { exitSelection() }
                }) { Text(tr("彻底删除", "Delete Forever"), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmBatchPermDelete = false }) { Text(tr("取消", "Cancel")) }
            },
        )
    }
}

@Composable
private fun EmptyState(
    text: String,
    showTemplateAction: Boolean = false,
    onNewFromTemplate: () -> Unit = {},
) {
    // A scrollable container keeps pull-to-refresh working on an empty list.
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth().padding(top = 120.dp, start = 24.dp, end = 24.dp),
            ) {
                Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (showTemplateAction) {
                    Spacer(Modifier.height(14.dp))
                    OutlinedButton(onClick = onNewFromTemplate) {
                        Icon(Icons.Default.GridView, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(tr("从模板新建", "New from Template"))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun MemoRow(
    memo: MemoListRow,
    isLocal: Boolean,
    notebookName: String?,
    inTrash: Boolean,
    selectionMode: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onTogglePin: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
    onRestore: () -> Unit,
    onPermanentDelete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmPermanentDelete by remember { mutableStateOf(false) }
    val selectedActive = selectionMode && isSelected
    val lang = LocalAppLanguage.current
    Box {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = if (selectedActive) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            },
            border = BorderStroke(
                width = if (selectedActive) 1.5.dp else 0.6.dp,
                color = if (selectedActive) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                },
            ),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = onLongClick,
                ),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
            ) {
                if (selectionMode) {
                    Checkbox(
                        checked = isSelected,
                        onCheckedChange = { onClick() },
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (memo.isPinned && !inTrash) {
                            Icon(
                                Icons.Default.PushPin,
                                contentDescription = tr("置顶", "Pinned"),
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.width(5.dp))
                        }
                        Text(
                            displayTitle(memo.title, lang = lang),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = LocalNoteFontFamily.current,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (!isLocal && memo.hasPending) {
                            Spacer(Modifier.width(4.dp))
                            Icon(
                                Icons.Default.CloudOff,
                                contentDescription = tr("未同步", "Not synced"),
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.outline,
                            )
                        }
                        if (!selectionMode) {
                            IconButton(onClick = { menu = true }, modifier = Modifier.size(28.dp)) {
                                Icon(
                                    Icons.Default.MoreVert,
                                    contentDescription = tr("笔记操作", "Note actions"),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                    if (memo.excerpt.isNotBlank()) {
                        Spacer(Modifier.height(5.dp))
                        Text(
                            memo.excerpt,
                            style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 20.sp),
                            fontFamily = LocalNoteFontFamily.current,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    val timeText = if (inTrash) {
                        val deletedRel = formatRelative(memo.deletedAt ?: memo.updatedAt, lang = lang)
                        if (deletedRel.isNotEmpty()) tr("删除于 $deletedRel", "Deleted $deletedRel") else ""
                    } else {
                        formatRelative(memo.updatedAt, lang = lang)
                    }
                    val tagList = memo.tagsText.takeIf { it.isNotBlank() }?.split(" ")?.filter { it.isNotBlank() }.orEmpty()
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (timeText.isNotEmpty()) {
                            Text(timeText, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                        }
                        notebookName?.takeIf { it.isNotBlank() }?.let { nb ->
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            ) {
                                Text(
                                    text = nb,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }
                        tagList.take(3).forEach { tag ->
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                            ) {
                                Text(
                                    text = "#$tag",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }
                        if (tagList.size > 3) {
                            Text(
                                text = "+${tagList.size - 3}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.outline,
                            )
                        }
                    }
                }
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            if (inTrash) {
                DropdownMenuItem(text = { Text(tr("恢复笔记", "Restore note")) }, onClick = { menu = false; onRestore() })
                DropdownMenuItem(
                    text = { Text(tr("彻底删除", "Delete forever"), color = MaterialTheme.colorScheme.error) },
                    onClick = { menu = false; confirmPermanentDelete = true },
                )
            } else {
                DropdownMenuItem(
                    text = { Text(if (memo.isPinned) tr("取消置顶", "Unpin") else tr("置顶", "Pin")) },
                    onClick = { menu = false; onTogglePin() },
                )
                DropdownMenuItem(
                    text = { Text(tr("移动到笔记本", "Move to notebook")) },
                    onClick = { menu = false; onMove() },
                )
                DropdownMenuItem(
                    text = { Text(tr("多选批量操作", "Select multiple")) },
                    onClick = { menu = false; onLongClick() },
                )
                DropdownMenuItem(
                    text = { Text(tr("删除", "Delete")) },
                    onClick = { menu = false; confirmDelete = true },
                )
            }
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(tr("移到回收站？", "Move to Trash?")) },
            text = { Text(tr("笔记会移到回收站，可在回收站中随时恢复。", "This note will be moved to Trash and can be restored anytime.")) },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; onDelete() }) { Text(tr("删除", "Delete")) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(tr("取消", "Cancel")) }
            },
        )
    }
    if (confirmPermanentDelete) {
        AlertDialog(
            onDismissRequest = { confirmPermanentDelete = false },
            title = { Text(tr("彻底删除笔记？", "Permanently delete note?")) },
            text = { Text(resolveSinglePermanentDeleteMessage(isLocal)) },
            confirmButton = {
                TextButton(onClick = { confirmPermanentDelete = false; onPermanentDelete() }) {
                    Text(tr("彻底删除", "Delete Forever"), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmPermanentDelete = false }) { Text(tr("取消", "Cancel")) }
            },
        )
    }
}

@Composable
private fun NotebookDrawer(
    userName: String,
    subtitle: String,
    showCompanion: Boolean,
    showTemplates: Boolean,
    totalCount: Int,
    tagCount: Int,
    trashCount: Int,
    tree: List<NotebookNode>,
    section: HomeSection,
    selectedTag: String?,
    expanded: Set<String>,
    onSelectAll: () -> Unit,
    onOpenCompanion: () -> Unit,
    onOpenTags: () -> Unit,
    onSelectTrash: () -> Unit,
    onNewFromTemplate: () -> Unit,
    onSelectNotebook: (String) -> Unit,
    onToggle: (String) -> Unit,
    onNewNotebook: (parentId: String?) -> Unit,
    onRenameNotebook: (Notebook) -> Unit,
    onDeleteNotebook: (Notebook) -> Unit,
    onSettings: () -> Unit,
    onToggleDarkMode: (currentlyDark: Boolean) -> Unit,
) {
    val isDark = LocalDarkTheme.current
    Column(Modifier.fillMaxSize()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 24.dp, end = 12.dp, top = 20.dp, bottom = 20.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(userName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            IconButton(onClick = { onToggleDarkMode(isDark) }) {
                Icon(
                    imageVector = if (isDark) Icons.Default.LightMode else Icons.Default.DarkMode,
                    contentDescription = if (isDark) tr("切换到浅色模式", "Switch to light mode") else tr("切换到深色模式", "Switch to dark mode"),
                )
            }
        }
        NavigationDrawerItem(
            label = { Text(tr("全部笔记", "All Notes")) },
            icon = { Icon(Icons.AutoMirrored.Filled.Notes, contentDescription = null) },
            badge = { Text(totalCount.toString()) },
            selected = section is HomeSection.All && selectedTag == null,
            onClick = onSelectAll,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        if (showCompanion) {
            NavigationDrawerItem(
                label = { Text(tr("AI 伴侣", "AI Companion")) },
                icon = { Icon(Icons.Default.AutoAwesome, contentDescription = null) },
                selected = false,
                onClick = onOpenCompanion,
                modifier = Modifier.padding(horizontal = 12.dp),
            )
        }
        NavigationDrawerItem(
            label = {
                Text(
                    if (selectedTag != null) tr("标签：#$selectedTag", "Tag: #$selectedTag")
                    else tr("标签筛选", "Filter by Tag"),
                )
            },
            icon = { Icon(Icons.Default.Tag, contentDescription = null) },
            badge = if (tagCount > 0) { { Text(tagCount.toString()) } } else null,
            selected = selectedTag != null && section !is HomeSection.Trash,
            onClick = onOpenTags,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        NavigationDrawerItem(
            label = { Text(tr("回收站", "Trash")) },
            icon = { Icon(Icons.Default.DeleteOutline, contentDescription = null) },
            badge = if (trashCount > 0) { { Text(trashCount.toString()) } } else null,
            selected = section is HomeSection.Trash,
            onClick = onSelectTrash,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        if (showTemplates) {
            NavigationDrawerItem(
                label = { Text(tr("从模板新建", "New from Template")) },
                icon = { Icon(Icons.Default.GridView, contentDescription = null) },
                selected = false,
                onClick = onNewFromTemplate,
                modifier = Modifier.padding(horizontal = 12.dp),
            )
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Row(Modifier.padding(start = 28.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                tr("笔记本", "Notebooks"),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = { onNewNotebook(null) }) {
                Icon(Icons.Default.CreateNewFolder, contentDescription = tr("新建笔记本", "New notebook"))
            }
        }
        LazyColumn(Modifier.weight(1f)) {
            items(tree, key = { it.notebook.id }) { node ->
                val activeNb = (section as? HomeSection.Notebook)?.id == node.notebook.id
                NotebookRow(
                    node = node,
                    isSelected = activeNb,
                    isExpanded = node.notebook.id in expanded,
                    onSelect = onSelectNotebook,
                    onToggle = onToggle,
                    onNewChild = { onNewNotebook(node.notebook.id) },
                    onRename = { onRenameNotebook(node.notebook) },
                    onDelete = { onDeleteNotebook(node.notebook) },
                )
            }
        }
        HorizontalDivider()
        NavigationDrawerItem(
            label = { Text(tr("设置", "Settings")) },
            icon = { Icon(Icons.Default.Settings, contentDescription = null) },
            selected = false,
            onClick = onSettings,
            modifier = Modifier.padding(12.dp),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NotebookRow(
    node: NotebookNode,
    isSelected: Boolean,
    isExpanded: Boolean,
    onSelect: (String) -> Unit,
    onToggle: (String) -> Unit,
    onNewChild: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val lang = LocalAppLanguage.current
    Box {
        Surface(
            color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
            modifier = Modifier
                .padding(horizontal = 12.dp)
                .fillMaxWidth()
                .clip(CircleShape)
                .combinedClickable(
                    onClick = { onSelect(node.notebook.id) },
                    onLongClick = { menu = true },
                ),
        ) {
            Row(
                Modifier.padding(start = (8 + minOf(node.depth, 4) * 14).dp, end = 4.dp).height(48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (node.hasChildren) {
                    IconButton(onClick = { onToggle(node.notebook.id) }, modifier = Modifier.size(32.dp)) {
                        Icon(
                            if (isExpanded) Icons.Default.ExpandMore else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = if (isExpanded) tr("折叠", "Collapse") else tr("展开", "Expand"),
                        )
                    }
                } else {
                    Spacer(Modifier.width(32.dp))
                }
                Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(10.dp))
                Text(
                    LocalWorkspaceRules.displayNotebookName(node.notebook, lang),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(node.notebook.memoCount.toString(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                IconButton(onClick = { menu = true }, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.MoreVert, contentDescription = tr("笔记本操作", "Notebook actions"), modifier = Modifier.size(16.dp))
                }
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text(tr("新建子笔记本", "New sub-notebook")) },
                onClick = { menu = false; onNewChild() },
            )
            DropdownMenuItem(
                text = { Text(tr("重命名", "Rename")) },
                onClick = { menu = false; onRename() },
            )
            if (!node.notebook.isInbox()) {
                DropdownMenuItem(
                    text = { Text(tr("删除笔记本", "Delete notebook"), color = MaterialTheme.colorScheme.error) },
                    onClick = { menu = false; onDelete() },
                )
            }
        }
    }
}
