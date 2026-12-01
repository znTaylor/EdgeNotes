package com.nullptr.evernotes.ui.common

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nullptr.evernotes.data.LocalWorkspaceRules
import com.nullptr.evernotes.data.NotebookNode
import com.nullptr.evernotes.data.NotesRepository
import com.nullptr.evernotes.data.api.Notebook
import com.nullptr.evernotes.i18n.LocalAppLanguage
import com.nullptr.evernotes.i18n.tr

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotebookPickerSheet(
    title: String,
    notebooks: List<Notebook>,
    selectedNotebookId: String?,
    onSelect: (Notebook) -> Unit,
    onDismiss: () -> Unit,
) {
    val lang = LocalAppLanguage.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var search by remember { mutableStateOf("") }

    val initialExpanded: Set<String> = remember(notebooks, selectedNotebookId) {
        val byId = notebooks.associateBy { it.id }
        val open = mutableSetOf<String>()
        var cursor = selectedNotebookId?.let { byId[it]?.parentId }
        while (cursor != null && cursor in byId && open.add(cursor)) {
            cursor = byId[cursor]?.parentId
        }
        open.toSet()
    }
    var expanded by remember(notebooks, selectedNotebookId) { mutableStateOf(initialExpanded) }

    val visibleNodes = remember(notebooks, expanded, search, lang) {
        val trimmed = search.trim()
        if (trimmed.isEmpty()) {
            NotesRepository.flattenTree(notebooks, expanded)
        } else {
            notebooks
                .filter {
                    LocalWorkspaceRules.displayNotebookName(it, lang).contains(trimmed, ignoreCase = true) ||
                        it.name.contains(trimmed, ignoreCase = true)
                }
                .map { NotebookNode(it, depth = 0, hasChildren = false) }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 20.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp),
            ) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = tr("关闭", "Close"))
                }
            }

            ModernSearchField(
                value = search,
                onValueChange = { search = it },
                placeholder = tr("搜索笔记本", "Search notebooks"),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            )

            HorizontalDivider()

            if (visibleNodes.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 36.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        tr("没有匹配的笔记本", "No matching notebooks"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 160.dp, max = 420.dp)
                        .padding(top = 6.dp),
                ) {
                    items(visibleNodes, key = { it.notebook.id }) { node ->
                        val isSelected = node.notebook.id == selectedNotebookId
                        val isExpanded = node.notebook.id in expanded
                        Surface(
                            color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 2.dp)
                                .clickable {
                                    onSelect(node.notebook)
                                    onDismiss()
                                },
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(
                                        start = (8 + minOf(node.depth, 4) * 16).dp,
                                        end = 14.dp,
                                    )
                                    .height(48.dp),
                            ) {
                                if (node.hasChildren && search.isBlank()) {
                                    IconButton(
                                        onClick = {
                                            expanded = if (isExpanded) expanded - node.notebook.id else expanded + node.notebook.id
                                        },
                                        modifier = Modifier.size(32.dp),
                                    ) {
                                        Icon(
                                            if (isExpanded) Icons.Default.ExpandMore else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                            contentDescription = if (isExpanded) tr("折叠", "Collapse") else tr("展开", "Expand"),
                                        )
                                    }
                                } else {
                                    Spacer(Modifier.width(32.dp))
                                }
                                Icon(
                                    Icons.Default.Folder,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp),
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    LocalWorkspaceRules.displayNotebookName(node.notebook, lang),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    node.notebook.memoCount.toString(),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (isSelected) {
                                    Spacer(Modifier.width(8.dp))
                                    Icon(
                                        Icons.Default.Check,
                                        contentDescription = tr("已选中", "Selected"),
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
