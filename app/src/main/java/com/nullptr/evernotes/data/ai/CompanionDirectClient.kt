package com.nullptr.evernotes.data.ai

import com.nullptr.evernotes.data.api.ApiClient
import com.nullptr.evernotes.data.api.ApiException
import com.nullptr.evernotes.data.api.CompanionAnswer
import com.nullptr.evernotes.data.api.CompanionPreparedTurn
import com.nullptr.evernotes.data.api.CompanionQuestion
import com.nullptr.evernotes.data.api.CompanionTodo
import com.nullptr.evernotes.data.api.CompanionToolCall
import com.nullptr.evernotes.data.api.CompanionToolDefinition
import com.nullptr.evernotes.data.api.CompanionToolExecuteBody
import com.nullptr.evernotes.data.api.CompanionTurn
import com.nullptr.evernotes.data.api.CompanionTurnCheckpointBody
import com.nullptr.evernotes.data.api.CompanionTurnCompleteBody
import com.nullptr.evernotes.data.api.EdgeJson
import com.nullptr.evernotes.data.api.await
import com.nullptr.evernotes.i18n.AppI18n
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.TimeUnit

sealed class CompanionStreamEvent {
    data class Start(val turnId: String) : CompanionStreamEvent()
    data class TextDelta(val text: String) : CompanionStreamEvent()
    data class Process(val text: String) : CompanionStreamEvent()
    data class Tools(
        val tools: List<CompanionToolCall>,
        val todos: List<CompanionTodo>,
        val questions: List<CompanionQuestion>,
    ) : CompanionStreamEvent()

    data object UsedRelay : CompanionStreamEvent()
    data class Done(val turn: CompanionTurn) : CompanionStreamEvent()
    data class Error(val code: String, val message: String) : CompanionStreamEvent()
}

private data class PendingToolCall(
    val callId: String,
    val name: String,
    val arguments: JsonObject,
)

private data class StepStreamResult(
    val text: String,
    val toolCalls: List<PendingToolCall>,
    val inputTokens: Int?,
    val outputTokens: Int?,
    val truncatedByLength: Boolean,
)

/**
 * Multi-step streaming tool-calling client for EdgeEver AI Companion.
 * Ports `companion-direct-stream.ts` (`sealCompanionProcess`, `clipCompanionProcess`,
 * `fitCompanionTurnBody`) across `openai-compatible`, `anthropic`, and `google` providers,
 * with automatic pre-response `IOException` fallback to `/api/v1/ai/provider-relay`.
 */
