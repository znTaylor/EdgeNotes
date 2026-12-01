package com.nullptr.evernotes.ui.note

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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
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
import com.nullptr.evernotes.AppContainer
import com.nullptr.evernotes.data.api.AiPromptCreateBody
import com.nullptr.evernotes.data.api.AiPromptTemplate
import com.nullptr.evernotes.data.session.Session
import com.nullptr.evernotes.data.sync.describe
import com.nullptr.evernotes.i18n.LocalAppLanguage
import com.nullptr.evernotes.i18n.tr
import com.nullptr.evernotes.ui.common.ModernTextField
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private val PARAM_KIND_KEYS = listOf("none", "target-language", "tone")
private val RESULT_MODE_KEYS = listOf("both", "append", "replace")

@Composable
private fun paramKindLabel(kind: String): String = when (kind) {
    "target-language" -> tr("需选目标语言", "Target language")
    "tone" -> tr("需选语气", "Tone")
    else -> tr("无额外参数", "No extra parameter")
}

@Composable
private fun resultModeLabel(mode: String): String = when (mode) {
    "append" -> tr("仅追加", "Append only")
    "replace" -> tr("仅替换", "Replace only")
    else -> tr("可追加/替换", "Append or replace")
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AiPromptsManagerDialog(
    container: AppContainer,
    session: Session,
    onPromptsChanged: (List<AiPromptTemplate>) -> Unit = {},
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val appLang = LocalAppLanguage.current
    val api = remember(session) { container.clientFor(session) }
    var reloadNonce by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var prompts by remember { mutableStateOf<List<AiPromptTemplate>>(emptyList()) }

    var editingTarget by remember { mutableStateOf<AiPromptTemplate?>(null) }
    var creatingNew by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<AiPromptTemplate?>(null) }

    LaunchedEffect(session.scope, reloadNonce, appLang) {
        loading = true
        error = null
        runCatching { api.listAiPrompts(appLang.apiLocale) }
            .onSuccess { list ->
                prompts = list
                onPromptsChanged(list)
            }
            .onFailure { error = describe(it) }
        loading = false
    }

    Dialog(
        onDismissRequest = { if (!busy) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(tr("管理 AI 提示词", "Manage AI Prompts"), maxLines = 1) },
                    actions = {
                        TextButton(
                            enabled = !busy && !loading,
                            onClick = {
                                busy = true
                                error = null
                                scope.launch {
                                    runCatching { api.restoreDefaultAiPrompts(appLang.apiLocale) }
                                        .onSuccess { res ->
                                            prompts = res.prompts
                                            onPromptsChanged(res.prompts)
                                        }
                                        .onFailure { error = describe(it) }
                                    busy = false
                                }
                            },
                        ) {
                            Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(tr("恢复默认", "Restore defaults"))
                        }
                        IconButton(enabled = !busy, onClick = { creatingNew = true }) {
                            Icon(Icons.Default.Add, contentDescription = tr("新建提示词", "New prompt"))
                        }
                        IconButton(enabled = !busy, onClick = onDismiss) {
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
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(6.dp))
                }
                when {
                    loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                    prompts.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            tr("暂无提示词模板，点右上角 + 新增", "No prompt templates yet. Tap + in the top right to add one."),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    else -> {
                        val customList = prompts.filter { it.origin == "custom" }
                        val defaultList = prompts.filter { it.origin != "custom" }
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            if (customList.isNotEmpty()) {
                                item {
                                    Text(
                                        tr("自定义提示词 (${customList.size})", "Custom Prompts (${customList.size})"),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.padding(top = 8.dp),
                                    )
                                }
                                items(customList, key = { it.id }) { p ->
                                    PromptTemplateCard(
                                        prompt = p,
                                        onClick = { editingTarget = p },
                                        onDelete = { deleteTarget = p },
                                    )
                                }
                            }
                            if (defaultList.isNotEmpty()) {
                                item {
                                    Text(
                                        tr("内置模板 (${defaultList.size})", "Built-in Templates (${defaultList.size})"),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(top = 8.dp),
                                    )
                                }
                                items(defaultList, key = { it.id }) { p ->
                                    PromptTemplateCard(
                                        prompt = p,
                                        onClick = { editingTarget = p },
                                        onDelete = { deleteTarget = p },
                                    )
                                }
                            }
                            item { Spacer(Modifier.height(24.dp)) }
                        }
                    }
                }
            }
        }
    }

    if (creatingNew || editingTarget != null) {
        val target = editingTarget
        var name by remember(target) { mutableStateOf(target?.name.orEmpty()) }
        var desc by remember(target) { mutableStateOf(target?.description.orEmpty()) }
        var instruction by remember(target) { mutableStateOf(target?.instruction.orEmpty()) }
        var paramKind by remember(target) { mutableStateOf(target?.parameterKind ?: "none") }
        var resultMode by remember(target) { mutableStateOf(target?.resultMode ?: "both") }

        AlertDialog(
            onDismissRequest = { if (!busy) { creatingNew = false; editingTarget = null } },
            title = { Text(if (target == null) tr("新建提示词", "New Prompt") else tr("编辑提示词", "Edit Prompt")) },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                ) {
                    ModernTextField(
                        value = name,
                        onValueChange = { name = it.take(80) },
                        label = tr("名称", "Name"),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    ModernTextField(
                        value = desc,
                        onValueChange = { desc = it.take(200) },
                        label = tr("简短说明（可选）", "Short description (optional)"),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    ModernTextField(
                        value = instruction,
                        onValueChange = { instruction = it.take(2000) },
                        label = tr("AI 指令", "AI instruction"),
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(tr("参数要求", "Parameter"), style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (k in PARAM_KIND_KEYS) {
                            FilterChip(selected = paramKind == k, onClick = { paramKind = k }, label = { Text(paramKindLabel(k)) })
                        }
                    }
                    Text(tr("结果落回模式", "Apply mode"), style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (k in RESULT_MODE_KEYS) {
                            FilterChip(selected = resultMode == k, onClick = { resultMode = k }, label = { Text(resultModeLabel(k)) })
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !busy && name.isNotBlank() && instruction.isNotBlank(),
                    onClick = {
                        busy = true
                        error = null
                        scope.launch {
                            val res = runCatching {
                                if (target == null) {
                                    api.createAiPrompt(
                                        AiPromptCreateBody(
                                            name = name.trim(),
                                            description = desc.trim().takeIf { it.isNotEmpty() },
                                            instruction = instruction.trim(),
                                            parameterKind = paramKind,
                                            resultMode = resultMode,
                                        ),
                                    )
                                } else {
                                    api.updateAiPrompt(
                                        target.id,
                                        buildJsonObject {
                                            put("name", name.trim())
                                            val cleanDesc = desc.trim()
                                            if (cleanDesc.isEmpty()) put("description", JsonNull)
                                            else put("description", cleanDesc)
                                            put("instruction", instruction.trim())
                                            put("parameterKind", paramKind)
                                            put("resultMode", resultMode)
                                        },
                                    )
                                }
                            }
                            res.onSuccess {
                                creatingNew = false
                                editingTarget = null
                                reloadNonce += 1
                            }.onFailure { error = describe(it) }
                            busy = false
                        }
                    },
                ) { Text(tr("保存", "Save")) }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { creatingNew = false; editingTarget = null }) {
                    Text(tr("取消", "Cancel"))
                }
            },
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { if (!busy) deleteTarget = null },
            title = { Text(tr("删除提示词「${target.name}」？", "Delete prompt \"${target.name}\"?")) },
            text = {
                Text(
                    if (target.origin == "custom") {
                        tr("删除后无法撤回。", "This cannot be undone.")
                    } else {
                        tr(
                            "内置模板删除后，可通过右上角「恢复默认」重新找回。",
                            "Built-in templates can be restored anytime via \"Restore defaults\" at the top right.",
                        )
                    },
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        busy = true
                        error = null
                        scope.launch {
                            runCatching { api.deleteAiPrompt(target.id) }
                                .onSuccess {
                                    deleteTarget = null
                                    reloadNonce += 1
                                }
                                .onFailure { error = describe(it) }
                            busy = false
                        }
                    },
                ) { Text(tr("删除", "Delete"), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { deleteTarget = null }) { Text(tr("取消", "Cancel")) }
            },
        )
    }
}

@Composable
private fun PromptTemplateCard(
    prompt: AiPromptTemplate,
    onClick: () -> Unit,
    onDelete: () -> Unit,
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
            modifier = Modifier.padding(14.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(prompt.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                prompt.description?.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    text = prompt.instruction,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Default.Delete, contentDescription = tr("删除", "Delete"), tint = MaterialTheme.colorScheme.outline)
            }
        }
    }
}
