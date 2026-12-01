package com.nullptr.evernotes.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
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
import com.nullptr.evernotes.data.NotesRepository
import com.nullptr.evernotes.data.TemplateSeed
import com.nullptr.evernotes.data.session.Session
import com.nullptr.evernotes.data.sync.describe
import com.nullptr.evernotes.i18n.LocalAppLanguage
import com.nullptr.evernotes.i18n.tr
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TemplatePickerSheet(
    session: Session,
    repo: NotesRepository,
    onSelectTemplate: (TemplateSeed) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val lang = LocalAppLanguage.current
    var reloadNonce by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var userTemplates by remember { mutableStateOf<List<TemplateSeed>>(emptyList()) }
    var galleryTemplates by remember { mutableStateOf<List<TemplateSeed>>(emptyList()) }
    var confirmDelete by remember { mutableStateOf<TemplateSeed?>(null) }

    LaunchedEffect(session.scope, reloadNonce, lang) {
        loading = true
        loadError = null
        val userDeferred = async { runCatching { repo.listTemplates(session) } }
        val galleryDeferred = async { runCatching { repo.listTemplateGallery(session, lang.apiLocale) } }

        val userRes = userDeferred.await()
        val galleryRes = galleryDeferred.await()

        userRes.onSuccess { list ->
            userTemplates = list.map { tpl ->
                TemplateSeed(
                    templateId = tpl.id,
                    name = tpl.name,
                    description = tpl.description.orEmpty(),
                    title = tpl.title.orEmpty(),
                    contentMarkdown = tpl.contentMarkdown,
                    tags = tpl.tags,
                )
            }
        }.onFailure { err ->
            loadError = describe(err)
            userTemplates = emptyList()
        }

        // Older servers may not expose /api/v1/templates/gallery; hide gallery gracefully.
        galleryTemplates = galleryRes.getOrElse { emptyList() }.map { entry ->
            TemplateSeed(
                templateId = null,
                name = entry.name,
                description = entry.description,
                title = entry.title,
                contentMarkdown = entry.contentMarkdown,
                tags = entry.tags,
            )
        }
        loading = false
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 24.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        tr("从模板新建", "New from Template"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        tr(
                            "选择一个模板快速开始（也可在笔记详情菜单将常用笔记存为模板）",
                            "Choose a template to start quickly (you can also save a note as a template from its menu).",
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = tr("关闭", "Close"))
                }
            }

            HorizontalDivider(Modifier.padding(top = 6.dp))

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 180.dp, max = 460.dp)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item(key = "header_user") {
                    Text(
                        tr("我的模板", "My Templates"),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(vertical = 2.dp),
                    )
                }

                if (loading) {
                    item(key = "loading") {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(vertical = 12.dp),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(10.dp))
                            Text(tr("正在加载模板…", "Loading templates…"), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                } else if (loadError != null && userTemplates.isEmpty()) {
                    item(key = "error") {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                tr("加载我的模板失败：$loadError", "Failed to load templates: $loadError"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { reloadNonce += 1 }) { Text(tr("重试", "Retry")) }
                        }
                    }
                } else if (userTemplates.isEmpty()) {
                    item(key = "empty_user") {
                        Text(
                            tr(
                                "暂无个人模板。可在笔记详情页右上角菜单中选择“存为模板”。",
                                "No personal templates yet. Use \"Save as Template\" from a note's menu.",
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 4.dp),
                        )
                    }
                } else {
                    items(userTemplates, key = { "user-${it.templateId}" }) { seed ->
                        TemplateRow(
                            seed = seed,
                            canDelete = true,
                            onClick = {
                                onSelectTemplate(seed)
                                onDismiss()
                            },
                            onDeleteClick = { confirmDelete = seed },
                        )
                    }
                }

                if (galleryTemplates.isNotEmpty()) {
                    item(key = "header_gallery") {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            tr("预设模板库", "Preset Templates"),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(vertical = 2.dp),
                        )
                    }
                    items(galleryTemplates, key = { "gallery-${it.name}-${it.title}" }) { seed ->
                        TemplateRow(
                            seed = seed,
                            canDelete = false,
                            onClick = {
                                onSelectTemplate(seed)
                                onDismiss()
                            },
                            onDeleteClick = {},
                        )
                    }
                }
            }
        }
    }

    confirmDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text(tr("删除模板「${target.name}」？", "Delete template \"${target.name}\"?")) },
            text = {
                Text(
                    tr(
                        "删除后无法恢复，但不会影响此前用该模板创建的笔记。",
                        "This cannot be undone, but notes previously created from this template will not be affected.",
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val tplId = target.templateId
                    confirmDelete = null
                    if (tplId != null) {
                        scope.launch {
                            runCatching { repo.deleteTemplate(session, tplId) }
                                .onSuccess { reloadNonce += 1 }
                                .onFailure { loadError = describe(it) }
                        }
                    }
                }) { Text(tr("删除", "Delete"), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = null }) { Text(tr("取消", "Cancel")) }
            },
        )
    }
}

@Composable
private fun TemplateRow(
    seed: TemplateSeed,
    canDelete: Boolean,
    onClick: () -> Unit,
    onDeleteClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        tonalElevation = 1.dp,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = if (canDelete) 4.dp else 12.dp, top = 10.dp, bottom = 10.dp),
        ) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.size(36.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Default.GridView,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    seed.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (seed.description.isNotBlank()) {
                    Text(
                        seed.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (canDelete) {
                IconButton(onClick = onDeleteClick) {
                    Icon(
                        Icons.Default.DeleteOutline,
                        contentDescription = tr("删除模板", "Delete template"),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}
