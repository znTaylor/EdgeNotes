package com.nullptr.evernotes.ui.companion

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddComment
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nullptr.evernotes.data.ai.AiSkill
import com.nullptr.evernotes.data.ai.AiSkillEngine
import com.nullptr.evernotes.data.ai.localizedFor
import com.nullptr.evernotes.data.api.CompanionAction
import com.nullptr.evernotes.data.api.CompanionAnswer
import com.nullptr.evernotes.data.api.CompanionMemory
import com.nullptr.evernotes.data.api.CompanionQuestion
import com.nullptr.evernotes.data.api.CompanionToolCall
import com.nullptr.evernotes.data.api.CompanionTurn
import com.nullptr.evernotes.i18n.LocalAppLanguage
import com.nullptr.evernotes.i18n.tr
import com.nullptr.evernotes.ui.common.ModernComposerBar
import com.nullptr.evernotes.ui.common.ModernTextField
import com.nullptr.evernotes.ui.common.displayTitle
import com.nullptr.evernotes.ui.common.formatRelative
import com.nullptr.evernotes.ui.note.AiMarkdownPreview
import com.nullptr.evernotes.ui.note.AiSkillsManagerDialog

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CompanionScreen(
    vm: CompanionViewModel,
    onBack: () -> Unit,
    onOpenNote: (String) -> Unit,
) {
    val snackbar = remember { SnackbarHostState() }
    val listState = rememberLazyListState()
    var input by remember { mutableStateOf("") }
    var showThreadsMenu by remember { mutableStateOf(false) }
    var showMoreMenu by remember { mutableStateOf(false) }
    var showMemoriesSheet by remember { mutableStateOf(false) }
    var showSkillsSheet by remember { mutableStateOf(false) }
    var showSkillsManager by remember { mutableStateOf(false) }
    var confirmClearHistory by remember { mutableStateOf(false) }

    val lang = LocalAppLanguage.current
    val allSkills by vm.allSkills.collectAsState()
    val companionSkills = remember(allSkills, lang) {
        allSkills.filter { it.enabled && it.supportsCompanion() }.map { it.localizedFor(lang) }
    }
    val activeSkills = vm.activeSkills().map { it.localizedFor(lang) }

    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }

    val turns = vm.activeTurns
    val pendingActions = remember(vm.actions) { vm.actions.filter { it.status == "pending" } }

    LaunchedEffect(turns.size, vm.streamingResponse.length) {
        val totalItems = turns.size + (if (vm.isStreaming) 1 else 0)
        if (totalItems > 0) {
            listState.animateScrollToItem((totalItems - 1).coerceAtLeast(0))
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tr("返回", "Back")) }
                },
                title = {
                    Column {
                        Text(tr("AI 伴侣", "AI Companion"), maxLines = 1)
                        val activeThread = vm.threads.firstOrNull { it.threadId == vm.activeThreadId }
                        Text(
                            text = activeThread?.title ?: tr("新对话", "New Chat"),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { vm.startNewThread() }) {
                        Icon(Icons.Default.AddComment, contentDescription = tr("新对话", "New Chat"))
                    }
                    Box {
                        IconButton(onClick = { showThreadsMenu = true }) {
                            Icon(Icons.Default.History, contentDescription = tr("历史对话", "Chat History"))
                        }
                        DropdownMenu(expanded = showThreadsMenu, onDismissRequest = { showThreadsMenu = false }) {
                            if (vm.threads.isEmpty()) {
                                DropdownMenuItem(text = { Text(tr("暂无历史对话", "No chat history")) }, onClick = { showThreadsMenu = false })
                            } else {
                                vm.threads.take(15).forEach { thread ->
                                    val selected = thread.threadId == vm.activeThreadId
                                    DropdownMenuItem(
                                        text = {
                                            Column {
                                                Text(
                                                    thread.title,
                                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                val updatedText = formatRelative(thread.updatedAt, lang = lang)
                                                Text(
                                                    tr(
                                                        "${thread.turnCount} 轮 · $updatedText",
                                                        "${thread.turnCount} ${if (thread.turnCount == 1) "turn" else "turns"} · $updatedText",
                                                    ),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        },
                                        trailingIcon = if (selected) {
                                            { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                        } else null,
                                        onClick = {
                                            showThreadsMenu = false
                                            vm.selectThread(thread.threadId)
                                        },
                                    )
                                }
                            }
                        }
                    }
                    IconButton(onClick = { showMemoriesSheet = true }) {
                        Icon(Icons.Default.Memory, contentDescription = tr("长期记忆 (${vm.memories.size})", "Long-term Memories (${vm.memories.size})"))
                    }
                    Box {
                        IconButton(onClick = { showMoreMenu = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = tr("更多", "More"))
                        }
                        DropdownMenu(expanded = showMoreMenu, onDismissRequest = { showMoreMenu = false }) {
                            DropdownMenuItem(
                                text = { Text(tr("管理技能库 (Skills)", "Manage Skills")) },
                                onClick = { showMoreMenu = false; showSkillsManager = true },
                            )
                            DropdownMenuItem(
                                text = { Text(tr("刷新", "Refresh")) },
                                onClick = { showMoreMenu = false; vm.reload(keepActiveThread = true) },
                            )
                            DropdownMenuItem(
                                text = { Text(tr("清空全部对话历史", "Clear All Chat History"), color = MaterialTheme.colorScheme.error) },
                                onClick = { showMoreMenu = false; confirmClearHistory = true },
                            )
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding(),
        ) {
            // Controls + Focus Note Strip
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp),
            ) {
                FilterChip(
                    selected = vm.allowNotes,
                    onClick = { vm.allowNotes = !vm.allowNotes },
                    label = { Text(tr("检索笔记", "Search Notes")) },
                )
                FilterChip(
                    selected = vm.allowWrites,
                    enabled = vm.allowNotes,
                    onClick = { vm.allowWrites = !vm.allowWrites },
                    label = { Text(tr("允许整理", "Allow Edits")) },
                )
                FilterChip(
                    selected = vm.useMemory,
                    onClick = { vm.useMemory = !vm.useMemory },
                    label = { Text(tr("记忆 (${vm.memories.size})", "Memories (${vm.memories.size})")) },
                )
                FilterChip(
                    selected = activeSkills.isNotEmpty(),
                    onClick = { showSkillsSheet = true },
                    leadingIcon = { Icon(Icons.Default.Psychology, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text(if (activeSkills.isEmpty()) tr("技能", "Skills") else tr("技能 (${activeSkills.size})", "Skills (${activeSkills.size})")) },
                )
                activeSkills.forEach { skill ->
                    InputChip(
                        selected = true,
                        onClick = { vm.removeActiveSkill(skill.id) },
                        label = { Text(skill.name, maxLines = 1) },
                        trailingIcon = { Icon(Icons.Default.Close, contentDescription = tr("移除技能", "Remove skill"), modifier = Modifier.size(16.dp)) },
                    )
                }
                vm.focus?.let { f ->
                    val focusDisplayTitle = displayTitle(f.title, lang)
                    InputChip(
                        selected = true,
                        onClick = { vm.clearFocus() },
                        leadingIcon = { Icon(Icons.Default.Description, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text(tr("上下文：$focusDisplayTitle", "Context: $focusDisplayTitle"), maxLines = 1) },
                        trailingIcon = { Icon(Icons.Default.Close, contentDescription = tr("清除上下文", "Clear context"), modifier = Modifier.size(16.dp)) },
                    )
                }
            }

            HorizontalDivider()

            // Messages list
            Box(Modifier.fillMaxWidth().weight(1f)) {
                when {
                    vm.loading && turns.isEmpty() -> {
                        CircularProgressIndicator(Modifier.align(Alignment.Center))
                    }
                    turns.isEmpty() && !vm.isStreaming -> {
                        EmptyCompanionView(
                            hasFocusNote = vm.focus != null,
                            focusTitle = vm.focus?.title,
                            skills = companionSkills,
                            onSelectPrompt = { prompt -> vm.sendMessage(prompt) },
                        )
                    }
                    else -> {
                        LazyColumn(
                            state = listState,
                            contentPadding = PaddingValues(16.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            items(turns, key = { it.id }) { turn ->
                                val isLatestInterrupted = turn.id == turns.lastOrNull()?.id &&
                                    turn.status == "interrupted" &&
                                    turn.questions.isNotEmpty()
                                CompanionTurnCard(
                                    turn = turn,
                                    canAnswerQuestions = isLatestInterrupted && !vm.isStreaming,
                                    onSubmitAnswers = { answers -> vm.resumeTurn(turn, answers) },
                                    onOpenNote = onOpenNote,
                                )
                            }
                            if (vm.isStreaming) {
                                item(key = "streaming_turn") {
                                    StreamingTurnCard(
                                        userMessage = vm.streamingUserMessage,
                                        response = vm.streamingResponse,
                                        process = vm.streamingProcess,
                                        tools = vm.streamingTools,
                                        usedRelay = vm.streamingUsedRelay,
                                        onStop = vm::stopStreaming,
                                        onOpenNote = onOpenNote,
                                    )
                                }
                            }
                            if (pendingActions.isNotEmpty()) {
                                items(pendingActions, key = { "action_${it.id}" }) { act ->
                                    CompanionActionCard(
                                        action = act,
                                        onApply = { vm.applyAction(act) },
                                        onDismiss = { vm.dismissAction(act) },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            vm.error?.let { err ->
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = err,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                }
            }

            val slashSuggestions = remember(input, companionSkills, vm.isStreaming) {
                if (vm.isStreaming) emptyList() else AiSkillEngine.filterSlashSuggestions(input, companionSkills)
            }
            if (slashSuggestions.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                    shadowElevation = 2.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                        .heightIn(max = 200.dp),
                ) {
                    LazyColumn(modifier = Modifier.fillMaxWidth()) {
                        items(slashSuggestions, key = { "slash_${it.id}" }) { skill ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { input = "/${skill.slug} " }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(
                                            text = "/${skill.slug}",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.primary,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        Text(
                                            text = skill.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (skill.description.isNotBlank()) {
                                        Text(
                                            text = skill.description,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = {
                                        input = ""
                                        vm.sendMessage("/${skill.slug}")
                                    },
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Filled.Send,
                                        contentDescription = tr("立即运行技能", "Run skill now"),
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                            )
                        }
                    }
                }
            }

            // Composer
            ModernComposerBar(
                value = input,
                onValueChange = { input = it },
                placeholder = tr("问问你的笔记库，或输入 / 调用技能…", "Ask your notes, or type / for skills…"),
                onSend = {
                    if (input.isNotBlank() && !vm.isStreaming) {
                        val text = input
                        input = ""
                        vm.sendMessage(text)
                    }
                },
                streaming = vm.isStreaming,
                onStop = vm::stopStreaming,
            )
        }
    }

    if (showMemoriesSheet) {
        CompanionMemoriesSheet(
            memories = vm.memories,
            onSave = vm::saveMemory,
            onDelete = vm::deleteMemory,
            onDismiss = { showMemoriesSheet = false },
        )
    }

    if (showSkillsSheet) {
        CompanionSkillsPickerSheet(
            skills = companionSkills,
            activeSkillIds = vm.activeSkillIds.toSet(),
            onToggle = { skill -> vm.toggleActiveSkill(skill.id) },
            onQuickRun = { skill ->
                showSkillsSheet = false
                vm.sendMessage("/${skill.slug}")
            },
            onManage = {
                showSkillsSheet = false
                showSkillsManager = true
            },
            onDismiss = { showSkillsSheet = false },
        )
    }

    if (showSkillsManager) {
        AiSkillsManagerDialog(
            store = vm.skillsStore,
            activeSkillIds = vm.activeSkillIds.toSet(),
            onToggleActive = { skill -> vm.toggleActiveSkill(skill.id) },
            onDismiss = { showSkillsManager = false },
        )
    }

    if (confirmClearHistory) {
        AlertDialog(
            onDismissRequest = { confirmClearHistory = false },
            title = { Text(tr("清空全部对话历史？", "Clear All Chat History?")) },
            text = {
                Text(
                    tr(
                        "将删除该工作区下的 AI 伴侣历史对话记录（长期记忆保留），无法撤销。",
                        "This will permanently delete AI Companion chat history for this workspace (long-term memories are kept).",
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = { confirmClearHistory = false; vm.clearHistory() }) {
                    Text(tr("清空", "Clear"), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmClearHistory = false }) { Text(tr("取消", "Cancel")) } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EmptyCompanionView(
    hasFocusNote: Boolean,
    focusTitle: String?,
    skills: List<AiSkill>,
    onSelectPrompt: (String) -> Unit,
) {
    val lang = LocalAppLanguage.current
    val starters = buildList {
        if (hasFocusNote) {
            val title = displayTitle(focusTitle, lang)
            add(
                tr(
                    "总结「$title」的核心要点，并给出整理建议",
                    "Summarize the key points of \"$title\" and suggest ways to organize it",
                ),
            )
        }
        add(tr("帮我总结最近新增和修改过的重要笔记", "Summarize my recently added and updated notes"))
        add(tr("查看我在各笔记本里的待办事项并汇总", "Find and summarize to-dos across my notebooks"))
        add(tr("帮我找找关于工作或学习规划的笔记", "Find notes related to work or study plans"))
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier.fillMaxSize().padding(24.dp),
    ) {
        Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(34.dp))
        Spacer(Modifier.height(10.dp))
        Text(tr("AI 伴侣", "AI Companion"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Text(
            tr(
                "可以跨笔记本搜索、总结关联内容，并按你的指令创建或整理笔记。",
                "Search across notebooks, summarize related notes, and create or organize notes on command.",
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            for (prompt in starters) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    tonalElevation = 1.dp,
                    modifier = Modifier.fillMaxWidth().clickable { onSelectPrompt(prompt) },
                ) {
                    Text(
                        text = prompt,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
            }
        }
        if (skills.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                for (skill in skills.take(4)) {
                    AssistChip(
                        onClick = { onSelectPrompt("/${skill.slug}") },
                        leadingIcon = { Icon(Icons.Default.Psychology, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text(skill.name) },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CompanionTurnCard(
    turn: CompanionTurn,
    canAnswerQuestions: Boolean,
    onSubmitAnswers: (List<CompanionAnswer>) -> Unit,
    onOpenNote: (String) -> Unit,
) {
    var showProcess by remember(turn.id) { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        // User bubble
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Surface(
                shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp),
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.fillMaxWidth(0.85f),
            ) {
                Text(
                    text = turn.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }
        }

        // Process & Tool calls collapsible summary
        if (turn.tools.isNotEmpty() || turn.process.isNotBlank()) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showProcess = !showProcess },
            ) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = tr(
                                "执行步骤：${turn.tools.size} 次工具调用" +
                                    if (turn.sources.isNotEmpty()) " · 引用 ${turn.sources.size} 篇笔记" else "",
                                "Steps: ${turn.tools.size} ${if (turn.tools.size == 1) "tool call" else "tool calls"}" +
                                    if (turn.sources.isNotEmpty()) {
                                        " · ${turn.sources.size} ${if (turn.sources.size == 1) "note" else "notes"} cited"
                                    } else {
                                        ""
                                    },
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(
                            if (showProcess) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    if (showProcess) {
                        Spacer(Modifier.height(6.dp))
                        for (tool in turn.tools) {
                            Text(
                                text = "• ${tool.name} (${tool.status})" + (tool.error?.let { ": $it" } ?: ""),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (tool.status == "error") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (turn.process.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = turn.process,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        // Assistant reply
        if (turn.response.isNotBlank()) {
            Surface(
                shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 6.dp, bottomEnd = 20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(14.dp)) {
                    AiMarkdownPreview(markdown = turn.response)
                }
            }
        }

        // Referenced or affected notes (tap to open directly)
        val linkedNotes = remember(turn.sources, turn.tools) {
            val map = LinkedHashMap<String, String>()
            turn.tools.flatMap { it.effects }.forEach { eff ->
                val id = eff.memoId
                if (!id.isNullOrBlank()) map[id] = eff.title?.takeIf { it.isNotBlank() } ?: id
            }
            turn.sources.forEach { src ->
                map.putIfAbsent(src.id, src.title.takeIf { it.isNotBlank() } ?: src.id)
            }
            map.entries.toList()
        }
        if (linkedNotes.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for ((memoId, title) in linkedNotes) {
                    AssistChip(
                        onClick = { onOpenNote(memoId) },
                        leadingIcon = { Icon(Icons.Default.Description, contentDescription = null, modifier = Modifier.size(15.dp)) },
                        label = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                }
            }
        }

        // Interactive questions if paused waiting for user input
        if (canAnswerQuestions && turn.questions.isNotEmpty()) {
            CompanionQuestionsCard(
                questions = turn.questions,
                onSubmit = onSubmitAnswers,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CompanionQuestionsCard(
    questions: List<CompanionQuestion>,
    onSubmit: (List<CompanionAnswer>) -> Unit,
) {
    val selectedOptions = remember(questions) { mutableStateMapOf<String, Set<String>>() }
    val textAnswers = remember(questions) { mutableStateMapOf<String, String>() }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f),
        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(tr("需要你确认以下问题后继续：", "Please answer the following to continue:"), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            for (q in questions) {
                Text(q.prompt, style = MaterialTheme.typography.bodyMedium)
                val opts = q.options.orEmpty()
                if (opts.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (opt in opts) {
                            val currentSet = selectedOptions[q.id].orEmpty()
                            val checked = opt.id in currentSet
                            FilterChip(
                                selected = checked,
                                onClick = {
                                    selectedOptions[q.id] = if (q.inputType == "single_select") {
                                        if (checked) emptySet() else setOf(opt.id)
                                    } else {
                                        if (checked) currentSet - opt.id else currentSet + opt.id
                                    }
                                },
                                label = { Text(opt.label) },
                            )
                        }
                    }
                }
                ModernTextField(
                    value = textAnswers[q.id].orEmpty(),
                    onValueChange = { textAnswers[q.id] = it },
                    placeholder = tr("补充说明（可选）", "Additional notes (optional)"),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Button(
                    shape = RoundedCornerShape(12.dp),
                    onClick = {
                    val answers = questions.map { q ->
                        CompanionAnswer(
                            questionId = q.id,
                            optionIds = selectedOptions[q.id]?.toList()?.takeIf { it.isNotEmpty() },
                            text = textAnswers[q.id]?.trim()?.takeIf { it.isNotEmpty() },
                        )
                    }
                    onSubmit(answers)
                }) {
                    Text(tr("提交并继续", "Submit & Continue"))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StreamingTurnCard(
    userMessage: String?,
    response: String,
    process: String,
    tools: List<CompanionToolCall>,
    usedRelay: Boolean,
    onStop: () -> Unit,
    onOpenNote: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        if (!userMessage.isNullOrBlank()) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Surface(
                    shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.fillMaxWidth(0.85f),
                ) {
                    Text(
                        text = userMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 6.dp, bottomEnd = 20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    val runningTool = tools.lastOrNull { it.status == "running" }?.name.orEmpty()
                    Text(
                        text = if (tools.any { it.status == "running" }) {
                            tr("正在执行工具 $runningTool…", "Running tool $runningTool…")
                        } else {
                            tr("思考与回复中…", "Thinking and replying…")
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f),
                    )
                    if (usedRelay) {
                        Text(tr("经中继  ", "Via relay  "), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = onStop) { Text(tr("停止", "Stop")) }
                }

                if (tools.isNotEmpty() || process.isNotBlank()) {
                    for (tool in tools) {
                        Text(
                            text = "• ${tool.name} (${tool.status})",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                if (response.isNotBlank()) {
                    AiMarkdownPreview(markdown = response)
                }

                val liveNotes = tools.flatMap { it.effects }.mapNotNull { eff ->
                    val id = eff.memoId ?: return@mapNotNull null
                    id to (eff.title ?: id)
                }.distinctBy { it.first }
                if (liveNotes.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for ((id, title) in liveNotes) {
                            AssistChip(onClick = { onOpenNote(id) }, label = { Text(title, maxLines = 1) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CompanionActionCard(
    action: CompanionAction,
    onApply: () -> Unit,
    onDismiss: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        tonalElevation = 2.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = tr("待确认整理建议（${action.plan.kind}）", "Pending Suggestion (${action.plan.kind})"),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
            )
            action.plan.title?.let { Text(tr("标题：$it", "Title: $it"), style = MaterialTheme.typography.bodyMedium) }
            if (action.plan.reason.isNotBlank()) {
                Text(action.plan.reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Spacer(Modifier.weight(1f))
                OutlinedButton(onClick = onDismiss) { Text(tr("忽略", "Dismiss")) }
                Button(onClick = onApply) { Text(tr("执行建议", "Apply")) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CompanionMemoriesSheet(
    memories: List<CompanionMemory>,
    onSave: (String) -> Unit,
    onDelete: (CompanionMemory) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var newMemory by remember { mutableStateOf("") }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 520.dp)
                .imePadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(tr("AI 伴侣长期记忆 (${memories.size})", "AI Companion Memories (${memories.size})"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ModernTextField(
                    value = newMemory,
                    onValueChange = { newMemory = it.take(500) },
                    placeholder = tr("添加一条长期偏好或背景记忆…", "Add a preference or background memory…"),
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    enabled = newMemory.isNotBlank(),
                    onClick = {
                        onSave(newMemory)
                        newMemory = ""
                    },
                ) {
                    Icon(Icons.Default.Add, contentDescription = tr("添加记忆", "Add memory"))
                }
            }
            HorizontalDivider()
            if (memories.isEmpty()) {
                Text(tr("暂无记忆记录", "No memories yet"), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 20.dp))
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(memories, key = { it.id }) { mem ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            ) {
                                Text(mem.content, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                                IconButton(onClick = { onDelete(mem) }) {
                                    Icon(Icons.Default.Delete, contentDescription = tr("删除记忆", "Delete memory"), tint = MaterialTheme.colorScheme.outline)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CompanionSkillsPickerSheet(
    skills: List<AiSkill>,
    activeSkillIds: Set<String>,
    onToggle: (AiSkill) -> Unit,
    onQuickRun: (AiSkill) -> Unit,
    onManage: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 540.dp)
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = tr("挂载对话技能 (${activeSkillIds.size}/3)", "Active Chat Skills (${activeSkillIds.size}/3)"),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onManage) { Text(tr("管理 / 导入 SKILL.md", "Manage / Import SKILL.md")) }
            }
            Text(
                text = tr(
                    "挂载后 AI 伴侣在接下来的回答与工具调用中会自动遵守技能规范；也可以直接点击右侧发送图标单次运行。",
                    "Active skills guide the AI Companion's replies and tool calls in this chat. Tap the send icon on the right for a single run.",
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HorizontalDivider()
            if (skills.isEmpty()) {
                Text(tr("暂无已启用的伴侣技能", "No enabled Companion skills"), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 20.dp))
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(skills, key = { it.id }) { skill ->
                        val active = skill.id in activeSkillIds
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            tonalElevation = if (active) 3.dp else 1.dp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onToggle(skill) },
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            ) {
                                Switch(checked = active, onCheckedChange = { onToggle(skill) })
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = "${skill.name}  /${skill.slug}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (skill.description.isNotBlank()) {
                                        Text(
                                            text = skill.description,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                IconButton(onClick = { onQuickRun(skill) }) {
                                    Icon(
                                        Icons.AutoMirrored.Filled.Send,
                                        contentDescription = tr("运行技能", "Run skill"),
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
