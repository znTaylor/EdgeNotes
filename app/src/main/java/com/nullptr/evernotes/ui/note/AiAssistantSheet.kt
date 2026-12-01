package com.nullptr.evernotes.ui.note

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.WarningAmber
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nullptr.evernotes.AppContainer
import com.nullptr.evernotes.data.MemoTags
import com.nullptr.evernotes.data.ai.AiDraftCompletion
import com.nullptr.evernotes.data.ai.AiDraftIncompleteReason
import com.nullptr.evernotes.data.ai.AiSkill
import com.nullptr.evernotes.data.ai.AiStreamEvent
import com.nullptr.evernotes.data.ai.localizedFor
import com.nullptr.evernotes.data.api.AiGenerateBody
import com.nullptr.evernotes.data.api.AiModelConfig
import com.nullptr.evernotes.data.api.AiPromptTemplate
import com.nullptr.evernotes.data.api.AiProviderConfig
import com.nullptr.evernotes.data.api.AiSettingsResponse
import com.nullptr.evernotes.data.api.AiTagSuggestion
import com.nullptr.evernotes.data.api.AiTagSuggestionsBody
import com.nullptr.evernotes.data.api.ApiException
import com.nullptr.evernotes.data.session.Session
import com.nullptr.evernotes.data.sync.describe
import com.nullptr.evernotes.ui.common.ModernComposerBar
import com.nullptr.evernotes.editor.AiEditorSelection
import com.nullptr.evernotes.i18n.AppI18n
import com.nullptr.evernotes.i18n.LocalAppLanguage
import com.nullptr.evernotes.i18n.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

enum class AiApplyMode { Append, Replace }

private enum class DraftViewMode {
    Preview,
    Diff,
    Raw,
}

@Composable
private fun draftViewModeLabel(mode: DraftViewMode): String = when (mode) {
    DraftViewMode.Preview -> tr("预览", "Preview")
    DraftViewMode.Diff -> tr("对比", "Diff")
    DraftViewMode.Raw -> tr("原文", "Raw")
}

private enum class ExtraParamDrawer {
    None,
    Language,
    Tone,
}

private data class AiQuickAction(
    val key: String,
    val label: String,
    val action: String,
    val promptId: String? = null,
    val parameterKind: String = "none",
    val allowsReplace: Boolean = true,
)

private data class AiDraftVersion(
    val id: Long,
    val label: String,
    val action: String,
    val promptId: String?,
    val targetLanguage: String?,
    val tone: String?,
    val instruction: String?,
    val activeSkill: AiSkill? = null,
    val allowsReplace: Boolean,
    val sourceText: String,
    val requestText: String,
    val text: String = "",
    val generating: Boolean = true,
    val progress: Pair<Int, Int>? = null,
    val usedRelay: Boolean = false,
    val completion: AiDraftCompletion = AiDraftCompletion(),
    val error: String? = null,
    val errorCode: String? = null,
)

private val NON_REPLACEABLE_ACTIONS = setOf(
    "summarize",
    "extract-key-points",
    "extract-todos",
    "continue-writing",
)

private val TARGET_LANGUAGE_CODES = listOf(
    "en",
    "zh-CN",
    "zh-TW",
    "ja",
    "ko",
    "fr",
    "de",
    "es",
    "pt",
    "pl",
)

private val TONE_CODES = listOf(
    "professional",
    "friendly",
    "casual",
    "direct",
)

@Composable
private fun targetLanguageLabel(code: String): String = when (code) {
    "en" -> tr("英语", "English")
    "zh-CN" -> tr("简体中文", "Simplified Chinese")
    "zh-TW" -> tr("繁体中文", "Traditional Chinese")
    "ja" -> tr("日语", "Japanese")
    "ko" -> tr("韩语", "Korean")
    "fr" -> tr("法语", "French")
    "de" -> tr("德语", "German")
    "es" -> tr("西班牙语", "Spanish")
    "pt" -> tr("葡萄牙语", "Portuguese")
    "pl" -> tr("波兰语", "Polish")
    else -> code
}

@Composable
private fun toneLabel(code: String): String = when (code) {
    "professional" -> tr("专业严谨", "Professional")
    "friendly" -> tr("友好亲切", "Friendly")
    "casual" -> tr("轻松自然", "Casual")
    "direct" -> tr("直接干练", "Direct")
    else -> code
}

