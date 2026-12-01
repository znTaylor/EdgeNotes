package com.nullptr.evernotes.ui.companion

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nullptr.evernotes.AppContainer
import com.nullptr.evernotes.data.ai.AiSkill
import com.nullptr.evernotes.data.ai.AiSkillEngine
import com.nullptr.evernotes.data.ai.AiSkillsStore
import com.nullptr.evernotes.data.ai.CompanionStreamEvent
import com.nullptr.evernotes.data.ai.localizedFor
import com.nullptr.evernotes.data.api.CompanionAction
import com.nullptr.evernotes.data.api.CompanionAnswer
import com.nullptr.evernotes.data.api.CompanionMemory
import com.nullptr.evernotes.data.api.CompanionQuestion
import com.nullptr.evernotes.data.api.CompanionTodo
import com.nullptr.evernotes.data.api.CompanionToolCall
import com.nullptr.evernotes.data.api.CompanionTurn
import com.nullptr.evernotes.data.api.CompanionTurnFocus
import com.nullptr.evernotes.data.session.Session
import com.nullptr.evernotes.data.sync.describe
import com.nullptr.evernotes.i18n.AppI18n
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.UUID

data class CompanionThreadSummary(
    val threadId: String,
    val title: String,
    val updatedAt: String,
    val turnCount: Int,
)

