package com.nullptr.evernotes.data.ai

import com.nullptr.evernotes.data.api.AiCapabilityReportBody
import com.nullptr.evernotes.data.api.AiGenerateBody
import com.nullptr.evernotes.data.api.AiPreparedGeneration
import com.nullptr.evernotes.data.api.AiPromptTemplate
import com.nullptr.evernotes.data.api.AiSegmentationRequest
import com.nullptr.evernotes.data.api.AiSettingsResponse
import com.nullptr.evernotes.data.api.AiTagSuggestion
import com.nullptr.evernotes.data.api.AiTagSuggestionsBody
import com.nullptr.evernotes.data.api.ApiClient
import com.nullptr.evernotes.data.session.Session
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import okhttp3.OkHttpClient

/** Coordinates server prepare calls with direct mobile LLM streaming + relay fallback. */
class AiService(
    baseHttp: OkHttpClient,
    private val clientFor: (Session) -> ApiClient,
) {
    private val directClient = AiDirectClient(baseHttp)

    suspend fun loadSettings(session: Session): AiSettingsResponse =
        clientFor(session).getAiSettings()

    suspend fun switchDefaultModel(session: Session, modelConfigId: String): AiSettingsResponse =
        clientFor(session).updateDefaultAiModel(modelConfigId)

    suspend fun loadPrompts(session: Session, locale: String = "zh-CN"): List<AiPromptTemplate> =
        clientFor(session).listAiPrompts(locale)

    fun streamGenerate(
        session: Session,
        input: AiGenerateBody,
        activeSkill: AiSkill? = null,
    ): Flow<AiStreamEvent> = channelFlow {
        val api = clientFor(session)
        var relayNotified = false
        fun withSkill(p: AiPreparedGeneration): AiPreparedGeneration =
            if (activeSkill == null) p else p.copy(system = AiSkillEngine.composeNoteAiSystem(p.system, activeSkill))
        try {
            val firstInput = input.sanitized().copy(
                segmentation = AiSegmentationRequest(depth = 0),
                segment = null,
                continuation = null,
            )
            val prepared = withSkill(api.prepareAiGeneration(firstInput))

            AiLongGeneration.run(
                input = input.sanitized(),
                first = prepared,
                prepare = { next -> withSkill(api.prepareAiGeneration(next.sanitized())) },
                stream = { req, emit ->
                    directClient.streamPrepared(
                        prepared = req,
                        apiClient = api,
                        emit = emit,
                        onOutputLimit = { failedReq, accepted ->
                            val target = failedReq.capabilityTarget ?: return@streamPrepared
                            api.reportAiModelCapabilities(
                                target = target,
                                report = AiCapabilityReportBody(
                                    provider = failedReq.provider,
                                    modelId = failedReq.modelId,
                                    baseUrl = failedReq.baseUrl,
                                    configVersion = target.configVersion,
                                    maxOutputTokens = accepted,
                                    source = "provider-error",
                                ),
                            )
                        },
                        onUsedRelay = {
                            if (!relayNotified) {
                                relayNotified = true
                                emit(AiStreamEvent.UsedRelay)
                            }
                        },
                    )
                },
                emit = { event -> send(event) },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val msg = AiDirectClient.redactError(e.message ?: "AI 生成失败")
            val code = (e as? com.nullptr.evernotes.data.api.ApiException)?.code ?: "ai_generation_failed"
            send(AiStreamEvent.Error(code, msg))
        }
    }.flowOn(Dispatchers.IO)

    suspend fun suggestTags(session: Session, input: AiTagSuggestionsBody): List<AiTagSuggestion> {
        val api = clientFor(session)
        val prepared = api.prepareAiTagSuggestions(input.sanitized())
        return directClient.requestTagSuggestions(prepared, api)
    }
}