class CompanionDirectClient(baseHttp: OkHttpClient) {
    private val streamHttp: OkHttpClient = baseHttp.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    suspend fun runTurn(
        prepared: CompanionPreparedTurn,
        apiClient: ApiClient,
        emit: suspend (CompanionStreamEvent) -> Unit,
    ): Unit = withContext(Dispatchers.IO) {
        var response = prepared.turn.response
        var process = prepared.turn.process
        var persistedLen = response.length
        var tools = prepared.turn.tools
        var todos = prepared.turn.todos
        var questions = prepared.turn.questions
        var pauseAsk = false
        var totalInputTokens: Int? = prepared.turn.inputTokens
        var totalOutputTokens: Int? = prepared.turn.outputTokens
        var relayNotified = false

        emit(CompanionStreamEvent.Start(prepared.turn.id))
        if (process.isNotEmpty()) emit(CompanionStreamEvent.Process(process))
        if (tools.isNotEmpty() || todos.isNotEmpty() || questions.isNotEmpty()) {
            emit(CompanionStreamEvent.Tools(tools, todos, questions))
        }

        val conversation = initialProviderMessages(prepared).toMutableList()
        var step = 0
        var finishError: Throwable? = null

        try {
            while (true) {
                currentCoroutineContext().ensureActive()
                step += 1

                val stepResult = streamModelStep(
                    prepared = prepared,
                    providerMessages = conversation,
                    apiClient = apiClient,
                    onUsedRelay = {
                        if (!relayNotified) {
                            relayNotified = true
                            emit(CompanionStreamEvent.UsedRelay)
                        }
                    },
                    onTextDelta = { delta ->
                        val room = COMPANION_RESPONSE_MAX_CHARS - response.length
                        val accepted = clipToCharLimit(delta, room)
                        if (accepted.isNotEmpty()) {
                            response += accepted
                            emit(CompanionStreamEvent.TextDelta(accepted))
                        }
                        if (accepted.length < delta.length) {
                            throw ResponseLimitException()
                        }
                        if (response.length - persistedLen >= 300) {
                            val fitted = fitCheckpointBody(response, process)
                            apiClient.checkpointCompanionTurn(
                                prepared.turn.id,
                                CompanionTurnCheckpointBody(response = fitted.first, process = fitted.second),
                            )
                            persistedLen = response.length
                        }
                    },
                )

                stepResult.inputTokens?.let { totalInputTokens = (totalInputTokens ?: 0) + it }
                stepResult.outputTokens?.let { totalOutputTokens = (totalOutputTokens ?: 0) + it }

                if (stepResult.toolCalls.isEmpty() || step >= prepared.maxSteps) {
                    break
                }

                // Move interim narration into `process` before invoking tools (matching upstream).
                if (response.isNotBlank()) {
                    val sealed = sealCompanionProcess(process, response)
                    process = clipCompanionProcess(sealed.first)
                    response = sealed.second
                    persistedLen = 0
                    emit(CompanionStreamEvent.Process(process))
                }

                val assistantToolMessage = buildAssistantToolCallMessage(
                    provider = prepared.provider,
                    text = stepResult.text,
                    calls = stepResult.toolCalls,
                )
                conversation += assistantToolMessage

                val toolResults = mutableListOf<Pair<PendingToolCall, JsonElement>>()
                for (call in stepResult.toolCalls) {
                    currentCoroutineContext().ensureActive()
                    val pendingCall = CompanionToolCall(
                        id = call.callId,
                        name = call.name,
                        status = "running",
                        effects = emptyList(),
                    )
                    tools = tools + pendingCall
                    emit(CompanionStreamEvent.Tools(tools, todos, questions))

                    val fitted = fitToolExecuteBody(response, process)
                    val execRes = apiClient.executeCompanionTool(
                        prepared.turn.id,
                        CompanionToolExecuteBody(
                            name = call.name,
                            input = call.arguments,
                            callId = call.callId,
                            response = fitted.first,
                            process = fitted.second,
                        ),
                    )
                    tools = execRes.tools
                    todos = execRes.todos
                    questions = execRes.questions
                    if (execRes.pause) pauseAsk = true
                    emit(CompanionStreamEvent.Tools(tools, todos, questions))
                    toolResults += call to execRes.result
                }

                conversation += buildToolResultMessages(prepared.provider, toolResults)

                if (pauseAsk) break
            }

            if (response.isBlank() &&
                tools.none { it.status == "done" } &&
                todos.isEmpty() &&
                questions.isEmpty()
            ) {
                throw ApiException(
                    502,
                    "companion_generation_failed",
                    AppI18n.t("AI 伴侣未返回有效内容。", "AI Companion did not return valid content."),
                )
            }

            val finalStatus = if (pauseAsk) "interrupted" else "completed"
            val fitted = fitCompleteBody(response, process)
            val completedTurn = apiClient.completeCompanionTurn(
                prepared.turn.id,
                CompanionTurnCompleteBody(
                    response = fitted.first,
                    process = fitted.second,
                    status = finalStatus,
                    inputTokens = totalInputTokens,
                    outputTokens = totalOutputTokens,
                ),
            )
            emit(CompanionStreamEvent.Done(completedTurn))
        } catch (c: CancellationException) {
            withContext(NonCancellable) {
                runCatching {
                    val fitted = fitCompleteBody(response, process)
                    apiClient.completeCompanionTurn(
                        prepared.turn.id,
                        CompanionTurnCompleteBody(
                            response = fitted.first,
                            process = fitted.second,
                            status = "interrupted",
                            inputTokens = totalInputTokens,
                            outputTokens = totalOutputTokens,
                        ),
                    )
                }
            }
            throw c
        } catch (t: Throwable) {
            finishError = t
            val finalStatus = "failed"
            val completeAttempt = runCatching {
                val fitted = fitCompleteBody(response, process)
                apiClient.completeCompanionTurn(
                    prepared.turn.id,
                    CompanionTurnCompleteBody(
                        response = fitted.first,
                        process = fitted.second,
                        status = finalStatus,
                        inputTokens = totalInputTokens,
                        outputTokens = totalOutputTokens,
                    ),
                )
            }
            if (finishError is ResponseLimitException && completeAttempt.isSuccess) {
                emit(
                    CompanionStreamEvent.Error(
                        "companion_response_too_long",
                        AppI18n.t(
                            "单轮回复已达到长度上限，已保存当前内容。",
                            "Response reached the single-turn length limit. Current content has been saved.",
                        ),
                    ),
                )
            } else {
                val code = failureCodeFor(finishError)
                val msg = AiDirectClient.redactError(finishError.message ?: AppI18n.t("AI 伴侣请求失败", "AI Companion request failed"))
                emit(CompanionStreamEvent.Error(code, msg))
            }
        }
    }

