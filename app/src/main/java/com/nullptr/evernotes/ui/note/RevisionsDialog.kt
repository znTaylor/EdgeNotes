package com.nullptr.evernotes.ui.note

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.nullptr.evernotes.data.MemoTags
import com.nullptr.evernotes.data.NotesRepository
import com.nullptr.evernotes.data.api.MemoDetail
import com.nullptr.evernotes.data.api.MemoRevision
import com.nullptr.evernotes.data.session.Session
import com.nullptr.evernotes.data.sync.describe
import com.nullptr.evernotes.i18n.LocalAppLanguage
import com.nullptr.evernotes.i18n.tr
import com.nullptr.evernotes.ui.common.displayTitle
import com.nullptr.evernotes.ui.common.formatRelative
import com.nullptr.evernotes.ui.theme.LocalNoteFontFamily
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RevisionsDialog(
    session: Session,
    memoId: String,
    memoTitle: String?,
    isDeleted: Boolean,
    repo: NotesRepository,
    onRestored: (MemoDetail) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val appLang = LocalAppLanguage.current
    var reloadNonce by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var restoring by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var restoreError by remember { mutableStateOf<String?>(null) }
    var revisions by remember { mutableStateOf<List<MemoRevision>>(emptyList()) }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var confirmRestore by remember { mutableStateOf<MemoRevision?>(null) }

    val selected = revisions.firstOrNull { it.id == selectedId } ?: revisions.firstOrNull()

    LaunchedEffect(session.scope, memoId, reloadNonce) {
        loading = true
        error = null
        runCatching { repo.listRevisions(session, memoId) }
            .onSuccess { list ->
                revisions = list
                if (selectedId == null || list.none { it.id == selectedId }) {
                    selectedId = list.firstOrNull()?.id
                }
            }
            .onFailure {
                revisions = emptyList()
                error = describe(it)
            }
        loading = false
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text(tr("版本历史", "Revision History"), maxLines = 1)
                            Text(
                                displayTitle(memoTitle, lang = appLang),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    actions = {
                        IconButton(
                            enabled = !loading && !restoring,
                            onClick = { reloadNonce += 1 },
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = tr("刷新", "Refresh"))
                        }
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Default.Close, contentDescription = tr("关闭", "Close"))
                        }
                    },
                )
            },
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(horizontal = 16.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    tonalElevation = 1.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(14.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                selected?.let { tr("版本 ${it.revision}", "Version ${it.revision}") }
                                    ?: tr("未选择历史版本", "No version selected"),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                if (isDeleted) {
                                    tr(
                                        "请先将笔记从回收站恢复，再还原历史版本",
                                        "Restore this note from trash before restoring a revision",
                                    )
                                } else if (selected != null) {
                                    "${formatRelative(selected.createdAt, lang = appLang)} · ${MemoTags.formatRevisionActor(selected.createdBy)}"
                                } else {
                                    tr("选择下方时间线记录以预览或恢复", "Select a revision below to preview or restore")
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (selected != null) {
                            Spacer(Modifier.width(8.dp))
                            Button(
                                enabled = !isDeleted && !restoring,
                                onClick = { confirmRestore = selected },
                            ) {
                                if (restoring) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                } else {
                                    Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                                }
                                Spacer(Modifier.width(6.dp))
                                Text(if (restoring) tr("恢复中", "Restoring") else tr("恢复该版本", "Restore"))
                            }
                        }
                    }
                }

                restoreError?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }

                Spacer(Modifier.height(14.dp))
                Text(
                    tr("历史记录", "Timeline"),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))

                when {
                    loading -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 32.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator()
                        }
                    }
                    error != null -> {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            tonalElevation = 1.dp,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.padding(20.dp),
                            ) {
                                Text(
                                    tr("加载历史版本失败", "Failed to load revisions"),
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.error,
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(error.orEmpty(), style = MaterialTheme.typography.bodySmall)
                                Spacer(Modifier.height(8.dp))
                                TextButton(onClick = { reloadNonce += 1 }) { Text(tr("重试", "Retry")) }
                            }
                        }
                    }
                    revisions.isEmpty() -> {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            tonalElevation = 1.dp,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Box(Modifier.padding(24.dp), contentAlignment = Alignment.Center) {
                                Text(tr("暂无历史版本", "No revisions yet"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    else -> {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(vertical = 2.dp),
                        ) {
                            items(revisions, key = { it.id }) { rev ->
                                val active = selected?.id == rev.id
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                                    border = BorderStroke(
                                        1.dp,
                                        if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                    ),
                                    modifier = Modifier.clickable {
                                        selectedId = rev.id
                                        restoreError = null
                                    },
                                ) {
                                    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                                        Text(
                                            tr("版本 ${rev.revision}", "Version ${rev.revision}"),
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                                        )
                                        Text(
                                            "${formatRelative(rev.createdAt, lang = appLang)} · ${MemoTags.formatRevisionActor(rev.createdBy)}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (active) {
                                                MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(14.dp))
                        Text(
                            tr("内容预览", "Preview"),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))

                        if (selected != null) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                tonalElevation = 1.dp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                                    .padding(bottom = 16.dp),
                            ) {
                                SelectionContainer {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .verticalScroll(rememberScrollState())
                                            .padding(14.dp),
                                    ) {
                                        Text(
                                            displayTitle(selected.title, lang = appLang),
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = LocalNoteFontFamily.current,
                                        )
                                        if (selected.tags.isNotEmpty()) {
                                            Spacer(Modifier.height(6.dp))
                                            FlowRow(
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                            ) {
                                                for (tag in selected.tags) {
                                                    AssistChip(
                                                        onClick = {},
                                                        label = { Text("#$tag", style = MaterialTheme.typography.labelSmall) },
                                                    )
                                                }
                                            }
                                        }
                                        HorizontalDivider(Modifier.padding(vertical = 10.dp))
                                        Text(
                                            selected.contentMarkdown.ifBlank { tr("（空笔记）", "(Empty note)") },
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontFamily = LocalNoteFontFamily.current,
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

    confirmRestore?.let { target ->
        AlertDialog(
            onDismissRequest = { confirmRestore = null },
            title = { Text(tr("恢复到版本 ${target.revision}？", "Restore to version ${target.revision}?")) },
            text = {
                Text(
                    tr(
                        "当前内容会被这个历史版本替换，恢复后仍会产生新的历史记录。",
                        "Current content will be replaced with this revision. A new revision will still be created.",
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmRestore = null
                    restoring = true
                    restoreError = null
                    scope.launch {
                        runCatching { repo.restoreRevision(session, memoId, target.id) }
                            .onSuccess { restored ->
                                restoring = false
                                onRestored(restored)
                                onDismiss()
                            }
                            .onFailure {
                                restoring = false
                                restoreError = describe(it)
                            }
                    }
                }) { Text(tr("恢复", "Restore")) }
            },
            dismissButton = {
                TextButton(onClick = { confirmRestore = null }) { Text(tr("取消", "Cancel")) }
            },
        )
    }
}
