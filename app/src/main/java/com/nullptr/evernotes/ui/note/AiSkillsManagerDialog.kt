package com.nullptr.evernotes.ui.note

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.nullptr.evernotes.data.ai.AiSkill
import com.nullptr.evernotes.data.ai.AiSkillMarkdownCodec
import com.nullptr.evernotes.data.ai.AiSkillsStore
import java.util.UUID

private val SKILL_TARGETS = listOf(
    AiSkill.TARGET_BOTH to "伴侣 + 笔记",
    AiSkill.TARGET_COMPANION to "仅 AI 伴侣",
    AiSkill.TARGET_NOTE to "仅笔记助手",
)

private val SAMPLE_SKILL_MD = """
---
name: "读书笔记提炼"
slug: "book-notes"
description: "将零散摘录整合成金句卡片与行动启发"
target: both
defaultPrompt: "帮我按读书笔记技能梳理这段摘录"
---

阅读用户提供的书摘或思考片段，按以下格式整理：
1. **核心观点一句话**：概括作者要论证的核心结论。
2. **金句与原文呼应**（保留关键原句）。
3. **3 个可执行启发**：说明如何应用到当前工作或生活。
""".trimIndent()

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AiSkillsManagerDialog(
    store: AiSkillsStore,
    activeSkillIds: Set<String> = emptySet(),
    onToggleActive: ((AiSkill) -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val skills by store.skills.collectAsState()

    var editingTarget by remember { mutableStateOf<AiSkill?>(null) }
    var creatingNew by remember { mutableStateOf(false) }
    var showImportDialog by remember { mutableStateOf(false) }
    var showRestoreConfirm by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<AiSkill?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("AI 技能库 (Skills)") },
                    actions = {
                        IconButton(onClick = { showImportDialog = true }) {
                            Icon(Icons.Default.UploadFile, contentDescription = "导入 SKILL.md")
                        }
                        IconButton(onClick = { creatingNew = true }) {
                            Icon(Icons.Default.Add, contentDescription = "新建技能")
                        }
                        IconButton(onClick = { showRestoreConfirm = true }) {
                            Icon(Icons.Default.Restore, contentDescription = "恢复内置技能")
                        }
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Default.Close, contentDescription = "关闭")
                        }
                    },
                )
            },
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "技能相当于可复用的角色指令包（兼容 SKILL.md 格式）：可在 AI 伴侣中输入 /斜杠命令 调用，或在笔记 AI 助手里一键运行。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    )
                }

                errorMessage?.let { err ->
                    Text(
                        text = err,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                }

                if (skills.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("暂无技能，点右上角 + 新建或导入 SKILL.md", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(skills, key = { it.id }) { skill ->
                            val isPinnedActive = skill.id in activeSkillIds
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                tonalElevation = 1.dp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { editingTarget = skill },
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Icon(
                                            Icons.Default.Psychology,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = skill.name,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Switch(
                                            checked = skill.enabled,
                                            onCheckedChange = { checked -> store.toggleEnabled(skill.id, checked) },
                                        )
                                    }

                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        SkillBadge(
                                            text = "/${skill.slug}",
                                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                        )
                                        SkillBadge(
                                            text = targetLabel(skill.target),
                                            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        SkillBadge(
                                            text = if (skill.builtIn) "内置" else "自定义",
                                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                        )
                                    }

                                    if (skill.description.isNotBlank()) {
                                        Text(
                                            text = skill.description,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }

                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        if (onToggleActive != null && skill.enabled && skill.supportsCompanion()) {
                                            FilterChip(
                                                selected = isPinnedActive,
                                                onClick = { onToggleActive(skill) },
                                                leadingIcon = if (isPinnedActive) {
                                                    { Icon(Icons.Default.Check, null, Modifier.size(15.dp)) }
                                                } else null,
                                                label = { Text(if (isPinnedActive) "已挂载到当前对话" else "挂载到当前对话") },
                                            )
                                        }
                                        Spacer(Modifier.weight(1f))
                                        IconButton(
                                            onClick = {
                                                val md = AiSkillMarkdownCodec.formatSkillMarkdown(skill)
                                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                                cm?.setPrimaryClip(ClipData.newPlainText("SKILL.md", md))
                                                Toast.makeText(context, "已复制 SKILL.md", Toast.LENGTH_SHORT).show()
                                            },
                                        ) {
                                            Icon(Icons.Default.ContentCopy, contentDescription = "复制 SKILL.md", modifier = Modifier.size(18.dp))
                                        }
                                        if (!skill.builtIn) {
                                            IconButton(onClick = { deleteTarget = skill }) {
                                                Icon(
                                                    Icons.Default.Delete,
                                                    contentDescription = "删除技能",
                                                    tint = MaterialTheme.colorScheme.error,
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
        }
    }

    if (creatingNew || editingTarget != null) {
        SkillEditorDialog(
            existing = editingTarget,
            onSave = { edited ->
                runCatching { store.upsert(edited) }
                    .onSuccess {
                        errorMessage = null
                        creatingNew = false
                        editingTarget = null
                    }
                    .onFailure { errorMessage = it.message ?: "保存技能失败" }
            },
            onDismiss = {
                creatingNew = false
                editingTarget = null
            },
        )
    }

    if (showImportDialog) {
        SkillImportMarkdownDialog(
            onImport = { raw ->
                val created = store.importFromMarkdown(raw)
                Toast.makeText(context, "已导入技能：/${created.slug}", Toast.LENGTH_SHORT).show()
                showImportDialog = false
            },
            onDismiss = { showImportDialog = false },
        )
    }

    if (showRestoreConfirm) {
        AlertDialog(
            onDismissRequest = { showRestoreConfirm = false },
            title = { Text("恢复默认内置技能？") },
            text = { Text("将还原内置技能的默认指令，你自定义或导入的技能会继续保留。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showRestoreConfirm = false
                        store.restoreBuiltIns()
                        Toast.makeText(context, "已恢复内置技能", Toast.LENGTH_SHORT).show()
                    },
                ) { Text("恢复") }
            },
            dismissButton = { TextButton(onClick = { showRestoreConfirm = false }) { Text("取消") } },
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("删除技能？") },
            text = { Text("确定要删除「${target.name}」(/${target.slug}) 吗？此操作无法撤销。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        store.delete(target.id)
                        deleteTarget = null
                    },
                ) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun SkillBadge(
    text: String,
    containerColor: androidx.compose.ui.graphics.Color,
    contentColor: androidx.compose.ui.graphics.Color,
) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = containerColor,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = contentColor,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
        )
    }
}

private fun targetLabel(target: String): String = when (target) {
    AiSkill.TARGET_COMPANION -> "仅 AI 伴侣"
    AiSkill.TARGET_NOTE -> "仅笔记助手"
    else -> "伴侣 + 笔记"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SkillEditorDialog(
    existing: AiSkill?,
    onSave: (AiSkill) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember(existing) { mutableStateOf(existing?.name.orEmpty()) }
    var slug by remember(existing) { mutableStateOf(existing?.slug.orEmpty()) }
    var description by remember(existing) { mutableStateOf(existing?.description.orEmpty()) }
    var target by remember(existing) { mutableStateOf(existing?.target ?: AiSkill.TARGET_BOTH) }
    var defaultPrompt by remember(existing) { mutableStateOf(existing?.defaultPrompt.orEmpty()) }
    var instructions by remember(existing) { mutableStateOf(existing?.instructions.orEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "新建 AI 技能" else "编辑技能") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("技能名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = slug,
                    onValueChange = { slug = it },
                    label = { Text("斜杠命令 (/slug，可选)") },
                    placeholder = { Text("例如 weekly-review") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("一句话说明") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("适用入口", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((key, label) in SKILL_TARGETS) {
                        FilterChip(
                            selected = target == key,
                            onClick = { target = key },
                            label = { Text(label) },
                        )
                    }
                }
                OutlinedTextField(
                    value = defaultPrompt,
                    onValueChange = { defaultPrompt = it },
                    label = { Text("快捷触发默认问句（可选）") },
                    placeholder = { Text("直接发 /命令 无参数时自动填入") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = instructions,
                    onValueChange = { instructions = it },
                    label = { Text("技能指令正文（Markdown 规范 / 工作流）") },
                    minLines = 5,
                    maxLines = 12,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && instructions.isNotBlank(),
                onClick = {
                    val saved = AiSkill(
                        id = existing?.id ?: "custom:${UUID.randomUUID()}",
                        slug = slug.ifBlank { AiSkillMarkdownCodec.normalizeSlug(name) },
                        name = name.trim(),
                        description = description.trim(),
                        instructions = instructions.trim(),
                        builtIn = existing?.builtIn ?: false,
                        enabled = existing?.enabled ?: true,
                        target = target,
                        defaultPrompt = defaultPrompt.trim(),
                        updatedAt = System.currentTimeMillis(),
                    )
                    onSave(saved)
                },
            ) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

@Composable
private fun SkillImportMarkdownDialog(
    onImport: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var rawMarkdown by remember { mutableStateOf("") }
    var parseError by remember { mutableStateOf<String?>(null) }

    val openMdLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                ?: error("无法读取该文件")
        }.onSuccess { text ->
            rawMarkdown = text
            parseError = null
        }.onFailure {
            parseError = it.message ?: "读取文件失败"
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("导入 SKILL.md") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                openMdLauncher.launch(arrayOf("text/*", "application/octet-stream"))
                            }.onFailure {
                                parseError = "找不到可用的文件选择器"
                            }
                        },
                    ) { Text("从 .md 文件读取") }
                    TextButton(onClick = { rawMarkdown = SAMPLE_SKILL_MD; parseError = null }) {
                        Text("填入示例")
                    }
                }
                OutlinedTextField(
                    value = rawMarkdown,
                    onValueChange = { rawMarkdown = it; parseError = null },
                    label = { Text("粘贴 SKILL.md 全文（支持 YAML Frontmatter）") },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    minLines = 7,
                    maxLines = 14,
                    modifier = Modifier.fillMaxWidth(),
                )
                parseError?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = rawMarkdown.isNotBlank(),
                onClick = {
                    runCatching { onImport(rawMarkdown) }
                        .onFailure { parseError = it.message ?: "解析 SKILL.md 失败" }
                },
            ) { Text("导入") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}
