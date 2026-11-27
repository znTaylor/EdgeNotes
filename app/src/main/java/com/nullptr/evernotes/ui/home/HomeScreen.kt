package com.nullptr.evernotes.ui.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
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
import androidx.compose.material3.DrawerValue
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nullptr.evernotes.data.NotebookNode
import com.nullptr.evernotes.data.db.MemoListRow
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
    val notebooks by vm.notebooks.collectAsState()
    val tree by vm.tree.collectAsState()
    val memos by vm.memos.collectAsState()
    val selected by vm.selectedNotebookId.collectAsState()
    val query by vm.query.collectAsState()
    val sync by vm.syncState.collectAsState()
    val user by vm.user.collectAsState()
    val baseUrl by vm.baseUrl.collectAsState()
    var searching by remember { mutableStateOf(false) }
    var newNotebookDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }
    LaunchedEffect(Unit) { vm.openNote.collect { onOpenNote(it, true) } }
    LaunchedEffect(sync.lastError) { sync.lastError?.let { snackbar.showSnackbar(it) } }

    val title = selected?.let { id -> notebooks.firstOrNull { it.id == id }?.name } ?: "全部笔记"

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet {
                NotebookDrawer(
                    userName = user?.displayName ?: user?.username.orEmpty(),
                    baseUrl = baseUrl.orEmpty(),
                    totalCount = notebooks.sumOf { it.memoCount },
                    tree = tree,
                    selected = selected,
                    expanded = vm.expanded.collectAsState().value,
                    onSelect = {
                        vm.selectNotebook(it)
                        scope.launch { drawerState.close() }
                    },
                    onToggle = vm::toggleExpanded,
                    onNewNotebook = { newNotebookDialog = true },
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
                                Icon(Icons.Default.Menu, contentDescription = "笔记本")
                            }
                        },
                        title = {
                            if (searching) {
                                TextField(
                                    value = query,
                                    onValueChange = { vm.query.value = it },
                                    placeholder = { Text("搜索标题、正文、标签") },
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
                            IconButton(onClick = {
                                if (searching) vm.query.value = ""
                                searching = !searching
                            }) {
                                Icon(if (searching) Icons.Default.Close else Icons.Default.Search, contentDescription = "搜索")
                            }
                        },
                    )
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
                FloatingActionButton(onClick = vm::createNote) {
                    Icon(Icons.Default.Add, contentDescription = "新建笔记")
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
                            query.isNotBlank() -> "没有匹配的笔记"
                            sync.running -> "正在同步…"
                            else -> "这里还没有笔记，点右下角新建一条"
                        },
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
                    LaunchedEffect(firstId, memos.size) {
                        if (!userScrolledAway) listState.scrollToItem(0)
                    }
                    LazyColumn(state = listState, contentPadding = PaddingValues(bottom = 88.dp), modifier = Modifier.fillMaxSize()) {
                        items(memos, key = { it.id }) { memo ->
                            MemoRow(
                                memo = memo,
                                notebookName = if (selected == null) notebooks.firstOrNull { it.id == memo.notebookId }?.name else null,
                                onClick = { onOpenNote(memo.id, false) },
                                onDelete = { vm.deleteNote(memo.id) },
                            )
                            HorizontalDivider(modifier = Modifier.padding(start = 16.dp))
                        }
                    }
                }
            }
        }
    }

    if (newNotebookDialog) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { newNotebookDialog = false },
            title = { Text("新建笔记本") },
            text = {
                OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text("名称") })
            },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = {
                    vm.createNotebook(name)
                    newNotebookDialog = false
                    scope.launch { drawerState.close() }
                }) { Text("创建") }
            },
            dismissButton = { TextButton(onClick = { newNotebookDialog = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun EmptyState(text: String) {
    // A scrollable container keeps pull-to-refresh working on an empty list.
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item {
            Box(Modifier.fillMaxWidth().padding(top = 120.dp), contentAlignment = Alignment.Center) {
                Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MemoRow(memo: MemoListRow, notebookName: String?, onClick: () -> Unit, onDelete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    Box {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(onClick = onClick, onLongClick = { menu = true })
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (memo.isPinned) {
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
            val meta = listOfNotNull(
                formatRelative(memo.updatedAt),
                notebookName,
                memo.tagsText.takeIf { it.isNotBlank() }?.split(" ")?.joinToString(" ") { "#$it" },
            ).filter { it.isNotBlank() }.joinToString(" · ")
            Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline, maxLines = 1)
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text("删除") }, onClick = { menu = false; confirmDelete = true })
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除笔记？") },
            text = { Text("笔记会移到服务器回收站，可在网页端恢复。") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; onDelete() }) { Text("删除") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun NotebookDrawer(
    userName: String,
    baseUrl: String,
    totalCount: Int,
    tree: List<NotebookNode>,
    selected: String?,
    expanded: Set<String>,
    onSelect: (String?) -> Unit,
    onToggle: (String) -> Unit,
    onNewNotebook: () -> Unit,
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
            selected = selected == null,
            onClick = { onSelect(null) },
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Row(Modifier.padding(start = 28.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("笔记本", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            IconButton(onClick = onNewNotebook) { Icon(Icons.Default.CreateNewFolder, contentDescription = "新建笔记本") }
        }
        LazyColumn(Modifier.weight(1f)) {
            items(tree, key = { it.notebook.id }) { node ->
                NotebookRow(node, selected == node.notebook.id, node.notebook.id in expanded, onSelect, onToggle)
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

@Composable
private fun NotebookRow(
    node: NotebookNode,
    isSelected: Boolean,
    isExpanded: Boolean,
    onSelect: (String?) -> Unit,
    onToggle: (String) -> Unit,
) {
    Surface(
        color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
        modifier = Modifier
            .padding(horizontal = 12.dp)
            .fillMaxWidth()
            .clip(CircleShape)
            .clickable { onSelect(node.notebook.id) },
    ) {
        Row(
            Modifier.padding(start = (8 + node.depth * 16).dp, end = 16.dp).height(48.dp),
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
            Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(20.dp).rotate(0f), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(12.dp))
            Text(node.notebook.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(node.notebook.memoCount.toString(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
