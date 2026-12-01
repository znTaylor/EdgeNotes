package com.nullptr.evernotes.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.nullptr.evernotes.data.MemoTags
import com.nullptr.evernotes.data.api.TagSummary
import com.nullptr.evernotes.i18n.AppI18n
import com.nullptr.evernotes.i18n.tr
import com.nullptr.evernotes.ui.common.ModernSearchField
import com.nullptr.evernotes.ui.common.ModernTextField

internal fun resolveDeleteTagMessage(isLocal: Boolean): String =
    if (isLocal) {
        AppI18n.t(
            "将从所有未删除的笔记中移除这个标签。",
            "This tag will be removed from all non-deleted notes.",
        )
    } else {
        AppI18n.t(
            "将从服务器中所有未删除的笔记中移除这个标签（需联网）。",
            "This tag will be removed from all non-deleted notes on the server (requires internet).",
        )
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TagFilterSheet(
    tags: List<TagSummary>,
    selectedTag: String?,
    onSelectTag: (String?) -> Unit,
    onRenameTag: (oldTag: String, newName: String) -> Unit,
    onDeleteTag: (String) -> Unit,
    onDismiss: () -> Unit,
    isLocal: Boolean = false,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var search by remember { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<String?>(null) }
    var renameText by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<String?>(null) }

    val filtered = remember(tags, search) {
        val q = search.trim()
        if (q.isEmpty()) tags else tags.filter { it.name.contains(q, ignoreCase = true) }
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
                    tr("标签筛选与管理", "Filter & Manage Tags"),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                if (selectedTag != null) {
                    TextButton(onClick = {
                        onSelectTag(null)
                        onDismiss()
                    }) {
                        Text(tr("清除筛选", "Clear filter"))
                    }
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = tr("关闭", "Close"))
                }
            }

            ModernSearchField(
                value = search,
                onValueChange = { search = it },
                placeholder = tr("搜索标签", "Search tags"),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            )

            HorizontalDivider()

            if (filtered.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 36.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (tags.isEmpty()) {
                            tr("暂无标签，可在笔记详情页为笔记添加标签", "No tags yet. You can add tags in a note's details.")
                        } else {
                            tr("没有匹配的标签", "No matching tags")
                        },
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
                    items(filtered, key = { it.name }) { tag ->
                        val selected = selectedTag != null && MemoTags.hasExactTag(listOf(tag.name), selectedTag)
                        var menuOpen by remember(tag.name) { mutableStateOf(false) }

                        Surface(
                            color = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 2.dp)
                                .clickable {
                                    onSelectTag(if (selected) null else tag.name)
                                    onDismiss()
                                },
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                            ) {
                                Icon(
                                    Icons.Default.Tag,
                                    contentDescription = null,
                                    tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    tag.name,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    tag.memoCount.toString(),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (selected) {
                                    Spacer(Modifier.width(6.dp))
                                    Icon(
                                        Icons.Default.Check,
                                        contentDescription = tr("已选中", "Selected"),
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                                Box {
                                    IconButton(onClick = { menuOpen = true }) {
                                        Icon(
                                            Icons.Default.MoreVert,
                                            contentDescription = tr("标签操作", "Tag actions"),
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                        DropdownMenuItem(
                                            text = { Text(tr("重命名标签", "Rename tag")) },
                                            onClick = {
                                                menuOpen = false
                                                renameTarget = tag.name
                                                renameText = tag.name
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text(tr("从所有笔记移除", "Remove from all notes")) },
                                            onClick = {
                                                menuOpen = false
                                                deleteTarget = tag.name
                                            },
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

    renameTarget?.let { oldTag ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text(tr("重命名标签", "Rename Tag")) },
            text = {
                ModernTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    label = tr("新标签名称", "New tag name"),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = renameText.trim().trimStart('#').isNotEmpty(),
                    onClick = {
                        val next = renameText.trim().trimStart('#').trim()
                        renameTarget = null
                        onRenameTag(oldTag, next)
                    },
                ) { Text(tr("保存", "Save")) }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text(tr("取消", "Cancel")) }
            },
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(tr("移除标签 #$target？", "Remove tag #$target?")) },
            text = { Text(resolveDeleteTagMessage(isLocal)) },
            confirmButton = {
                TextButton(onClick = {
                    deleteTarget = null
                    onDeleteTag(target)
                }) { Text(tr("移除", "Remove"), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text(tr("取消", "Cancel")) }
            },
        )
    }
}