    private suspend fun streamModelStep(
        prepared: CompanionPreparedTurn,
        providerMessages: List<JsonObject>,
        apiClient: ApiClient,
        onUsedRelay: suspend () -> Unit,
        onTextDelta: suspend (String) -> Unit,
    ): StepStreamResult {
        val spec = buildStepRequest(prepared, providerMessages)
        val response = openResponse(spec, apiClient, onUsedRelay)
        val cancelReg: kotlinx.coroutines.DisposableHandle? =
            currentCoroutineContext()[Job]?.invokeOnCompletion { runCatching { response.close() } }
        try {
            response.use { res ->
                if (res.code in 300..399) {
                    throw ApiException(
                        res.code,
                        "companion_generation_failed",
                        AppI18n.t("模型服务返回了重定向 (HTTP ${res.code})", "Model service returned a redirect (HTTP ${res.code})"),
                    )
                }
                if (!res.isSuccessful) {
                    val raw = runCatching { res.body.string() }.getOrDefault("")
                    throw ApiException(
                        status = res.code,
                        code = failureCodeForStatus(res.code),
                        message = AiDirectClient.redactError(AiDirectClient.extractProviderErrorMessage(raw, res.code)),
                    )
                }

                return when (prepared.provider) {
                    "anthropic" -> parseAnthropicStepStream(res, onTextDelta)
                    "google" -> parseGoogleStepStream(res, onTextDelta)
                    else -> parseOpenAiStepStream(res, onTextDelta)
                }
            }
        } finally {
            cancelReg?.dispose()
        }
    }

    private suspend fun openResponse(
        spec: ProviderRequestSpec,
        apiClient: ApiClient,
        onUsedRelay: suspend () -> Unit,
    ): Response {
        val parsedUrl = spec.url.toHttpUrlOrNull()
            ?: throw ApiException(502, "companion_generation_failed", AppI18n.t("无效的 AI 服务地址", "Invalid AI service URL"))
        val directReq = Request.Builder()
            .url(parsedUrl)
            .post(spec.body.toRequestBody(JSON_MEDIA_TYPE))
            .apply { spec.headers.forEach { (k, v) -> header(k, v) } }
            .build()
        return try {
            streamHttp.newCall(directReq).await()
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            onUsedRelay()
            streamHttp.newCall(apiClient.buildProviderRelayRequest(spec.url, spec.headers, spec.body)).await()
        }
    }

