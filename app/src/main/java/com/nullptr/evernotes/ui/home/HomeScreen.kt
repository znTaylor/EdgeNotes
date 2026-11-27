package com.nullptr.evernotes.ui.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nullptr.evernotes.data.NotebookNode
import com.nullptr.evernotes.data.api.Notebook
import com.nullptr.evernotes.data.api.isInbox
import com.nullptr.evernotes.data.db.MemoListRow
import com.nullptr.evernotes.ui.common.NotebookPickerSheet
import com.nullptr.evernotes.ui.common.displayTitle
import com.nullptr.evernotes.ui.common.formatRelative
import com.nullptr.evernotes.ui.theme.LocalNoteFontFamily
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    vm: HomeViewModel,
    onOpenNote: (id: String, edit: Boolean) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val session by vm.sessionState.collectAsState()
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

    var searching by remember { mutableStateOf(false) }
    var newNotebookParentId by remember { mutableStateOf<String?>(null) }
    var showCreateNotebookDialog by remember { mutableStateOf(false) }
    var renameNotebookTarget by remember { mutableStateOf<Notebook?>(null) }
    var deleteNotebookTarget by remember { mutableStateOf<Notebook?>(null) }
    var showTagFilterSheet by remember { mutableStateOf(false) }
    var showTemplatePicker by remember { mutableStateOf(false) }
    var moveMemoTarget by remember { mutableStateOf<MemoListRow?>(null) }
    var confirmEmptyTrash by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }
    LaunchedEffect(Unit) { vm.openNote.collect { onOpenNote(it, true) } }
    LaunchedEffect(sync.lastError) { sync.lastError?.let { snackbar.showSnackbar(it) } }

    val inTrash = section is HomeSection.Trash
    val title = when (val s = section) {
        HomeSection.Trash -> "回收站"
        is HomeSection.Notebook -> notebooks.firstOrNull { it.id == s.id }?.name ?: "全部笔记"
        HomeSection.All -> if (selectedTag != null) "#$selectedTag" else "全部笔记"
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet {
                NotebookDrawer(
                    userName = user?.displayName ?: user?.username.orEmpty(),
                    baseUrl = baseUrl.orEmpty(),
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
                )
            }
        },
    ) {
        Scaffold(
            topBar = {
                Column {
                    TopAppBar(
                        navigationIcon = {
                            IconButton(onClick = { scope.launch { drawerState.open() } }) {
                                Icon(Icons.Default.Menu, contentDescription = "打开菜单")
                            }
                        },
                        title = {
                            if (searching) {
                                TextField(
                                    value = query,
                                    onValueChange = { vm.query.value = it },
                                    placeholder = { Text(if (inTrash) "在回收站中搜索" else "搜索标题、正文、标签") },
                                    singleLine = true,
                                    colors = TextFieldDefaults.colors(
                                        focusedContainerColor = MaterialTheme.colorScheme.surface,
                                        unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                                    ),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            } else {
                                Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        },
                        actions = {
                            if (!inTrash && !searching) {
                                IconButton(onClick = { showTagFilterSheet = true }) {
                                    Icon(
                                        Icons.Default.Tag,
                                        contentDescription = "按标签筛选",
                                        tint = if (selectedTag != null) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                    )
                                }
                                IconButton(onClick = { showTemplatePicker = true }) {
                                    Icon(Icons.Default.GridView, contentDescription = "从模板新建")
                                }
                            }
                            if (inTrash && !searching && memos.isNotEmpty()) {
                                IconButton(onClick = { confirmEmptyTrash = true }) {
                                    Icon(Icons.Default.DeleteSweep, contentDescription = "清空回收站")
                                }
                            }
                            IconButton(onClick = {
                                if (searching) vm.query.value = ""
                                searching = !searching
                            }) {
                                Icon(if (searching) Icons.Default.Close else Icons.Default.Search, contentDescription = "搜索")
                            }
                        },
                    )
                    if (!inTrash && selectedTag != null) {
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
                                    Icon(Icons.Default.Close, contentDescription = "清除标签筛选", modifier = Modifier.size(16.dp))
                                },
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "${memos.size} 条匹配",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    val progress = sync.progress
                    if (progress != null && progress.total > 0) {
                        LinearProgressIndicator(
                            progress = { progress.loaded.toFloat() / progress.total },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            },
            floatingActionButton = {
                if (!inTrash) {
                    FloatingActionButton(onClick = vm::createNote) {
                        Icon(Icons.Default.Add, contentDescription = "新建笔记")
                    }
                }
            },
            snackbarHost = { SnackbarHost(snackbar) },
        ) { padding ->
            PullToRefreshBox(
                isRefreshing = sync.running,
                onRefresh = vm::refresh,
                modifier = Modifier.fillMaxSize().padding(padding),
            ) {
                if (memos.isEmpty()) {
                    EmptyState(
                        text = when {
                            query.isNotBlank() || selectedTag != null -> "没有匹配的笔记"
                            inTrash -> "回收站是空的"
                            sync.running -> "正在同步…"
                            else -> "这里还没有笔记，点右下角新建一条"
                        },
                        showTemplateAction = !inTrash && query.isBlank() && selectedTag == null && notebooks.isNotEmpty() && !sync.running,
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
                    LazyColumn(state = listState, contentPadding = PaddingValues(bottom = 88.dp), modifier = Modifier.fillMaxSize()) {
                        items(memos, key = { it.id }) { memo ->
                            val showNbName = selectedNotebookId == null
                            MemoRow(
                                memo = memo,
                                notebookName = if (showNbName) notebooks.firstOrNull { it.id == memo.notebookId }?.name else null,
                                inTrash = inTrash,
                                onClick = { onOpenNote(memo.id, false) },
                                onTogglePin = { vm.togglePin(memo.id) },
                                onMove = { moveMemoTarget = memo },
                                onDelete = { vm.deleteNote(memo.id) },
                                onRestore = { vm.restoreNote(memo.id) },
                                onPermanentDelete = { vm.permanentDeleteNote(memo.id) },
                            )
                            HorizontalDivider(modifier = Modifier.padding(start = 16.dp))
                        }
                    }
                }
            }
        }
    }

    if (showCreateNotebookDialog) {
        var name by remember { mutableStateOf("") }
        val parentName = newNotebookParentId?.let { pid -> notebooks.firstOrNull { it.id == pid }?.name }
        AlertDialog(
            onDismissRequest = { showCreateNotebookDialog = false },
            title = { Text(if (parentName != null) "新建子笔记本" else "新建笔记本") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (parentName != null) {
                        Text(
                            "上级笔记本：$parentName",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text("名称") })
                }
            },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = {
                    val parentId = newNotebookParentId
                    showCreateNotebookDialog = false
                    vm.createNotebook(name, parentId)
                    scope.launch { drawerState.close() }
                }) { Text("创建") }
            },
            dismissButton = { TextButton(onClick = { showCreateNotebookDialog = false }) { Text("取消") } },
        )
    }

    renameNotebookTarget?.let { target ->
        var name by remember(target.id) { mutableStateOf(target.name) }
        AlertDialog(
            onDismissRequest = { renameNotebookTarget = null },
            title = { Text("重命名笔记本") },
            text = {
                OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text("名称") })
            },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = {
                    val next = name.trim()
                    renameNotebookTarget = null
                    vm.renameNotebook(target.id, next)
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { renameNotebookTarget = null }) { Text("取消") } },
        )
    }

    deleteNotebookTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteNotebookTarget = null },
            title = { Text("删除笔记本「${target.name}」？") },
            text = { Text("该笔记本及其子笔记本中的所有笔记会一起移入回收站，可在回收站中恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    deleteNotebookTarget = null
                    vm.deleteNotebook(target.id)
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleteNotebookTarget = null }) { Text("取消") } },
        )
    }

    if (confirmEmptyTrash) {
        AlertDialog(
            onDismissRequest = { confirmEmptyTrash = false },
            title = { Text("清空回收站？") },
            text = { Text("将永久删除回收站中的全部笔记，此操作不可恢复（需联网）。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmEmptyTrash = false
                    vm.emptyTrash()
                }) { Text("清空", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmEmptyTrash = false }) { Text("取消") } },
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
        )
    }

    val currentSession = session
    if (showTemplatePicker && currentSession != null) {
        TemplatePickerSheet(
            session = currentSession,
            repo = vm.repo,
            onSelectTemplate = vm::createNoteFromTemplate,
            onDismiss = { showTemplatePicker = false },
        )
    }

    moveMemoTarget?.let { targetMemo ->
        NotebookPickerSheet(
            title = "移动到笔记本",
            notebooks = notebooks,
            selectedNotebookId = targetMemo.notebookId,
            onSelect = { nb ->
                vm.moveNote(targetMemo.id, nb.id)
            },
            onDismiss = { moveMemoTarget = null },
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
                        Text("从模板新建")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MemoRow(
    memo: MemoListRow,
    notebookName: String?,
    inTrash: Boolean,
    onClick: () -> Unit,
    onTogglePin: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
    onRestore: () -> Unit,
    onPermanentDelete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmPermanentDelete by remember { mutableStateOf(false) }
    Box {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(onClick = onClick, onLongClick = { menu = true })
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (memo.isPinned && !inTrash) {
                    Icon(Icons.Default.PushPin, contentDescription = "置顶", modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    displayTitle(memo.title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = LocalNoteFontFamily.current,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (memo.hasPending) {
                    Icon(Icons.Default.CloudOff, contentDescription = "未同步", modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.outline)
                }
                if (inTrash) {
                    IconButton(onClick = { menu = true }, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Default.MoreVert, contentDescription = "回收站操作", modifier = Modifier.size(18.dp))
                    }
                }
            }
            if (memo.excerpt.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    memo.excerpt,
                    style = MaterialTheme.typography.bodyMedium,
                    fontFamily = LocalNoteFontFamily.current,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(6.dp))
            val timeText = if (inTrash) {
                "删除于 ${formatRelative(memo.deletedAt ?: memo.updatedAt)}"
            } else {
                formatRelative(memo.updatedAt)
            }
            val meta = listOfNotNull(
                timeText,
                notebookName,
                memo.tagsText.takeIf { it.isNotBlank() }?.split(" ")?.joinToString(" ") { "#$it" },
            ).filter { it.isNotBlank() }.joinToString(" · ")
            Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline, maxLines = 1)
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            if (inTrash) {
                DropdownMenuItem(text = { Text("恢复笔记") }, onClick = { menu = false; onRestore() })
                DropdownMenuItem(
                    text = { Text("彻底删除", color = MaterialTheme.colorScheme.error) },
                    onClick = { menu = false; confirmPermanentDelete = true },
                )
            } else {
                DropdownMenuItem(
                    text = { Text(if (memo.isPinned) "取消置顶" else "置顶") },
                    onClick = { menu = false; onTogglePin() },
                )
                DropdownMenuItem(
                    text = { Text("移动到笔记本") },
                    onClick = { menu = false; onMove() },
                )
                DropdownMenuItem(
                    text = { Text("删除") },
                    onClick = { menu = false; confirmDelete = true },
                )
            }
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("移到回收站？") },
            text = { Text("笔记会移到回收站，可在回收站中随时恢复。") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; onDelete() }) { Text("删除") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } },
        )
    }
    if (confirmPermanentDelete) {
        AlertDialog(
            onDismissRequest = { confirmPermanentDelete = false },
            title = { Text("彻底删除笔记？") },
            text = { Text("彻底删除后无法恢复（需联网），确定删除吗？") },
            confirmButton = {
                TextButton(onClick = { confirmPermanentDelete = false; onPermanentDelete() }) {
                    Text("彻底删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmPermanentDelete = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun NotebookDrawer(
    userName: String,
    baseUrl: String,
    totalCount: Int,
    tagCount: Int,
    trashCount: Int,
    tree: List<NotebookNode>,
    section: HomeSection,
    selectedTag: String?,
    expanded: Set<String>,
    onSelectAll: () -> Unit,
    onOpenTags: () -> Unit,
    onSelectTrash: () -> Unit,
    onNewFromTemplate: () -> Unit,
    onSelectNotebook: (String) -> Unit,
    onToggle: (String) -> Unit,
    onNewNotebook: (parentId: String?) -> Unit,
    onRenameNotebook: (Notebook) -> Unit,
    onDeleteNotebook: (Notebook) -> Unit,
    onSettings: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 24.dp, vertical = 20.dp)) {
            Text(userName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(baseUrl.removePrefix("https://"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        NavigationDrawerItem(
            label = { Text("全部笔记") },
            icon = { Icon(Icons.AutoMirrored.Filled.Notes, contentDescription = null) },
            badge = { Text(totalCount.toString()) },
            selected = section is HomeSection.All && selectedTag == null,
            onClick = onSelectAll,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        NavigationDrawerItem(
            label = { Text(if (selectedTag != null) "标签：#$selectedTag" else "标签筛选") },
            icon = { Icon(Icons.Default.Tag, contentDescription = null) },
            badge = if (tagCount > 0) { { Text(tagCount.toString()) } } else null,
            selected = selectedTag != null && section !is HomeSection.Trash,
            onClick = onOpenTags,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        NavigationDrawerItem(
            label = { Text("回收站") },
            icon = { Icon(Icons.Default.DeleteOutline, contentDescription = null) },
            badge = if (trashCount > 0) { { Text(trashCount.toString()) } } else null,
            selected = section is HomeSection.Trash,
            onClick = onSelectTrash,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        NavigationDrawerItem(
            label = { Text("从模板新建") },
            icon = { Icon(Icons.Default.GridView, contentDescription = null) },
            selected = false,
            onClick = onNewFromTemplate,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Row(Modifier.padding(start = 28.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("笔记本", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            IconButton(onClick = { onNewNotebook(null) }) { Icon(Icons.Default.CreateNewFolder, contentDescription = "新建笔记本") }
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
            label = { Text("设置") },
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
                            contentDescription = if (isExpanded) "折叠" else "展开",
                        )
                    }
                } else {
                    Spacer(Modifier.width(32.dp))
                }
                Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(10.dp))
                Text(node.notebook.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text(node.notebook.memoCount.toString(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                IconButton(onClick = { menu = true }, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.MoreVert, contentDescription = "笔记本操作", modifier = Modifier.size(16.dp))
                }
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text("新建子笔记本") },
                onClick = { menu = false; onNewChild() },
            )
            DropdownMenuItem(
                text = { Text("重命名") },
                onClick = { menu = false; onRename() },
            )
            if (!node.notebook.isInbox()) {
                DropdownMenuItem(
                    text = { Text("删除笔记本", color = MaterialTheme.colorScheme.error) },
                    onClick = { menu = false; onDelete() },
                )
            }
        }
    }
}