@Composable
private fun providerLabel(provider: String): String = when (provider) {
    "anthropic" -> "Anthropic"
    "google" -> "Gemini"
    else -> tr("OpenAI 兼容", "OpenAI-compatible")
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AiAssistantSheet(
    container: AppContainer,
    session: Session,
    memoId: String,
    noteTitle: String,
    noteMarkdown: String,
    currentTags: List<String>,
    selection: AiEditorSelection?,
    canMutateMemo: Boolean,
    onApply: (draftMarkdown: String, mode: AiApplyMode, selectionMode: Boolean) -> Unit,
    onSaveAsNewNote: (draftMarkdown: String, actionLabel: String) -> Unit,
    onAddTag: (String) -> Unit,
    onOpenCompanion: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val appLang = LocalAppLanguage.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val hasSelection = selection != null && (selection.markdown.isNotBlank() || selection.text.isNotBlank())
    var useSelection by remember(memoId, selection) { mutableStateOf(hasSelection) }
    var selectionPreviewExpanded by remember(memoId, selection) { mutableStateOf(false) }
    val selectedPreviewText = remember(selection) {
        selection?.let { it.text.ifBlank { it.markdown } }?.trim().orEmpty()
    }
    val activeSource = remember(useSelection, selection, noteMarkdown) {
        if (useSelection && selection != null) selection.markdown.ifBlank { selection.text }
        else noteMarkdown
    }
    val selectionChars = remember(selection) {
        selection?.let { it.text.ifBlank { it.markdown }.length } ?: 0
    }

    var aiSettings by remember { mutableStateOf<AiSettingsResponse?>(null) }
    var prompts by remember { mutableStateOf<List<AiPromptTemplate>>(emptyList()) }
    var settingsLoading by remember { mutableStateOf(true) }
    var settingsError by remember { mutableStateOf<String?>(null) }
    var switchingModel by remember { mutableStateOf(false) }
    var modelMenuOpen by remember { mutableStateOf(false) }
    var configReloadNonce by remember { mutableIntStateOf(0) }
    var showPromptsManager by remember { mutableStateOf(false) }
    var showSkillsManager by remember { mutableStateOf(false) }

    val allSkills by container.aiSkills.skills.collectAsState()
    val noteSkills = remember(allSkills, appLang) {
        allSkills.filter { it.enabled && it.supportsNoteAi() }.map { it.localizedFor(appLang) }
    }

    var lastLang by remember(session.scope) {
        mutableStateOf(container.uiPreferences.lastAiTargetLanguage(session.scope))
    }
    var paramDrawer by remember { mutableStateOf(ExtraParamDrawer.None) }
    var pendingParamAction by remember { mutableStateOf<AiQuickAction?>(null) }

    var versions by remember { mutableStateOf<List<AiDraftVersion>>(emptyList()) }
    var activeIndex by remember { mutableIntStateOf(-1) }
    var nextVersionId by remember { mutableLongStateOf(1L) }
    var viewMode by remember { mutableStateOf(DraftViewMode.Preview) }
    var customInput by remember { mutableStateOf("") }
    var activeJob by remember { mutableStateOf<Job?>(null) }

    var tagSuggestLoading by remember { mutableStateOf(false) }
    var tagSuggestError by remember { mutableStateOf<String?>(null) }
    var suggestedTags by remember { mutableStateOf<List<AiTagSuggestion>>(emptyList()) }
    var addedTagsLocal by remember(memoId, currentTags) { mutableStateOf<List<String>>(emptyList()) }

    DisposableEffect(Unit) {
        onDispose { activeJob?.cancel() }
    }

    LaunchedEffect(session.scope, configReloadNonce, appLang) {
        settingsLoading = true
        settingsError = null
        val loadedSettings = runCatching { container.ai.loadSettings(session) }
        val loadedPrompts = runCatching { container.ai.loadPrompts(session, appLang.apiLocale) }
        loadedSettings
            .onSuccess { aiSettings = it }
            .onFailure { settingsError = describe(it) }
        loadedPrompts.onSuccess { prompts = it }
        settingsLoading = false
    }

    val selectableModels: List<Pair<AiProviderConfig, AiModelConfig>> = remember(aiSettings) {
        aiSettings?.providers
            ?.filter { it.isEnabled && it.hasApiKey && !it.credentialsUnavailable }
            ?.flatMap { provider -> provider.models.map { model -> provider to model } }
            .orEmpty()
    }
    val activeModel: Pair<AiProviderConfig, AiModelConfig>? = remember(aiSettings, selectableModels) {
        val defaultId = aiSettings?.defaultModelId
        selectableModels.firstOrNull { it.second.id == defaultId } ?: selectableModels.firstOrNull()
    }

    val promptsBySeed = remember(prompts) {
        prompts.mapNotNull { p -> p.seedKey?.let { it to p } }.toMap()
    }
    val customPrompts = remember(prompts) {
        prompts.filter { it.origin == "custom" }
    }

    val lblSummarize = tr("摘要", "Summarize")
    val lblImprove = tr("润色", "Polish")
    val lblKeypoints = tr("提炼要点", "Key points")
    val lblTodos = tr("提取待办", "Action items")
    val lblShort = tr("精简", "Shorten")
    val lblLong = tr("扩写", "Expand")
    val lblContinue = tr("续写", "Continue")
    val builtInActions = remember(promptsBySeed, appLang) {
        fun promptFor(action: String) = promptsBySeed[action]
        listOf(
            AiQuickAction("summarize", lblSummarize, "summarize", promptFor("summarize")?.id, allowsReplace = false),
            AiQuickAction("improve", lblImprove, "improve-writing", promptFor("improve-writing")?.id, allowsReplace = true),
            AiQuickAction("keypoints", lblKeypoints, "extract-key-points", promptFor("extract-key-points")?.id, allowsReplace = false),
            AiQuickAction("todos", lblTodos, "extract-todos", promptFor("extract-todos")?.id, allowsReplace = false),
            AiQuickAction("short", lblShort, "make-shorter", promptFor("make-shorter")?.id, allowsReplace = true),
            AiQuickAction("long", lblLong, "make-longer", promptFor("make-longer")?.id, allowsReplace = true),
            AiQuickAction("continue", lblContinue, "continue-writing", promptFor("continue-writing")?.id, allowsReplace = false),
        )
    }

    fun updateVersion(id: Long, transform: (AiDraftVersion) -> AiDraftVersion) {
        versions = versions.map { if (it.id == id) transform(it) else it }
    }

    fun stopGeneration() {
        val current = versions.getOrNull(activeIndex)
        activeJob?.cancel()
        activeJob = null
        if (current != null && current.generating) {
            updateVersion(current.id) {
                it.copy(
                    generating = false,
                    progress = null,
                    completion = it.completion.stopped(),
                )
            }
        }
    }

    fun startGeneration(
        label: String,
        action: String,
        promptId: String? = null,
        targetLanguage: String? = null,
        tone: String? = null,
        instruction: String? = null,
        activeSkill: AiSkill? = null,
        allowsReplace: Boolean = action !in NON_REPLACEABLE_ACTIONS,
        sourceOverride: String? = null,
        baseSourceForDiff: String = activeSource,
    ) {
        val requestContent = (sourceOverride ?: activeSource)
        if (requestContent.isBlank()) {
            Toast.makeText(context, AppI18n.t("当前内容为空，无法调用 AI", "Content is empty; cannot run AI"), Toast.LENGTH_SHORT).show()
            return
        }
        activeJob?.cancel()
        paramDrawer = ExtraParamDrawer.None
        pendingParamAction = null
        if (targetLanguage != null) {
            lastLang = targetLanguage
            container.uiPreferences.setLastAiTargetLanguage(session.scope, targetLanguage)
        }

        val versionId = nextVersionId++
        val initial = AiDraftVersion(
            id = versionId,
            label = label,
            action = action,
            promptId = promptId,
            targetLanguage = targetLanguage,
            tone = tone,
            instruction = instruction,
            activeSkill = activeSkill,
            allowsReplace = allowsReplace,
            sourceText = baseSourceForDiff,
            requestText = requestContent,
        )
        versions = versions + initial
        activeIndex = versions.lastIndex
        viewMode = DraftViewMode.Preview

        val body = AiGenerateBody(
            action = action,
            promptId = promptId,
            locale = appLang.apiLocale,
            title = noteTitle,
            contentMarkdown = requestContent,
            stream = true,
            targetLanguage = targetLanguage,
            tone = tone,
            instruction = instruction,
        )

        activeJob = scope.launch {
            var currentText = ""
            var completion = AiDraftCompletion()
            try {
                container.ai.streamGenerate(session, body, activeSkill = activeSkill).collect { event ->
                    completion = completion.track(event)
                    when (event) {
                        is AiStreamEvent.Start -> Unit
                        is AiStreamEvent.UsedRelay -> updateVersion(versionId) { it.copy(usedRelay = true) }
                        is AiStreamEvent.TextDelta -> {
                            currentText += event.text
                            updateVersion(versionId) { it.copy(text = currentText, completion = completion) }
                        }
                        is AiStreamEvent.TextReset -> {
                            currentText = event.text
                            updateVersion(versionId) { it.copy(text = currentText, completion = completion) }
                        }
                        is AiStreamEvent.Progress -> {
                            updateVersion(versionId) { it.copy(progress = event.part to event.parts) }
                        }
                        is AiStreamEvent.Error -> {
                            val errMsg = if (event.code == "ai_stream_interrupted") {
                                AppI18n.t(
                                    "连接在生成完成前中断，已保留已生成内容。",
                                    "Connection interrupted before completion; partial output kept.",
                                )
                            } else {
                                event.message
                            }
                            updateVersion(versionId) {
                                it.copy(
                                    generating = false,
                                    progress = null,
                                    completion = completion,
                                    error = errMsg,
                                    errorCode = event.code,
                                )
                            }
                        }
                        is AiStreamEvent.Finish -> {
                            updateVersion(versionId) {
                                it.copy(
                                    generating = false,
                                    progress = null,
                                    completion = completion,
                                )
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                updateVersion(versionId) {
                    it.copy(
                        generating = false,
                        progress = null,
                        completion = completion.stopped(),
                    )
                }
                throw e
            } catch (e: Exception) {
                val code = (e as? ApiException)?.code
                updateVersion(versionId) {
                    it.copy(
                        generating = false,
                        progress = null,
                        completion = completion.failed(),
                        error = describe(e),
                        errorCode = code,
                    )
                }
            } finally {
                val settled = versions.firstOrNull { it.id == versionId }
                if (settled != null && settled.generating) {
                    updateVersion(versionId) { it.copy(generating = false, progress = null) }
                }
                if (versions.lastOrNull()?.id == versionId) {
                    activeJob = null
                }
            }
        }
    }

    fun requestTagSuggestions() {
        val bodySource = noteMarkdown.ifBlank { activeSource }
        if (noteTitle.isBlank() && bodySource.isBlank()) {
            Toast.makeText(
                context,
                AppI18n.t("笔记标题和正文为空，无法推荐标签", "Title and body are empty; cannot suggest tags"),
                Toast.LENGTH_SHORT,
            ).show()
            return
        }
        tagSuggestLoading = true
        tagSuggestError = null
        scope.launch {
            runCatching {
                container.ai.suggestTags(
                    session = session,
                    input = AiTagSuggestionsBody(
                        title = noteTitle,
                        contentMarkdown = bodySource,
                        currentTags = currentTags,
                        locale = appLang.apiLocale,
                    ),
                )
            }.onSuccess { list ->
                suggestedTags = list
                if (list.isEmpty()) {
                    tagSuggestError = AppI18n.t("暂无新的标签建议", "No new tag suggestions")
                }
            }.onFailure {
                tagSuggestError = describe(it)
            }
            tagSuggestLoading = false
        }
    }

    val activeDraft = versions.getOrNull(activeIndex)
    val unconfigured = (!settingsLoading && aiSettings != null && selectableModels.isEmpty()) ||
        activeDraft?.errorCode == "ai_not_configured"

    ModalBottomSheet(
        onDismissRequest = {
            stopGeneration()
            onDismiss()
        },
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 380.dp, max = 660.dp)
                .imePadding()
                .padding(bottom = 12.dp),
        ) {
            // Header: Title + Companion + 1-Tap Model Switcher
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = tr("AI 助手", "AI Assistant"),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.weight(1f))
                if (onOpenCompanion != null) {
                    IconButton(
                        onClick = onOpenCompanion,
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Forum,
                            contentDescription = tr("AI 伴侣", "AI Companion"),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                }
                Box {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                        modifier = Modifier.clickable(enabled = selectableModels.isNotEmpty() && !switchingModel) {
                            modelMenuOpen = true
                        },
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            if (settingsLoading || switchingModel) {
                                CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.5.dp)
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(
                                text = activeModel?.second?.displayName
                                    ?: if (settingsLoading) tr("加载模型…", "Loading models…") else tr("未配置模型", "No model configured"),
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 136.dp),
                            )
                            if (selectableModels.isNotEmpty()) {
                                Icon(
                                    imageVector = Icons.Default.KeyboardArrowDown,
                                    contentDescription = tr("切换模型", "Switch model"),
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                    DropdownMenu(
                        expanded = modelMenuOpen,
                        onDismissRequest = { modelMenuOpen = false },
                    ) {
                        for ((provider, model) in selectableModels) {
                            val selected = model.id == activeModel?.second?.id
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(
                                            text = model.displayName,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        )
                                        Text(
                                            text = "${provider.displayName} (${providerLabel(provider.provider)})",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                },
                                trailingIcon = if (selected) {
                                    { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }
                                } else null,
                                onClick = {
                                    modelMenuOpen = false
                                    if (!selected) {
                                        switchingModel = true
                                        scope.launch {
                                            runCatching { container.ai.switchDefaultModel(session, model.id) }
                                                .onSuccess { updated ->
                                                    aiSettings = updated
                                                    Toast.makeText(
                                                        context,
                                                        AppI18n.t("已切换为 ${model.displayName}", "Switched to ${model.displayName}"),
                                                        Toast.LENGTH_SHORT,
                                                    ).show()
                                                }
                                                .onFailure {
                                                    Toast.makeText(
                                                        context,
                                                        AppI18n.t("切换模型失败：${describe(it)}", "Failed to switch model: ${describe(it)}"),
                                                        Toast.LENGTH_SHORT,
                                                    ).show()
                                                }
                                            switchingModel = false
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }

            if (settingsError != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = tr("AI 设置读取失败：${settingsError.orEmpty()}", "Failed to load AI settings: ${settingsError.orEmpty()}"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { configReloadNonce += 1 }) { Text(tr("重试", "Retry")) }
                }
            }

            if (hasSelection) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (useSelection) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.24f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLow
                    },
                    border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = if (useSelection) {
                                    tr("已选内容 · ${selectionChars} 字", "Selected · $selectionChars chars")
                                } else {
                                    tr("当前范围：整篇笔记（已保留选区）", "Scope: Full note (selection kept)")
                                },
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (useSelection) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = if (useSelection) tr("改用整篇", "Use full note") else tr("切回选中", "Use selection"),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable { useSelection = !useSelection }
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                        if (useSelection && selectedPreviewText.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(IntrinsicSize.Min)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { selectionPreviewExpanded = !selectionPreviewExpanded }
                                    .padding(vertical = 2.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(3.dp)
                                        .fillMaxHeight()
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.72f)),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = selectedPreviewText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = if (selectionPreviewExpanded) 12 else 3,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }

            // 1-Tap Quick Actions Row
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(builtInActions, key = { it.key }) { item ->
                    AssistChip(
                        onClick = {
                            startGeneration(
                                label = item.label,
                                action = item.action,
                                promptId = item.promptId,
                                allowsReplace = item.allowsReplace,
                            )
                        },
                        label = { Text(item.label) },
                    )
                }
                item(key = "translate_quick") {
                    val targetName = targetLanguageLabel(lastLang)
                    val quickTranslateLabel = tr("译为$targetName", "Translate to $targetName")
                    AssistChip(
                        onClick = {
                            startGeneration(
                                label = quickTranslateLabel,
                                action = "translate",
                                promptId = promptsBySeed["translate"]?.id,
                                targetLanguage = lastLang,
                                allowsReplace = true,
                            )
                        },
                        label = { Text(quickTranslateLabel) },
                    )
                }
                item(key = "translate_pick") {
                    FilterChip(
                        selected = paramDrawer == ExtraParamDrawer.Language,
                        onClick = {
                            pendingParamAction = null
                            paramDrawer = if (paramDrawer == ExtraParamDrawer.Language) ExtraParamDrawer.None else ExtraParamDrawer.Language
                        },
                        label = { Text(tr("翻译 ▾", "Translate ▾")) },
                    )
                }
                item(key = "tone_pick") {
                    FilterChip(
                        selected = paramDrawer == ExtraParamDrawer.Tone,
                        onClick = {
                            pendingParamAction = null
                            paramDrawer = if (paramDrawer == ExtraParamDrawer.Tone) ExtraParamDrawer.None else ExtraParamDrawer.Tone
                        },
                        label = { Text(tr("改语气 ▾", "Tone ▾")) },
                    )
                }
                items(customPrompts, key = { "prompt_${it.id}" }) { prompt ->
                    AssistChip(
                        onClick = {
                            val quick = AiQuickAction(
                                key = "prompt_${prompt.id}",
                                label = prompt.name,
                                action = prompt.action,
                                promptId = prompt.id,
                                parameterKind = prompt.parameterKind,
                                allowsReplace = prompt.resultMode != "append" &&
                                    (prompt.seedKey == null || prompt.seedKey !in NON_REPLACEABLE_ACTIONS),
                            )
                            when (prompt.parameterKind) {
                                "target-language" -> {
                                    pendingParamAction = quick
                                    paramDrawer = ExtraParamDrawer.Language
                                }
                                "tone" -> {
                                    pendingParamAction = quick
                                    paramDrawer = ExtraParamDrawer.Tone
                                }
                                else -> startGeneration(
                                    label = quick.label,
                                    action = quick.action,
                                    promptId = quick.promptId,
                                    allowsReplace = quick.allowsReplace,
                                )
                            }
                        },
                        label = { Text(prompt.name) },
                    )
                }
                items(noteSkills, key = { "skill_${it.id}" }) { skill ->
                    val skillRunLabel = tr("技能：${skill.name}", "Skill: ${skill.name}")
                    val fallbackInstruction = tr(
                        "请严格按照「${skill.name}」技能规范处理当前笔记内容。",
                        "Process the current note strictly according to the \"${skill.name}\" skill instructions.",
                    )
                    AssistChip(
                        onClick = {
                            startGeneration(
                                label = skillRunLabel,
                                action = "custom",
                                instruction = skill.defaultPrompt.ifBlank { fallbackInstruction },
                                activeSkill = skill,
                                allowsReplace = true,
                            )
                        },
                        leadingIcon = {
                            Icon(Icons.Default.Psychology, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        label = { Text(skill.name) },
                    )
                }
                item(key = "suggest_tags") {
                    AssistChip(
                        enabled = !tagSuggestLoading,
                        onClick = { requestTagSuggestions() },
                        leadingIcon = {
                            if (tagSuggestLoading) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 1.5.dp)
                            } else {
                                Icon(Icons.Default.Tag, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                        },
                        label = { Text(tr("推荐标签", "Suggest tags")) },
                    )
                }
                item(key = "manage_prompts") {
                    AssistChip(
                        onClick = { showPromptsManager = true },
                        leadingIcon = {
                            Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        label = { Text(tr("管理提示词", "Prompts")) },
                    )
                }
                item(key = "manage_skills") {
                    AssistChip(
                        onClick = { showSkillsManager = true },
                        leadingIcon = {
                            Icon(Icons.Default.Psychology, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        label = { Text(tr("管理技能", "Skills")) },
                    )
                }
            }

            // Inline Language or Tone Sub-picker
            if (paramDrawer != ExtraParamDrawer.None) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (paramDrawer == ExtraParamDrawer.Language) {
                        items(TARGET_LANGUAGE_CODES, key = { it }) { code ->
                            val name = targetLanguageLabel(code)
                            val customPendingLabel = pendingParamAction?.let { "${it.label} ($name)" }
                            val translateLabel = tr("译为$name", "Translate to $name")
                            FilterChip(
                                selected = code == lastLang,
                                onClick = {
                                    val custom = pendingParamAction
                                    if (custom != null) {
                                        startGeneration(
                                            label = customPendingLabel ?: "${custom.label} ($name)",
                                            action = custom.action,
                                            promptId = custom.promptId,
                                            targetLanguage = code,
                                            allowsReplace = custom.allowsReplace,
                                        )
                                    } else {
                                        startGeneration(
                                            label = translateLabel,
                                            action = "translate",
                                            promptId = promptsBySeed["translate"]?.id,
                                            targetLanguage = code,
                                            allowsReplace = true,
                                        )
                                    }
                                },
                                label = { Text(name) },
                            )
                        }
                    } else if (paramDrawer == ExtraParamDrawer.Tone) {
                        items(TONE_CODES, key = { it }) { code ->
                            val name = toneLabel(code)
                            val customPendingLabel = pendingParamAction?.let { "${it.label} ($name)" }
                            val toneRunLabel = tr("语气：$name", "Tone: $name")
                            AssistChip(
                                onClick = {
                                    val custom = pendingParamAction
                                    if (custom != null) {
                                        startGeneration(
                                            label = customPendingLabel ?: "${custom.label} ($name)",
                                            action = custom.action,
                                            promptId = custom.promptId,
                                            tone = code,
                                            allowsReplace = custom.allowsReplace,
                                        )
                                    } else {
                                        startGeneration(
                                            label = toneRunLabel,
                                            action = "change-tone",
                                            promptId = promptsBySeed["change-tone"]?.id,
                                            tone = code,
                                            allowsReplace = true,
                                        )
                                    }
                                },
                                label = { Text(name) },
                            )
                        }
                    }
                }
            }

            // Suggested Tags Strip
            if (suggestedTags.isNotEmpty() || tagSuggestError != null) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                        if (tagSuggestError != null && suggestedTags.isEmpty()) {
                            Text(
                                text = tagSuggestError.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = tr("推荐标签（点击添加到笔记）", "Suggested tags (tap to add)"),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = { suggestedTags = emptyList(); tagSuggestError = null }) {
                                    Text(tr("收起", "Hide"))
                                }
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                for (suggestion in suggestedTags) {
                                    val alreadyAdded = MemoTags.hasExactTag(currentTags + addedTagsLocal, suggestion.name)
                                    FilterChip(
                                        selected = alreadyAdded,
                                        enabled = canMutateMemo && !alreadyAdded,
                                        onClick = {
                                            addedTagsLocal = addedTagsLocal + suggestion.name
                                            onAddTag(suggestion.name)
                                        },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = if (alreadyAdded) Icons.Default.Check else Icons.Default.Add,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp),
                                            )
                                        },
                                        label = {
                                            Text(
                                                if (suggestion.existing) tr("#${suggestion.name} · 已有", "#${suggestion.name} · Existing")
                                                else tr("#${suggestion.name} · 新标签", "#${suggestion.name} · New"),
                                            )
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(Modifier.padding(top = 4.dp))

            // Main Draft Area
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                when {
                    unconfigured -> {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp)
                                .align(Alignment.Center),
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.padding(20.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AutoAwesome,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(28.dp),
                                )
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    text = tr("尚未配置可用 AI 模型", "No AI model configured"),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = tr(
                                        "请先在 EdgeEver 网页端「设置 → 模型与代理」中添加并启用模型，配置会自动同步到这里。",
                                        "Add and enable an AI model in EdgeEver Web under Settings → Models & Providers; it will sync here automatically.",
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.height(12.dp))
                                OutlinedButton(onClick = { configReloadNonce += 1 }) {
                                    Text(tr("重新检测", "Check again"))
                                }
                            }
                        }
                    }

                    activeDraft == null -> {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp)
                                .align(Alignment.Center),
                        ) {
                            Text(
                                text = tr("点击上方快捷按钮立即生成", "Tap a quick action above to generate"),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium,
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = if (useSelection) {
                                    tr(
                                        "当前针对已选中的 $selectionChars 字进行处理，结果支持预览、对比、多版本切换与一键撤销。",
                                        "Processing $selectionChars selected characters. Supports preview, diff, draft versions, and one-tap undo.",
                                    )
                                } else {
                                    tr(
                                        "当前针对整篇笔记进行处理，支持摘要、润色、翻译、微调对比与一键撤销。",
                                        "Processing the entire note. Supports summarize, polish, translate, refine with diff, and one-tap undo.",
                                    )
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    else -> {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            // Draft Sub-toolbar: View switcher + Version Pager + Status/Stop
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                            ) {
                                SingleChoiceSegmentedButtonRow {
                                    DraftViewMode.entries.forEachIndexed { idx, mode ->
                                        SegmentedButton(
                                            selected = viewMode == mode,
                                            onClick = { viewMode = mode },
                                            shape = SegmentedButtonDefaults.itemShape(
                                                index = idx,
                                                count = DraftViewMode.entries.size,
                                            ),
                                            label = { Text(draftViewModeLabel(mode), maxLines = 1) },
                                        )
                                    }
                                }
                                Spacer(Modifier.weight(1f))
                                if (versions.size > 1) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        IconButton(
                                            enabled = activeIndex > 0,
                                            onClick = {
                                                stopGeneration()
                                                activeIndex -= 1
                                            },
                                            modifier = Modifier.size(30.dp),
                                        ) {
                                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = tr("上一版本", "Previous version"))
                                        }
                                        Text(
                                            text = "${activeIndex + 1}/${versions.size}",
                                            style = MaterialTheme.typography.labelMedium,
                                        )
                                        IconButton(
                                            enabled = activeIndex < versions.lastIndex,
                                            onClick = {
                                                stopGeneration()
                                                activeIndex += 1
                                            },
                                            modifier = Modifier.size(30.dp),
                                        ) {
                                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = tr("下一版本", "Next version"))
                                        }
                                    }
                                }
                                if (activeDraft.generating) {
                                    Spacer(Modifier.width(6.dp))
                                    OutlinedButton(
                                        onClick = { stopGeneration() },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    ) {
                                        Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(tr("停止", "Stop"))
                                    }
                                }
                            }

                            // Status / Warning / Relay strip
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(horizontal = 16.dp),
                            ) {
                                Text(
                                    text = activeDraft.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                if (activeDraft.generating) {
                                    CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.5.dp)
                                    val progressLabel = activeDraft.progress?.let { (p, total) ->
                                        tr("分段 $p/$total", "Part $p/$total")
                                    } ?: tr("生成中…", "Generating…")
                                    Text(
                                        text = progressLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (activeDraft.usedRelay) {
                                    Surface(
                                        shape = RoundedCornerShape(4.dp),
                                        color = MaterialTheme.colorScheme.secondaryContainer,
                                    ) {
                                        Text(
                                            text = tr("经服务端中继", "Via server relay"),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                            }

                            val incompleteReason = if (!activeDraft.generating) activeDraft.completion.incompleteReason() else null
                            if (!activeDraft.generating && activeDraft.text.isNotBlank() && incompleteReason != null) {
                                val notice = when {
                                    incompleteReason == AiDraftIncompleteReason.Truncated && activeDraft.completion.incompleteParts.isNotEmpty() -> {
                                        val zhParts = activeDraft.completion.incompleteParts.joinToString("、")
                                        val enParts = activeDraft.completion.incompleteParts.joinToString(", ")
                                        tr(
                                            "第 $zhParts 部分未完整生成并已保留原文，仅支持复制或追加。",
                                            "Part $enParts did not finish and kept original text; only Copy or Append is allowed.",
                                        )
                                    }
                                    incompleteReason == AiDraftIncompleteReason.Truncated ->
                                        tr(
                                            "生成已达到模型输出长度上限，为避免内容丢失已禁用「替换」。",
                                            "Output reached the model's length limit. Replace is disabled to prevent data loss.",
                                        )
                                    incompleteReason == AiDraftIncompleteReason.Stopped ->
                                        tr(
                                            "已手动停止生成，可继续微调、复制或追加，已禁用「替换」。",
                                            "Generation stopped. You can refine, copy, or append; Replace is disabled.",
                                        )
                                    else ->
                                        tr(
                                            "生成未正常完成，为防止丢失原文已禁用「替换」。",
                                            "Generation did not finish cleanly. Replace is disabled to prevent data loss.",
                                        )
                                }
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 6.dp),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    ) {
                                        Icon(
                                            Icons.Default.WarningAmber,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = notice,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onErrorContainer,
                                        )
                                    }
                                }
                            }

                            activeDraft.error?.let { err ->
                                Text(
                                    text = err,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                                )
                            }

                            // Scrollable Draft Content
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                                    .verticalScroll(rememberScrollState())
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                            ) {
                                when {
                                    activeDraft.text.isBlank() && activeDraft.generating -> {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.padding(vertical = 24.dp),
                                        ) {
                                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                            Spacer(Modifier.width(10.dp))
                                            Text(tr("正在连接模型并流式生成…", "Connecting and streaming…"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                    viewMode == DraftViewMode.Preview -> {
                                        AiMarkdownPreview(markdown = activeDraft.text)
                                    }
                                    viewMode == DraftViewMode.Diff -> {
                                        AiDiffPreview(
                                            original = activeDraft.sourceText,
                                            revised = activeDraft.text,
                                        )
                                    }
                                    else -> {
                                        SelectionContainer {
                                            Text(
                                                text = activeDraft.text,
                                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Bottom Sticky Prompt / Refine Bar
            val refineTarget = activeDraft?.takeIf { !it.generating && it.text.isNotBlank() }
            fun submitCustomPrompt() {
                val prompt = customInput.trim()
                if (prompt.isEmpty() || activeDraft?.generating == true) return
                customInput = ""
                if (refineTarget != null) {
                    startGeneration(
                        label = AppI18n.t("微调：$prompt", "Refine: $prompt"),
                        action = "custom",
                        instruction = prompt,
                        allowsReplace = refineTarget.allowsReplace,
                        sourceOverride = refineTarget.text,
                        baseSourceForDiff = refineTarget.sourceText,
                    )
                } else {
                    startGeneration(
                        label = AppI18n.t("自定义：$prompt", "Custom: $prompt"),
                        action = "custom",
                        instruction = prompt,
                        allowsReplace = true,
                    )
                }
            }
            ModernComposerBar(
                value = customInput,
                onValueChange = { customInput = it },
                placeholder = if (refineTarget != null) {
                    tr("继续微调当前草稿，如：再精简一半…", "Refine this draft, e.g. make it half as long…")
                } else {
                    tr("输入自定义要求，如：整理成周报…", "Enter custom instruction, e.g. turn into a weekly report…")
                },
                onSend = { submitCustomPrompt() },
                streaming = activeDraft?.generating == true,
                onStop = { stopGeneration() },
                extraAction = if (activeDraft != null && !activeDraft.generating) {
                    {
                        IconButton(
                            onClick = {
                                startGeneration(
                                    label = activeDraft.label,
                                    action = activeDraft.action,
                                    promptId = activeDraft.promptId,
                                    targetLanguage = activeDraft.targetLanguage,
                                    tone = activeDraft.tone,
                                    instruction = activeDraft.instruction,
                                    activeSkill = activeDraft.activeSkill,
                                    allowsReplace = activeDraft.allowsReplace,
                                    sourceOverride = activeDraft.requestText,
                                    baseSourceForDiff = activeDraft.sourceText,
                                )
                            },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                Icons.Default.Refresh,
                                contentDescription = tr("重新生成", "Regenerate"),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                } else null,
            )

            // Apply Action Bar
            if (activeDraft != null && !activeDraft.generating && activeDraft.text.isNotBlank()) {
                val cleanDraft = activeDraft.text.trim()
                val replaceEnabled = canMutateMemo &&
                    activeDraft.allowsReplace &&
                    activeDraft.completion.incompleteReason() == null

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(
                                ClipData.newPlainText(
                                    AppI18n.t("EdgeNotes AI 草稿", "EdgeNotes AI Draft"),
                                    cleanDraft,
                                ),
                            )
                            Toast.makeText(context, AppI18n.t("已复制草稿", "Draft copied"), Toast.LENGTH_SHORT).show()
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(tr("复制", "Copy"), maxLines = 1)
                    }
                    OutlinedButton(
                        enabled = canMutateMemo,
                        onClick = { onApply(cleanDraft, AiApplyMode.Append, useSelection) },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(tr("追加", "Append"), maxLines = 1)
                    }
                    Button(
                        enabled = replaceEnabled,
                        onClick = { onApply(cleanDraft, AiApplyMode.Replace, useSelection) },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Icon(Icons.Default.SwapHoriz, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(tr("替换", "Replace"), maxLines = 1)
                    }
                    TextButton(
                        onClick = { onSaveAsNewNote(cleanDraft, activeDraft.label) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.NoteAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(tr("存为新笔记", "Save as note"), maxLines = 1)
                    }
                }
            }
        }
    }

    if (showPromptsManager) {
        AiPromptsManagerDialog(
            container = container,
            session = session,
            onPromptsChanged = { prompts = it },
            onDismiss = { showPromptsManager = false },
        )
    }

    if (showSkillsManager) {
        AiSkillsManagerDialog(
            store = container.aiSkills,
            onDismiss = { showSkillsManager = false },
        )
    }
}