    private suspend fun parseOpenAiStepStream(
        res: Response,
        onTextDelta: suspend (String) -> Unit,
    ): StepStreamResult {
        val stepText = StringBuilder()
        var inputTokens: Int? = null
        var outputTokens: Int? = null
        var finishReason: String? = null
        val toolBuilders = linkedMapOf<Int, MutableToolBuilder>()

        val contentType = res.header("Content-Type").orEmpty().lowercase()
        if (contentType.contains("application/json") && !contentType.contains("event-stream")) {
            val raw = res.body.string()
            val obj = runCatching { EdgeJson.parseToJsonElement(raw).jsonObject }.getOrNull()
            if (obj != null) {
                val choice = (obj["choices"] as? JsonArray)?.firstOrNull() as? JsonObject
                val msg = choice?.get("message") as? JsonObject
                finishReason = choice?.get("finish_reason")?.jsonPrimitive?.contentOrNull
                msg?.get("content")?.jsonPrimitive?.contentOrNull?.let { t ->
                    if (t.isNotEmpty()) {
                        stepText.append(t)
                        onTextDelta(t)
                    }
                }
                (msg?.get("tool_calls") as? JsonArray)?.forEachIndexed { idx, tc ->
                    val tcObj = tc as? JsonObject ?: return@forEachIndexed
                    val fn = tcObj["function"] as? JsonObject
                    val builder = toolBuilders.getOrPut(idx) { MutableToolBuilder() }
                    tcObj["id"]?.jsonPrimitive?.contentOrNull?.let { builder.id = it }
                    fn?.get("name")?.jsonPrimitive?.contentOrNull?.let { builder.name = it }
                    fn?.get("arguments")?.jsonPrimitive?.contentOrNull?.let { builder.args.append(it) }
                }
            }
        } else {
            val source = res.body.source()
            while (true) {
                currentCoroutineContext().ensureActive()
                val line = source.readUtf8Line() ?: break
                if (!line.startsWith("data:")) continue
                val payload = line.removePrefix("data:").trim()
                if (payload.isEmpty() || payload == "[DONE]") continue
                val obj = runCatching { EdgeJson.parseToJsonElement(payload).jsonObject }.getOrNull() ?: continue
                val err = obj["error"] as? JsonObject
                if (err != null) {
                    throw ApiException(
                        502,
                        "companion_generation_failed",
                        err["message"]?.jsonPrimitive?.contentOrNull ?: AppI18n.t("模型返回错误", "Model returned an error"),
                    )
                }
                val usage = obj["usage"] as? JsonObject
                usage?.get("prompt_tokens")?.jsonPrimitive?.intOrNull?.let { inputTokens = it }
                usage?.get("completion_tokens")?.jsonPrimitive?.intOrNull?.let { outputTokens = it }

                val choice = (obj["choices"] as? JsonArray)?.firstOrNull() as? JsonObject ?: continue
                choice["finish_reason"]?.jsonPrimitive?.contentOrNull?.let { finishReason = it }
                val delta = choice["delta"] as? JsonObject ?: continue
                delta["content"]?.jsonPrimitive?.contentOrNull?.let { chunk ->
                    if (chunk.isNotEmpty()) {
                        stepText.append(chunk)
                        onTextDelta(chunk)
                    }
                }
                val tcs = delta["tool_calls"] as? JsonArray
                if (tcs != null) {
                    for ((fallbackIdx, tcEl) in tcs.withIndex()) {
                        val tcObj = tcEl as? JsonObject ?: continue
                        val idx = tcObj["index"]?.jsonPrimitive?.intOrNull ?: fallbackIdx
                        val builder = toolBuilders.getOrPut(idx) { MutableToolBuilder() }
                        tcObj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() }?.let { builder.id = it }
                        val fn = tcObj["function"] as? JsonObject
                        fn?.get("name")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() }?.let { builder.name = it }
                        fn?.get("arguments")?.jsonPrimitive?.contentOrNull?.let { builder.args.append(it) }
                    }
                }
            }
        }

        val calls = toolBuilders.entries.sortedBy { it.key }.mapNotNull { (_, b) ->
            val name = b.name.trim()
            if (name.isEmpty()) return@mapNotNull null
            val callId = b.id.ifEmpty { "call_${UUID.randomUUID().toString().replace("-", "").take(16)}" }
            val argsObj = parseToolArguments(b.args.toString())
            PendingToolCall(callId = callId, name = name, arguments = argsObj)
        }
        return StepStreamResult(
            text = stepText.toString(),
            toolCalls = calls,
            inputTokens = inputTokens,
            outputTokens = outputTokens,
            truncatedByLength = AiDirectClient.isTruncatedFinishReason(finishReason),
        )
    }

    private suspend fun parseAnthropicStepStream(
        res: Response,
        onTextDelta: suspend (String) -> Unit,
    ): StepStreamResult {
        val stepText = StringBuilder()
        var inputTokens: Int? = null
        var outputTokens: Int? = null
        var stopReason: String? = null
        val toolBuilders = linkedMapOf<Int, MutableToolBuilder>()

        val source = res.body.source()
        while (true) {
            currentCoroutineContext().ensureActive()
            val line = source.readUtf8Line() ?: break
            if (!line.startsWith("data:")) continue
            val payload = line.removePrefix("data:").trim()
            if (payload.isEmpty() || payload == "[DONE]") continue
            val obj = runCatching { EdgeJson.parseToJsonElement(payload).jsonObject }.getOrNull() ?: continue
            val eventType = obj["type"]?.jsonPrimitive?.contentOrNull.orEmpty()

            when (eventType) {
                "error" -> {
                    val err = obj["error"] as? JsonObject
                    throw ApiException(
                        502,
                        "companion_generation_failed",
                        err?.get("message")?.jsonPrimitive?.contentOrNull ?: AppI18n.t("Anthropic 返回错误", "Anthropic returned an error"),
                    )
                }
                "message_start" -> {
                    val usage = (obj["message"] as? JsonObject)?.get("usage") as? JsonObject
                    usage?.get("input_tokens")?.jsonPrimitive?.intOrNull?.let { inputTokens = it }
                }
                "content_block_start" -> {
                    val idx = obj["index"]?.jsonPrimitive?.intOrNull ?: 0
                    val block = obj["content_block"] as? JsonObject
                    if (block?.get("type")?.jsonPrimitive?.contentOrNull == "tool_use") {
                        val b = toolBuilders.getOrPut(idx) { MutableToolBuilder() }
                        block["id"]?.jsonPrimitive?.contentOrNull?.let { b.id = it }
                        block["name"]?.jsonPrimitive?.contentOrNull?.let { b.name = it }
                        (block["input"] as? JsonObject)?.let { pre ->
                            if (pre.isNotEmpty() && b.args.isEmpty()) b.args.append(pre.toString())
                        }
                    }
                }
                "content_block_delta" -> {
                    val idx = obj["index"]?.jsonPrimitive?.intOrNull ?: 0
                    val delta = obj["delta"] as? JsonObject ?: continue
                    when (delta["type"]?.jsonPrimitive?.contentOrNull) {
                        "text_delta" -> {
                            val t = delta["text"]?.jsonPrimitive?.contentOrNull.orEmpty()
                            if (t.isNotEmpty()) {
                                stepText.append(t)
                                onTextDelta(t)
                            }
                        }
                        "input_json_delta" -> {
                            val partial = delta["partial_json"]?.jsonPrimitive?.contentOrNull.orEmpty()
                            if (partial.isNotEmpty()) {
                                toolBuilders.getOrPut(idx) { MutableToolBuilder() }.args.append(partial)
                            }
                        }
                    }
                }
                "message_delta" -> {
                    val delta = obj["delta"] as? JsonObject
                    delta?.get("stop_reason")?.jsonPrimitive?.contentOrNull?.let { stopReason = it }
                    val usage = obj["usage"] as? JsonObject
                    usage?.get("output_tokens")?.jsonPrimitive?.intOrNull?.let { outputTokens = it }
                }
            }
        }

        val calls = toolBuilders.entries.sortedBy { it.key }.mapNotNull { (_, b) ->
            val name = b.name.trim()
            if (name.isEmpty()) return@mapNotNull null
            val callId = b.id.ifEmpty { "toolu_${UUID.randomUUID().toString().replace("-", "").take(16)}" }
            PendingToolCall(callId = callId, name = name, arguments = parseToolArguments(b.args.toString()))
        }
        return StepStreamResult(
            text = stepText.toString(),
            toolCalls = calls,
            inputTokens = inputTokens,
            outputTokens = outputTokens,
            truncatedByLength = AiDirectClient.isTruncatedFinishReason(stopReason),
        )
    }

    private suspend fun parseGoogleStepStream(
        res: Response,
        onTextDelta: suspend (String) -> Unit,
    ): StepStreamResult {
        val stepText = StringBuilder()
        var inputTokens: Int? = null
        var outputTokens: Int? = null
        var finishReason: String? = null
        val toolCalls = mutableListOf<PendingToolCall>()

        val source = res.body.source()
        while (true) {
            currentCoroutineContext().ensureActive()
            val line = source.readUtf8Line() ?: break
            if (!line.startsWith("data:")) continue
            val payload = line.removePrefix("data:").trim()
            if (payload.isEmpty() || payload == "[DONE]") continue
            val obj = runCatching { EdgeJson.parseToJsonElement(payload).jsonObject }.getOrNull() ?: continue
            val err = obj["error"] as? JsonObject
            if (err != null) {
                throw ApiException(
                    502,
                    "companion_generation_failed",
                    err["message"]?.jsonPrimitive?.contentOrNull ?: AppI18n.t("Gemini 返回错误", "Gemini returned an error"),
                )
            }
            val usage = obj["usageMetadata"] as? JsonObject
            usage?.get("promptTokenCount")?.jsonPrimitive?.intOrNull?.let { inputTokens = it }
            usage?.get("candidatesTokenCount")?.jsonPrimitive?.intOrNull?.let { outputTokens = it }

            val candidate = (obj["candidates"] as? JsonArray)?.firstOrNull() as? JsonObject ?: continue
            candidate["finishReason"]?.jsonPrimitive?.contentOrNull?.let { finishReason = it }
            val parts = ((candidate["content"] as? JsonObject)?.get("parts") as? JsonArray).orEmpty()
            for (partEl in parts) {
                val part = partEl as? JsonObject ?: continue
                part["text"]?.jsonPrimitive?.contentOrNull?.let { t ->
                    if (t.isNotEmpty()) {
                        stepText.append(t)
                        onTextDelta(t)
                    }
                }
                val fc = part["functionCall"] as? JsonObject
                if (fc != null) {
                    val name = fc["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    if (name.isNotEmpty()) {
                        val args = (fc["args"] as? JsonObject) ?: JsonObject(emptyMap())
                        toolCalls += PendingToolCall(
                            callId = "gc_${UUID.randomUUID().toString().replace("-", "").take(12)}",
                            name = name,
                            arguments = args,
                        )
                    }
                }
            }
        }

        return StepStreamResult(
            text = stepText.toString(),
            toolCalls = toolCalls,
            inputTokens = inputTokens,
            outputTokens = outputTokens,
            truncatedByLength = AiDirectClient.isTruncatedFinishReason(finishReason),
        )
    }

    private class MutableToolBuilder {
        var id: String = ""
        var name: String = ""
        val args = StringBuilder()
    }

    private class ResponseLimitException : Exception("Response limit exceeded.")

    companion object {
        const val COMPANION_RESPONSE_MAX_CHARS = 16_000
        const val COMPANION_PROCESS_MAX_CHARS = 32_000
        const val COMPANION_MAX_REQUEST_BYTES = 128 * 1024 - 1024
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun buildStepRequest(
            prepared: CompanionPreparedTurn,
            providerMessages: List<JsonObject>,
        ): ProviderRequestSpec {
            val base = prepared.baseUrl.trim().trimEnd('/')
            return when (prepared.provider) {
                "anthropic" -> {
                    val body = buildJsonObject {
                        put("model", prepared.modelId)
                        put("max_tokens", prepared.maxOutputTokens)
                        put("stream", true)
                        put("system", prepared.instructions)
                        putJsonArray("messages") { providerMessages.forEach(::add) }
                        if (prepared.tools.isNotEmpty()) {
                            putJsonArray("tools") {
                                for (t in prepared.tools) {
                                    addJsonObject {
                                        put("name", t.name)
                                        put("description", t.description)
                                        put("input_schema", t.inputSchema)
                                    }
                                }
                            }
                        }
                    }.toString()
                    ProviderRequestSpec(
                        url = "$base/messages",
                        headers = mapOf(
                            "content-type" to "application/json",
                            "accept" to "text/event-stream",
                            "x-api-key" to prepared.apiKey,
                            "anthropic-version" to "2023-06-01",
                        ),
                        body = body,
                    )
                }

                "google" -> {
                    val bare = prepared.modelId.removePrefix("models/")
                    val encodedModel = encodePathSeg(bare)
                    val body = buildJsonObject {
                        putJsonObject("system_instruction") {
                            putJsonArray("parts") { addJsonObject { put("text", prepared.instructions) } }
                        }
                        putJsonArray("contents") { providerMessages.forEach(::add) }
                        if (prepared.tools.isNotEmpty()) {
                            putJsonArray("tools") {
                                addJsonObject {
                                    putJsonArray("functionDeclarations") {
                                        for (t in prepared.tools) {
                                            addJsonObject {
                                                put("name", t.name)
                                                put("description", t.description)
                                                put("parameters", sanitizeGoogleSchema(t.inputSchema))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        putJsonObject("generationConfig") {
                            put("maxOutputTokens", prepared.maxOutputTokens)
                        }
                    }.toString()
                    ProviderRequestSpec(
                        url = "$base/models/$encodedModel:streamGenerateContent?alt=sse",
                        headers = mapOf(
                            "content-type" to "application/json",
                            "accept" to "text/event-stream",
                            "x-goog-api-key" to prepared.apiKey,
                        ),
                        body = body,
                    )
                }

                else -> {
                    val body = buildJsonObject {
                        put("model", prepared.modelId)
                        put("stream", true)
                        put("max_tokens", prepared.maxOutputTokens)
                        putJsonArray("messages") {
                            addJsonObject {
                                put("role", "system")
                                put("content", prepared.instructions)
                            }
                            providerMessages.forEach(::add)
                        }
                        if (prepared.tools.isNotEmpty()) {
                            putJsonArray("tools") {
                                for (t in prepared.tools) {
                                    addJsonObject {
                                        put("type", "function")
                                        putJsonObject("function") {
                                            put("name", t.name)
                                            put("description", t.description)
                                            put("parameters", t.inputSchema)
                                        }
                                    }
                                }
                            }
                        }
                    }.toString()
                    ProviderRequestSpec(
                        url = "$base/chat/completions",
                        headers = mapOf(
                            "content-type" to "application/json",
                            "accept" to "text/event-stream",
                            "authorization" to "Bearer ${prepared.apiKey}",
                        ),
                        body = body,
                    )
                }
            }
        }

        fun initialProviderMessages(prepared: CompanionPreparedTurn): List<JsonObject> =
            prepared.messages.map { msg ->
                when (prepared.provider) {
                    "google" -> {
                        val googleRole = if (msg.role == "assistant") "model" else "user"
                        val parts = convertPartsForGoogle(msg.content)
                        buildJsonObject {
                            put("role", googleRole)
                            put("parts", parts)
                        }
                    }
                    "anthropic" -> buildJsonObject {
                        put("role", msg.role)
                        put("content", convertContentForAnthropic(msg.content))
                    }
                    else -> buildJsonObject {
                        put("role", msg.role)
                        put("content", convertContentForOpenAi(msg.content))
                    }
                }
            }

        private fun convertContentForOpenAi(content: JsonElement): JsonElement {
            if (content !is JsonArray) return content
            return buildJsonArray {
                for (item in content) {
                    val obj = item as? JsonObject ?: continue
                    when (obj["type"]?.jsonPrimitive?.contentOrNull) {
                        "text" -> addJsonObject {
                            put("type", "text")
                            put("text", obj["text"]?.jsonPrimitive?.contentOrNull.orEmpty())
                        }
                        "image" -> {
                            val data = obj["image"]?.jsonPrimitive?.contentOrNull.orEmpty()
                            val mime = obj["mediaType"]?.jsonPrimitive?.contentOrNull ?: "image/png"
                            addJsonObject {
                                put("type", "image_url")
                                putJsonObject("image_url") {
                                    put("url", if (data.startsWith("data:") || data.startsWith("http")) data else "data:$mime;base64,$data")
                                }
                            }
                        }
                        "file" -> addJsonObject {
                            put("type", "file")
                            putJsonObject("file") {
                                obj["filename"]?.jsonPrimitive?.contentOrNull?.let { put("filename", it) }
                                val mime = obj["mediaType"]?.jsonPrimitive?.contentOrNull ?: "application/octet-stream"
                                val data = obj["data"]?.jsonPrimitive?.contentOrNull.orEmpty()
                                put("file_data", if (data.startsWith("data:")) data else "data:$mime;base64,$data")
                            }
                        }
                    }
                }
            }
        }

        private fun convertContentForAnthropic(content: JsonElement): JsonElement {
            if (content !is JsonArray) return content
            return buildJsonArray {
                for (item in content) {
                    val obj = item as? JsonObject ?: continue
                    when (obj["type"]?.jsonPrimitive?.contentOrNull) {
                        "text" -> addJsonObject {
                            put("type", "text")
                            put("text", obj["text"]?.jsonPrimitive?.contentOrNull.orEmpty())
                        }
                        "image" -> addJsonObject {
                            put("type", "image")
                            putJsonObject("source") {
                                put("type", "base64")
                                put("media_type", obj["mediaType"]?.jsonPrimitive?.contentOrNull ?: "image/png")
                                put("data", obj["image"]?.jsonPrimitive?.contentOrNull.orEmpty())
                            }
                        }
                        "file" -> addJsonObject {
                            put("type", "document")
                            putJsonObject("source") {
                                put("type", "base64")
                                put("media_type", obj["mediaType"]?.jsonPrimitive?.contentOrNull ?: "application/pdf")
                                put("data", obj["data"]?.jsonPrimitive?.contentOrNull.orEmpty())
                            }
                        }
                    }
                }
            }
        }

        private fun convertPartsForGoogle(content: JsonElement): JsonArray {
            if (content is JsonPrimitive) {
                return buildJsonArray { addJsonObject { put("text", content.content) } }
            }
            if (content !is JsonArray) return JsonArray(emptyList())
            return buildJsonArray {
                for (item in content) {
                    val obj = item as? JsonObject ?: continue
                    when (obj["type"]?.jsonPrimitive?.contentOrNull) {
                        "text" -> addJsonObject { put("text", obj["text"]?.jsonPrimitive?.contentOrNull.orEmpty()) }
                        "image" -> addJsonObject {
                            putJsonObject("inline_data") {
                                put("mime_type", obj["mediaType"]?.jsonPrimitive?.contentOrNull ?: "image/png")
                                put("data", obj["image"]?.jsonPrimitive?.contentOrNull.orEmpty())
                            }
                        }
                        "file" -> addJsonObject {
                            putJsonObject("inline_data") {
                                put("mime_type", obj["mediaType"]?.jsonPrimitive?.contentOrNull ?: "application/pdf")
                                put("data", obj["data"]?.jsonPrimitive?.contentOrNull.orEmpty())
                            }
                        }
                    }
                }
            }
        }

        private fun buildAssistantToolCallMessage(
            provider: String,
            text: String,
            calls: List<PendingToolCall>,
        ): JsonObject = when (provider) {
            "anthropic" -> buildJsonObject {
                put("role", "assistant")
                putJsonArray("content") {
                    if (text.isNotEmpty()) {
                        addJsonObject {
                            put("type", "text")
                            put("text", text)
                        }
                    }
                    for (call in calls) {
                        addJsonObject {
                            put("type", "tool_use")
                            put("id", call.callId)
                            put("name", call.name)
                            put("input", call.arguments)
                        }
                    }
                }
            }
            "google" -> buildJsonObject {
                put("role", "model")
                putJsonArray("parts") {
                    if (text.isNotEmpty()) addJsonObject { put("text", text) }
                    for (call in calls) {
                        addJsonObject {
                            putJsonObject("functionCall") {
                                put("name", call.name)
                                put("args", call.arguments)
                            }
                        }
                    }
                }
            }
            else -> buildJsonObject {
                put("role", "assistant")
                if (text.isNotEmpty()) put("content", text) else put("content", JsonNull)
                putJsonArray("tool_calls") {
                    for (call in calls) {
                        addJsonObject {
                            put("id", call.callId)
                            put("type", "function")
                            putJsonObject("function") {
                                put("name", call.name)
                                put("arguments", call.arguments.toString())
                            }
                        }
                    }
                }
            }
        }

        private fun buildToolResultMessages(
            provider: String,
            results: List<Pair<PendingToolCall, JsonElement>>,
        ): List<JsonObject> = when (provider) {
            "anthropic" -> listOf(
                buildJsonObject {
                    put("role", "user")
                    putJsonArray("content") {
                        for ((call, result) in results) {
                            addJsonObject {
                                put("type", "tool_result")
                                put("tool_use_id", call.callId)
                                put("content", result.toString())
                            }
                        }
                    }
                },
            )
            "google" -> listOf(
                buildJsonObject {
                    put("role", "user")
                    putJsonArray("parts") {
                        for ((call, result) in results) {
                            addJsonObject {
                                putJsonObject("functionResponse") {
                                    put("name", call.name)
                                    putJsonObject("response") {
                                        put("result", result)
                                    }
                                }
                            }
                        }
                    }
                },
            )
            else -> results.map { (call, result) ->
                buildJsonObject {
                    put("role", "tool")
                    put("tool_call_id", call.callId)
                    put("content", result.toString())
                }
            }
        }

        /** Strips JSON Schema meta keys rejected by Gemini's OpenAPI-subset `functionDeclarations`. */
        fun sanitizeGoogleSchema(element: JsonElement): JsonElement = when (element) {
            is JsonObject -> buildJsonObject {
                element.forEach { (k, v) ->
                    if (k != "\$schema" && k != "additionalProperties" && k != "propertyNames") {
                        put(k, sanitizeGoogleSchema(v))
                    }
                }
            }
            is JsonArray -> buildJsonArray { element.forEach { add(sanitizeGoogleSchema(it)) } }
            else -> element
        }

        private fun parseToolArguments(raw: String): JsonObject {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return JsonObject(emptyMap())
            return runCatching { EdgeJson.parseToJsonElement(trimmed) as? JsonObject }.getOrNull()
                ?: JsonObject(emptyMap())
        }

        private fun encodePathSeg(segment: String): String {
            if (segment.all { it.isLetterOrDigit() || it == '.' || it == '_' || it == '-' || it == '~' }) {
                return segment
            }
            return URLEncoder.encode(segment, "UTF-8").replace("+", "%20")
        }

        fun sealCompanionProcess(process: String, response: String): Pair<String, String> =
            listOf(process.trim(), response.trim()).filter { it.isNotEmpty() }.joinToString("\n\n") to ""

        fun clipCompanionProcess(process: String): String {
            if (process.length <= COMPANION_PROCESS_MAX_CHARS) return process
            val marker = "…\n\n"
            var start = process.length - (COMPANION_PROCESS_MAX_CHARS - marker.length)
            if (start < process.length && Character.isLowSurrogate(process[start])) start += 1
            return marker + process.substring(start.coerceIn(0, process.length))
        }

        fun clipToCharLimit(text: String, limit: Int): String {
            if (limit <= 0) return ""
            if (text.length <= limit) return text
            var end = limit
            if (end > 0 && Character.isHighSurrogate(text[end - 1])) end -= 1
            return text.substring(0, end)
        }

        fun fitCompanionStrings(
            response: String,
            process: String,
            maxBytes: Int = COMPANION_MAX_REQUEST_BYTES,
        ): Pair<String, String> {
            var nextResp = clipToCharLimit(response, COMPANION_RESPONSE_MAX_CHARS)
            var nextProc = clipCompanionProcess(process)

            fun jsonByteLen(r: String, p: String): Int {
                val payload = """{"response":${EdgeJson.encodeToString(JsonPrimitive(r))},"process":${EdgeJson.encodeToString(JsonPrimitive(p))}}"""
                return payload.toByteArray(StandardCharsets.UTF_8).size + 256
            }

            if (jsonByteLen(nextResp, nextProc) <= maxBytes) return nextResp to nextProc

            if (nextProc.isNotEmpty()) {
                val marker = "…\n\n"
                val src = nextProc.removePrefix(marker)
                fun withTail(count: Int): String {
                    if (count <= 0) return ""
                    if (count >= src.length && nextProc == src) return src
                    var start = src.length - count
                    if (start < src.length && Character.isLowSurrogate(src[start])) start += 1
                    return marker + src.substring(start.coerceIn(0, src.length))
                }
                var low = 0
                var high = src.length
                while (low < high) {
                    val mid = (low + high + 1) / 2
                    if (jsonByteLen(nextResp, withTail(mid)) <= maxBytes) low = mid else high = mid - 1
                }
                nextProc = withTail(low)
                if (jsonByteLen(nextResp, nextProc) <= maxBytes) return nextResp to nextProc
            }

            var low = 0
            var high = nextResp.length
            while (low < high) {
                val mid = (low + high + 1) / 2
                if (jsonByteLen(clipToCharLimit(nextResp, mid), nextProc) <= maxBytes) low = mid else high = mid - 1
            }
            nextResp = clipToCharLimit(nextResp, low)
            return nextResp to nextProc
        }

        private fun fitCheckpointBody(response: String, process: String): Pair<String, String> =
            fitCompanionStrings(response, process)

        private fun fitToolExecuteBody(response: String, process: String): Pair<String, String> =
            fitCompanionStrings(response, process, COMPANION_MAX_REQUEST_BYTES - 8192)

        private fun fitCompleteBody(response: String, process: String): Pair<String, String> =
            fitCompanionStrings(response, process)

        private fun failureCodeForStatus(status: Int): String = when (status) {
            401, 403 -> "ai_credentials_rejected"
            402 -> "ai_provider_payment_required"
            429 -> "ai_provider_rate_limited"
            400 -> "ai_provider_request_rejected"
            else -> "companion_generation_failed"
        }

        private fun failureCodeFor(t: Throwable?): String = when (t) {
            is ResponseLimitException -> "companion_response_too_long"
            is ApiException -> t.code ?: failureCodeForStatus(t.status)
            else -> "companion_generation_failed"
        }
    }
}