class CompanionViewModel(
    private val container: AppContainer,
    initialFocusMemoId: String?,
) : ViewModel() {
    val session: Session? get() = container.sessions.session.value

    var allTurns by mutableStateOf<List<CompanionTurn>>(emptyList())
        private set
    var activeThreadId by mutableStateOf(UUID.randomUUID().toString())
        private set
    var memories by mutableStateOf<List<CompanionMemory>>(emptyList())
        private set
    var actions by mutableStateOf<List<CompanionAction>>(emptyList())
        private set
    var focus by mutableStateOf<CompanionTurnFocus?>(null)
        private set

    var loading by mutableStateOf(true)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    var allowNotes by mutableStateOf(true)
    var allowWrites by mutableStateOf(true)
    var useMemory by mutableStateOf(true)

    val skillsStore: AiSkillsStore = container.aiSkills
    val allSkills: StateFlow<List<AiSkill>> = container.aiSkills.skills
    var activeSkillIds by mutableStateOf<List<String>>(emptyList())
        private set

    fun activeSkills(): List<AiSkill> {
        val byId = allSkills.value.associateBy { it.id }
        return activeSkillIds.mapNotNull { id ->
            byId[id]?.takeIf { it.enabled && it.supportsCompanion() }
        }
    }

    fun toggleActiveSkill(skillId: String) {
        if (skillId in activeSkillIds) {
            activeSkillIds = activeSkillIds - skillId
        } else {
            val trimmed = if (activeSkillIds.size >= 3) activeSkillIds.drop(1) else activeSkillIds
            activeSkillIds = trimmed + skillId
        }
    }

    fun removeActiveSkill(skillId: String) {
        activeSkillIds = activeSkillIds - skillId
    }

    // Live streaming state for active turn
    var streamingTurnId by mutableStateOf<String?>(null)
        private set
    var streamingUserMessage by mutableStateOf<String?>(null)
        private set
    var streamingResponse by mutableStateOf("")
        private set
    var streamingProcess by mutableStateOf("")
        private set
    var streamingTools by mutableStateOf<List<CompanionToolCall>>(emptyList())
        private set
    var streamingTodos by mutableStateOf<List<CompanionTodo>>(emptyList())
        private set
    var streamingQuestions by mutableStateOf<List<CompanionQuestion>>(emptyList())
        private set
    var streamingUsedRelay by mutableStateOf(false)
        private set

    private var streamJob: Job? = null
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages

    val isStreaming: Boolean get() = streamJob != null

    val threads: List<CompanionThreadSummary>
        get() = allTurns
            .groupBy { it.threadId }
            .map { (tid, list) ->
                val sorted = list.sortedBy { it.createdAt }
                CompanionThreadSummary(
                    threadId = tid,
                    title = sorted.firstOrNull()?.message?.trim()?.take(28).orEmpty().ifEmpty { AppI18n.t("对话", "Chat") },
                    updatedAt = sorted.lastOrNull()?.createdAt.orEmpty(),
                    turnCount = list.size,
                )
            }
            .sortedByDescending { it.updatedAt }

    val activeTurns: List<CompanionTurn>
        get() = allTurns.filter { it.threadId == activeThreadId }.sortedBy { it.createdAt }

    init {
        if (shouldSkipLoad(session)) {
            loading = false
        } else {
            if (!initialFocusMemoId.isNullOrBlank()) {
                loadFocusMemo(initialFocusMemoId)
            }
            reload()
        }
    }

    private fun loadFocusMemo(memoId: String) {
        val s = session?.takeUnless { shouldSkipLoad(it) } ?: return
        viewModelScope.launch {
            val memo = container.notes.resolveMemo(s.scope, memoId) ?: return@launch
            val nbName = container.notes.notebooks(s.scope).first()
                .firstOrNull { it.id == memo.notebookId }?.name
            val body = memo.contentMarkdown
            focus = CompanionTurnFocus(
                memoId = memo.id,
                notebookId = memo.notebookId,
                notebookTitle = nbName,
                title = memo.title,
                contentMarkdown = body.take(4000),
                contentTruncated = body.length > 4000,
            )
        }
    }

    fun clearFocus() {
        focus = null
    }

    fun reload(keepActiveThread: Boolean = false) {
        val s = session
        if (s == null || shouldSkipLoad(s)) {
            loading = false
            return
        }
        viewModelScope.launch {
            loading = true
            error = null
            runCatching {
                val loadedTurns = container.companion.listTurns(s)
                val loadedMemories = runCatching { container.companion.listMemories(s) }.getOrDefault(emptyList())
                val loadedActions = runCatching { container.companion.listActions(s) }.getOrDefault(emptyList())
                Triple(loadedTurns, loadedMemories, loadedActions)
            }.onSuccess { (turns, mems, acts) ->
                allTurns = turns
                memories = mems
                actions = acts
                if (!keepActiveThread && focus == null && turns.isNotEmpty() && allTurns.none { it.threadId == activeThreadId }) {
                    val newest = turns.maxByOrNull { it.createdAt }?.threadId
                    if (newest != null) activeThreadId = newest
                }
            }.onFailure {
                error = describe(it)
            }
            loading = false
        }
    }

    fun startNewThread() {
        stopStreaming()
        activeThreadId = UUID.randomUUID().toString()
        error = null
    }

    fun selectThread(threadId: String) {
        stopStreaming()
        activeThreadId = threadId
        error = null
    }

    fun sendMessage(rawMessage: String) {
        val s = session?.takeUnless { shouldSkipLoad(it) } ?: return
        val msg = rawMessage.trim()
        if (msg.isEmpty() || streamJob != null) return

        val companionSkills = allSkills.value.filter { it.enabled && it.supportsCompanion() }
        val slashMatch = AiSkillEngine.matchSlashCommand(msg, companionSkills)
        val turnSkills = (activeSkills() + listOfNotNull(slashMatch?.skill))
            .distinctBy { it.id }
            .take(4)
            .map { it.localizedFor() }

        val outboundMessage = if (slashMatch != null) {
            val localizedSkill = slashMatch.skill.localizedFor()
            val rest = slashMatch.remainingMessage.ifBlank {
                localizedSkill.defaultPrompt.ifBlank {
                    AppI18n.t(
                        "请按「${localizedSkill.name}」技能协助我处理当前内容。",
                        "Please assist me with the current content using the \"${localizedSkill.name}\" skill.",
                    )
                }
            }
            "/${slashMatch.skill.slug} $rest"
        } else {
            msg
        }

        error = null
        resetStreamingState(userMessage = outboundMessage)

        streamJob = viewModelScope.launch {
            collectStream(
                container.companion.streamTurn(
                    session = s,
                    threadId = activeThreadId,
                    message = outboundMessage,
                    useMemory = useMemory,
                    allowNotes = allowNotes,
                    allowWrites = allowWrites,
                    focus = focus,
                    activeSkills = turnSkills,
                ),
            )
        }
    }

    fun resumeTurn(turn: CompanionTurn, answers: List<CompanionAnswer>?) {
        val s = session?.takeUnless { shouldSkipLoad(it) } ?: return
        if (streamJob != null) return
        error = null
        resetStreamingState(userMessage = null)
        streamingTurnId = turn.id
        streamingResponse = turn.response
        streamingProcess = turn.process
        streamingTools = turn.tools
        streamingTodos = turn.todos

        val turnSkills = activeSkills().map { it.localizedFor() }
        streamJob = viewModelScope.launch {
            collectStream(container.companion.resumeTurn(s, turn.id, answers, activeSkills = turnSkills))
        }
    }

    private suspend fun collectStream(flow: kotlinx.coroutines.flow.Flow<CompanionStreamEvent>) {
        val s = session?.takeUnless { shouldSkipLoad(it) }
        try {
            flow.collect { event ->
                when (event) {
                    is CompanionStreamEvent.Start -> streamingTurnId = event.turnId
                    is CompanionStreamEvent.TextDelta -> streamingResponse += event.text
                    is CompanionStreamEvent.Process -> streamingProcess = event.text
                    is CompanionStreamEvent.Tools -> {
                        streamingTools = event.tools
                        streamingTodos = event.todos
                        streamingQuestions = event.questions
                    }
                    is CompanionStreamEvent.UsedRelay -> streamingUsedRelay = true
                    is CompanionStreamEvent.Done -> {
                        val doneTurn = event.turn
                        allTurns = allTurns.filterNot { it.id == doneTurn.id } + doneTurn
                        if (s != null) {
                            runCatching { container.companion.listActions(s) }.onSuccess { actions = it }
                            runCatching { container.companion.listMemories(s) }.onSuccess { memories = it }
                        }
                    }
                    is CompanionStreamEvent.Error -> {
                        error = event.message
                    }
                }
            }
        } catch (_: CancellationException) {
            if (s != null) {
                runCatching { container.companion.listTurns(s) }.onSuccess { allTurns = it }
            }
        } finally {
            streamJob = null
            streamingUserMessage = null
            streamingTurnId = null
            streamingResponse = ""
            streamingProcess = ""
            streamingTools = emptyList()
            streamingTodos = emptyList()
            streamingQuestions = emptyList()
            streamingUsedRelay = false
        }
    }

    private fun resetStreamingState(userMessage: String?) {
        streamingTurnId = null
        streamingUserMessage = userMessage
        streamingResponse = ""
        streamingProcess = ""
        streamingTools = emptyList()
        streamingTodos = emptyList()
        streamingQuestions = emptyList()
        streamingUsedRelay = false
    }

    fun stopStreaming() {
        val job = streamJob ?: return
        job.cancel()
        streamJob = null
    }

    fun clearHistory() {
        val s = session?.takeUnless { shouldSkipLoad(it) } ?: return
        stopStreaming()
        viewModelScope.launch {
            runCatching { container.companion.clearHistory(s) }
                .onSuccess {
                    allTurns = emptyList()
                    actions = emptyList()
                    activeThreadId = UUID.randomUUID().toString()
                    _messages.emit(AppI18n.t("已清空对话历史", "Chat history cleared"))
                }
                .onFailure { _messages.emit(AppI18n.t("清空失败：${describe(it)}", "Failed to clear: ${describe(it)}")) }
        }
    }

    fun saveMemory(content: String) {
        val s = session?.takeUnless { shouldSkipLoad(it) } ?: return
        val clean = content.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            runCatching { container.companion.saveMemory(s, clean) }
                .onSuccess { created ->
                    memories = listOf(created) + memories.filterNot { it.id == created.id }
                    _messages.emit(AppI18n.t("已保存记忆", "Memory saved"))
                }
                .onFailure { _messages.emit(AppI18n.t("保存失败：${describe(it)}", "Failed to save: ${describe(it)}")) }
        }
    }

    fun deleteMemory(memory: CompanionMemory) {
        val s = session?.takeUnless { shouldSkipLoad(it) } ?: return
        viewModelScope.launch {
            runCatching { container.companion.deleteMemory(s, memory.id, memory.version) }
                .onSuccess { memories = memories.filterNot { it.id == memory.id } }
                .onFailure { _messages.emit(AppI18n.t("删除记忆失败：${describe(it)}", "Failed to delete memory: ${describe(it)}")) }
        }
    }

    fun applyAction(action: CompanionAction) {
        val s = session?.takeUnless { shouldSkipLoad(it) } ?: return
        viewModelScope.launch {
            runCatching { container.companion.applyAction(s, action.id) }
                .onSuccess { updated ->
                    actions = actions.map { if (it.id == updated.id) updated else it }
                    _messages.emit(AppI18n.t("已执行建议操作", "Action applied"))
                }
                .onFailure { _messages.emit(AppI18n.t("执行失败：${describe(it)}", "Failed to apply: ${describe(it)}")) }
        }
    }

    fun dismissAction(action: CompanionAction) {
        val s = session?.takeUnless { shouldSkipLoad(it) } ?: return
        viewModelScope.launch {
            runCatching { container.companion.dismissAction(s, action.id) }
                .onSuccess { updated -> actions = actions.map { if (it.id == updated.id) updated else it } }
                .onFailure { _messages.emit(AppI18n.t("忽略失败：${describe(it)}", "Failed to dismiss: ${describe(it)}")) }
        }
    }

    override fun onCleared() {
        streamJob?.cancel()
    }

    companion object {
        internal fun shouldSkipLoad(session: Session?): Boolean = session == null || session.isLocal
    }
}
