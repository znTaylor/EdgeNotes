package com.nullptr.evernotes.data.ai

import com.nullptr.evernotes.data.api.ApiClient
import com.nullptr.evernotes.data.api.CompanionAction
import com.nullptr.evernotes.data.api.CompanionAnswer
import com.nullptr.evernotes.data.api.CompanionMemory
import com.nullptr.evernotes.data.api.CompanionToolCall
import com.nullptr.evernotes.data.api.CompanionTurn
import com.nullptr.evernotes.data.api.CompanionTurnFocus
import com.nullptr.evernotes.data.api.CompanionTurnInput
import com.nullptr.evernotes.data.session.Session
import com.nullptr.evernotes.i18n.AppI18n
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import okhttp3.OkHttpClient
import java.util.UUID

/** Coordinates EdgeEver AI Companion threads, turns, tools, memories, and action cards. */
class CompanionService(
    baseHttp: OkHttpClient,
    private val clientFor: (Session) -> ApiClient,
    private val onWorkspaceMutated: () -> Unit = {},
) {
    private val directClient = CompanionDirectClient(baseHttp)

    suspend fun listTurns(session: Session, threadId: String? = null): List<CompanionTurn> =
        clientFor(session).listCompanionTurns(threadId)

    suspend fun clearHistory(session: Session) =
        clientFor(session).clearCompanionHistory()

    suspend fun listMemories(session: Session): List<CompanionMemory> =
        clientFor(session).listCompanionMemories()

    suspend fun saveMemory(session: Session, content: String): CompanionMemory =
        clientFor(session).saveCompanionMemory(content)

    suspend fun deleteMemory(session: Session, id: String, version: Int) =
        clientFor(session).deleteCompanionMemory(id, version)

    suspend fun listActions(session: Session): List<CompanionAction> =
        clientFor(session).listCompanionActions()

    suspend fun applyAction(session: Session, id: String): CompanionAction {
        val action = clientFor(session).applyCompanionAction(id)
        onWorkspaceMutated()
        return action
    }

    suspend fun dismissAction(session: Session, id: String): CompanionAction =
        clientFor(session).dismissCompanionAction(id)

    fun streamTurn(
        session: Session,
        threadId: String,
        message: String,
        useMemory: Boolean,
        allowNotes: Boolean,
        allowWrites: Boolean,
        focus: CompanionTurnFocus? = null,
        activeSkills: List<AiSkill> = emptyList(),
    ): Flow<CompanionStreamEvent> = channelFlow {
        val api = clientFor(session)
        try {
            val prepared = api.prepareCompanionTurn(
                CompanionTurnInput(
                    id = UUID.randomUUID().toString(),
                    threadId = threadId,
                    message = message,
                    useMemory = useMemory,
                    allowNotes = allowNotes,
                    allowWrites = allowWrites,
                    locale = AppI18n.apiLocale,
                    focus = focus,
                ),
            )
            val effective = if (activeSkills.isEmpty()) {
                prepared
            } else {
                prepared.copy(
                    instructions = AiSkillEngine.composeCompanionInstructions(prepared.instructions, activeSkills),
                )
            }
            directClient.runTurn(effective, api) { event ->
                send(event)
                if (event is CompanionStreamEvent.Done && hasWriteEffects(event.turn.tools)) {
                    onWorkspaceMutated()
                }
            }
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            val code = (e as? com.nullptr.evernotes.data.api.ApiException)?.code ?: "companion_failed"
            val msg = AiDirectClient.redactError(e.message ?: AppI18n.t("AI 伴侣不可用，请稍后重试", "AI Companion is unavailable. Please try again later."))
            send(CompanionStreamEvent.Error(code, msg))
        }
    }.flowOn(Dispatchers.IO)

    fun resumeTurn(
        session: Session,
        turnId: String,
        answers: List<CompanionAnswer>?,
        activeSkills: List<AiSkill> = emptyList(),
    ): Flow<CompanionStreamEvent> = channelFlow {
        val api = clientFor(session)
        try {
            val prepared = api.resumeCompanionTurn(turnId, answers)
            val effective = if (activeSkills.isEmpty()) {
                prepared
            } else {
                prepared.copy(
                    instructions = AiSkillEngine.composeCompanionInstructions(prepared.instructions, activeSkills),
                )
            }
            directClient.runTurn(effective, api) { event ->
                send(event)
                if (event is CompanionStreamEvent.Done && hasWriteEffects(event.turn.tools)) {
                    onWorkspaceMutated()
                }
            }
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            val code = (e as? com.nullptr.evernotes.data.api.ApiException)?.code ?: "companion_failed"
            val msg = AiDirectClient.redactError(e.message ?: AppI18n.t("继续任务失败", "Failed to resume task"))
            send(CompanionStreamEvent.Error(code, msg))
        }
    }.flowOn(Dispatchers.IO)

    private fun hasWriteEffects(tools: List<CompanionToolCall>): Boolean =
        tools.any { call ->
            call.status == "done" && call.effects.any { eff ->
                eff.kind != "read" && eff.kind != "listed"
            }
        }
}
