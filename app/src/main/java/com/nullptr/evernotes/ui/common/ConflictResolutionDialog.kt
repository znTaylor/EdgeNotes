package com.nullptr.evernotes.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import com.nullptr.evernotes.data.NotesRepository
import com.nullptr.evernotes.data.api.MemoDetail
import com.nullptr.evernotes.data.db.OutboxEntity
import com.nullptr.evernotes.data.session.Session
import com.nullptr.evernotes.data.sync.createPayload
import com.nullptr.evernotes.data.sync.describe
import com.nullptr.evernotes.data.sync.updatePayload
import com.nullptr.evernotes.i18n.AppI18n
import com.nullptr.evernotes.i18n.LocalAppLanguage
import com.nullptr.evernotes.i18n.tr
import com.nullptr.evernotes.ui.note.AiDiffPreview
import com.nullptr.evernotes.ui.note.AiMarkdownPreview
import kotlinx.coroutines.launch

private enum class ConflictViewTab {
    Diff,
    Local,
    Server,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConflictResolutionDialog(
    session: Session,
    item: OutboxEntity,
    repo: NotesRepository,
    onResolved: (message: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val lang = LocalAppLanguage.current
    val localData = remember(item.id, item.version) {
        if (item.kind == OutboxEntity.KIND_CREATE) {
            val p = item.createPayload()
            p.title to p.contentMarkdown
        } else {
            val p = item.updatePayload()
            p.title to p.contentMarkdown
        }
    }

    var reloadNonce by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var resolving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var serverMemo by remember { mutableStateOf<MemoDetail?>(null) }
    var viewTab by remember { mutableStateOf(ConflictViewTab.Diff) }

    LaunchedEffect(session.scope, item.memoId, reloadNonce) {
        loading = true
        error = null
        runCatching { repo.fetchServerMemo(session, item.memoId) }
            .onSuccess { serverMemo = it }
            .onFailure { error = describe(it) }
        loading = false
    }

    fun resolve(label: String, block: suspend () -> Unit) {
        resolving = true
        error = null
        scope.launch {
            runCatching { block() }
                .onSuccess { onResolved(label) }
                .onFailure {
                    error = describe(it)
                    resolving = false
                }
        }
    }

    Dialog(
        onDismissRequest = { if (!resolving) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text(tr("解决同步冲突", "Resolve Sync Conflict"), maxLines = 1)
                            Text(
                                text = displayTitle(localData.first, lang),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    actions = {
                        IconButton(enabled = !loading && !resolving, onClick = { reloadNonce += 1 }) {
                            Icon(Icons.Default.Refresh, contentDescription = tr("刷新", "Refresh"))
                        }
                        IconButton(enabled = !resolving, onClick = onDismiss) {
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
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = tr("云端版本已于本机离线修改后发生更新", "The cloud note was updated after your offline edits"),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        val remote = serverMemo
                        if (remote != null) {
                            val formattedTime = formatRelative(remote.updatedAt, lang = lang)
                            Text(
                                text = tr(
                                    "云端修订 ${remote.revision}（$formattedTime） vs 本地待上传修改",
                                    "Cloud rev ${remote.revision} ($formattedTime) vs local pending edits",
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        item.lastError?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    ConflictViewTab.entries.forEachIndexed { idx, tab ->
                        SegmentedButton(
                            selected = viewTab == tab,
                            onClick = { viewTab = tab },
                            shape = SegmentedButtonDefaults.itemShape(idx, ConflictViewTab.entries.size),
                            label = {
                                Text(
                                    when (tab) {
                                        ConflictViewTab.Diff -> tr("差异对比", "Diff")
                                        ConflictViewTab.Local -> tr("本地版本", "Local")
                                        ConflictViewTab.Server -> tr("云端版本", "Cloud")
                                    },
                                )
                            },
                        )
                    }
                }

                error?.let { err ->
                    Spacer(Modifier.height(8.dp))
                    Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }

                Spacer(Modifier.height(10.dp))

                Box(Modifier.fillMaxWidth().weight(1f)) {
                    when {
                        loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                        serverMemo == null -> {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.align(Alignment.Center),
                            ) {
                                Text(tr("无法加载云端版本", "Couldn't load cloud version"), fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(6.dp))
                                TextButton(onClick = { reloadNonce += 1 }) { Text(tr("重试", "Retry")) }
                            }
                        }
                        else -> {
                            val remote = serverMemo!!
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState()),
                            ) {
                                if (localData.first != remote.title.orEmpty()) {
                                    val remoteTitle = displayTitle(remote.title, lang)
                                    val localTitle = displayTitle(localData.first, lang)
                                    Text(
                                        text = tr(
                                            "标题变更：「$remoteTitle」→「$localTitle」",
                                            "Title changed: \"$remoteTitle\" → \"$localTitle\"",
                                        ),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.padding(bottom = 8.dp),
                                    )
                                }
                                when (viewTab) {
                                    ConflictViewTab.Diff -> AiDiffPreview(
                                        original = remote.contentMarkdown,
                                        revised = localData.second,
                                    )
                                    ConflictViewTab.Local -> AiMarkdownPreview(markdown = localData.second)
                                    ConflictViewTab.Server -> AiMarkdownPreview(markdown = remote.contentMarkdown)
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(Modifier.padding(vertical = 8.dp))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                ) {
                    OutlinedButton(
                        enabled = !resolving && serverMemo != null,
                        onClick = { resolve(AppI18n.t("已采用云端版本", "Applied cloud version")) { repo.resolveConflictUseServer(session, item) } },
                        modifier = Modifier.weight(1f),
                    ) { Text(tr("采用云端", "Use Cloud")) }

                    OutlinedButton(
                        enabled = !resolving && serverMemo != null,
                        onClick = {
                            resolve(AppI18n.t("已保存冲突副本并恢复原笔记", "Saved conflict copy and restored original note")) {
                                repo.resolveConflictSaveLocalAsCopy(session, item)
                            }
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text(tr("另存副本", "Save Copy")) }

                    Button(
                        enabled = !resolving && serverMemo != null,
                        onClick = { resolve(AppI18n.t("已以本地版本为准提交同步", "Kept local version for sync")) { repo.resolveConflictKeepLocal(session, item) } },
                        modifier = Modifier.weight(1f),
                    ) {
                        if (resolving) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(4.dp))
                        }
                        Text(tr("保留本地", "Keep Local"))
                    }
                }
            }
        }
    }
}
