package com.nullptr.evernotes.data.ai

import com.nullptr.evernotes.data.api.AiGenerationResultBoundary
import com.nullptr.evernotes.data.api.AiPreparedGeneration
import com.nullptr.evernotes.data.api.AiPreparedTagSuggestions
import com.nullptr.evernotes.data.api.AiTagSuggestion
import com.nullptr.evernotes.data.api.ApiClient
import com.nullptr.evernotes.data.api.ApiException
import com.nullptr.evernotes.data.api.EdgeJson
import com.nullptr.evernotes.data.api.await
import com.nullptr.evernotes.i18n.AppI18n
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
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
import java.util.concurrent.TimeUnit

data class ProviderRequestSpec(
    val url: String,
    val headers: Map<String, String>,
    val body: String,
)

data class AiStreamDelta(
    val text: String = "",
    val finishReason: String? = null,
    val inputTokens: Int? = null,
    val outputTokens: Int? = null,
)

sealed class StreamEnd {
    data object Interrupted : StreamEnd()
    data class Finished(val truncated: Boolean) : StreamEnd()
}

/**
 * Executes prepared LLM generation & tag-suggestion calls directly from the mobile device,
 * automatically falling back to EdgeEver's `/api/v1/ai/provider-relay` only when the initial
 * direct connection fails before an HTTP response is received.
 */
class AiDirectClient(baseHttp: OkHttpClient) {
    private val streamHttp: OkHttpClient = baseHttp.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    suspend fun streamPrepared(
        prepared: AiPreparedGeneration,
        apiClient: ApiClient,
        emit: suspend (AiStreamEvent) -> Unit,
        onOutputLimit: (suspend (AiPreparedGeneration, Int) -> Unit)? = null,
        onUsedRelay: (suspend () -> Unit)? = null,
        retried: Boolean = false,
    ): Unit = withContext(Dispatchers.IO) {
        val spec = buildProviderRequest(prepared)
        val response = openResponse(spec, apiClient, onUsedRelay)
        val cancelRegistration: kotlinx.coroutines.DisposableHandle? =
            currentCoroutineContext()[Job]?.invokeOnCompletion { runCatching { response.close() } }
        try {
            response.use { res ->
                if (res.code in 300..399) {
                    throw ApiException(
                        status = res.code,
                        code = "ai_generation_failed",
                        message = AppI18n.t(
                            "模型服务返回了重定向 (HTTP ${res.code})，请将服务地址设为最终直连地址。",
                            "The model service returned a redirect (HTTP ${res.code}). Please set the service URL to the final direct endpoint.",
                        ),
                    )
                }
                if (!res.isSuccessful) {
                    val raw = runCatching { res.body.string() }.getOrDefault("")
                    if (res.code == 400 && !retried) {
                        val accepted = parseOutputLimitFromError(raw)
                        if (accepted != null && (prepared.maxOutputTokens == null || accepted < prepared.maxOutputTokens)) {
                            onOutputLimit?.invoke(prepared, accepted)
                            streamPrepared(
                                prepared = prepared.copy(maxOutputTokens = accepted),
                                apiClient = apiClient,
                                emit = emit,
                                onOutputLimit = onOutputLimit,
                                onUsedRelay = onUsedRelay,
                                retried = true,
                            )
                            return@withContext
                        }
                    }
                    throw ApiException(
                        status = res.code,
                        code = "ai_generation_failed",
                        message = redactError(extractProviderErrorMessage(raw, res.code)),
                    )
                }

                emit(AiStreamEvent.Start)
                val normalizer = AiStreamNormalizer(prepared.resultBoundary)
                var hasContent = false
                var finishReason: String? = null
                var inputTokens: Int? = null
                var outputTokens: Int? = null

                val contentType = res.header("Content-Type").orEmpty().lowercase()
                if (contentType.contains("application/json") && !contentType.contains("event-stream")) {
                    val raw = res.body.string()
                    val json = runCatching { EdgeJson.parseToJsonElement(raw).jsonObject }.getOrNull()
                    if (json != null) {
                        val delta = extractDelta(prepared.provider, json)
                        delta.finishReason?.let { finishReason = it }
                        delta.inputTokens?.let { inputTokens = it }
                        delta.outputTokens?.let { outputTokens = it }
                        val chunk = normalizer.push(delta.text)
                        if (chunk.isNotEmpty()) {
                            if (chunk.isNotBlank()) hasContent = true
                            emit(AiStreamEvent.TextDelta(chunk))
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
                        val json = runCatching { EdgeJson.parseToJsonElement(payload).jsonObject }.getOrNull() ?: continue
                        val streamError = json["error"] as? JsonObject
                        if (streamError != null) {
                            val msg = streamError["message"]?.jsonPrimitive?.contentOrNull
                                ?: AppI18n.t("模型服务返回错误。", "The model service returned an error.")
                            emit(AiStreamEvent.Error("ai_generation_failed", redactError(msg)))
                            return@withContext
                        }
                        val delta = extractDelta(prepared.provider, json)
                        delta.finishReason?.let { finishReason = it }
                        delta.inputTokens?.let { inputTokens = it }
                        delta.outputTokens?.let { outputTokens = it }
                        val chunk = normalizer.push(delta.text)
                        if (chunk.isNotEmpty()) {
                            if (chunk.isNotBlank()) hasContent = true
                            emit(AiStreamEvent.TextDelta(chunk))
                        }
                    }
                }

                val trailing = normalizer.finish()
                if (trailing.isNotEmpty()) {
                    if (trailing.isNotBlank()) hasContent = true
                    emit(AiStreamEvent.TextDelta(trailing))
                }

                if (!hasContent) {
                    emit(
                        AiStreamEvent.Error(
                            "ai_generation_failed",
                            AppI18n.t("AI 未返回有效内容。", "AI did not return valid content."),
                        ),
                    )
                    return@withContext
                }

                when (val end = streamEnd(finishReason, normalizer)) {
                    is StreamEnd.Interrupted -> emit(
                        AiStreamEvent.Error(
                            "ai_stream_interrupted",
                            AppI18n.t("连接在 AI 完成生成前中断。", "Connection interrupted before AI finished generating."),
                        ),
                    )
                    is StreamEnd.Finished -> emit(
                        AiStreamEvent.Finish(
                            finishReason = finishReason,
                            truncated = end.truncated,
                            inputTokens = inputTokens,
                            outputTokens = outputTokens,
                        ),
                    )
                }
            }
        } finally {
            cancelRegistration?.dispose()
        }
    }

    suspend fun requestTagSuggestions(
        prepared: AiPreparedTagSuggestions,
        apiClient: ApiClient,
    ): List<AiTagSuggestion> = withContext(Dispatchers.IO) {
        val asGeneration = AiPreparedGeneration(
            provider = prepared.provider,
            baseUrl = prepared.baseUrl,
            apiKey = prepared.apiKey,
            modelId = prepared.modelId,
            system = prepared.system,
            prompt = prepared.prompt,
            maxOutputTokens = prepared.maxOutputTokens,
            resultBoundary = AiGenerationResultBoundary("", ""),
        )
        val spec = buildProviderRequest(asGeneration)
        val response = openResponse(spec, apiClient, onUsedRelay = null)
        val cancelRegistration: kotlinx.coroutines.DisposableHandle? =
            currentCoroutineContext()[Job]?.invokeOnCompletion { runCatching { response.close() } }
        try {
            response.use { res ->
                if (res.code in 300..399) {
                    throw ApiException(
                        res.code,
                        "ai_tag_suggestions_failed",
                        AppI18n.t(
                            "模型服务返回了重定向 (HTTP ${res.code})。",
                            "The model service returned a redirect (HTTP ${res.code}).",
                        ),
                    )
                }
                if (!res.isSuccessful) {
                    val raw = runCatching { res.body.string() }.getOrDefault("")
                    throw ApiException(
                        status = res.code,
                        code = "ai_tag_suggestions_failed",
                        message = redactError(extractProviderErrorMessage(raw, res.code)),
                    )
                }
                val collected = StringBuilder()
                val contentType = res.header("Content-Type").orEmpty().lowercase()
                if (contentType.contains("application/json") && !contentType.contains("event-stream")) {
                    val raw = res.body.string()
                    val json = runCatching { EdgeJson.parseToJsonElement(raw).jsonObject }.getOrNull()
                    if (json != null) collected.append(extractDelta(prepared.provider, json).text)
                } else {
                    val source = res.body.source()
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val line = source.readUtf8Line() ?: break
                        if (!line.startsWith("data:")) continue
                        val payload = line.removePrefix("data:").trim()
                        if (payload.isEmpty() || payload == "[DONE]") continue
                        val json = runCatching { EdgeJson.parseToJsonElement(payload).jsonObject }.getOrNull() ?: continue
                        collected.append(extractDelta(prepared.provider, json).text)
                    }
                }
                parseTagSuggestions(
                    text = collected.toString(),
                    currentTags = prepared.currentTags,
                    canonicalTags = prepared.canonicalTags,
                )
            }
        } finally {
            cancelRegistration?.dispose()
        }
    }

    /**
     * Tries a direct connection to the model provider first; falls back to EdgeEver's
     * `/api/v1/ai/provider-relay` ONLY if opening the direct connection throws an [IOException]
     * prior to receiving an HTTP response.
     */
    private suspend fun openResponse(
        spec: ProviderRequestSpec,
        apiClient: ApiClient,
        onUsedRelay: (suspend () -> Unit)?,
    ): Response {
        val directRequest = buildOkHttpRequest(spec)
        return try {
            streamHttp.newCall(directRequest).await()
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            onUsedRelay?.invoke()
            val relayRequest = apiClient.buildProviderRelayRequest(spec.url, spec.headers, spec.body)
            streamHttp.newCall(relayRequest).await()
        }
    }

    private fun buildOkHttpRequest(spec: ProviderRequestSpec): Request {
        val parsed = spec.url.toHttpUrlOrNull()
            ?: throw invalidAiUrlException()
        val builder = Request.Builder()
            .url(parsed)
            .post(spec.body.toRequestBody(JSON_MEDIA_TYPE))
        spec.headers.forEach { (k, v) -> builder.header(k, v) }
        return builder.build()
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val ANTHROPIC_DEFAULT_MAX_TOKENS = 4096
        private const val MAX_CAPABILITY_TOKENS = 100_000_000

        private val TRUNCATED_FINISH_REASONS = setOf(
            "length",
            "max_tokens",
            "model_context_window_exceeded",
            "MAX_TOKENS",
            "max_output_tokens",
        )

        private val OUTPUT_LIMIT_PATTERNS: List<Pair<Regex, (Int) -> Int>> = listOf(
            Regex("""max_tokens:\s*\d+\s*>\s*(\d+)""", RegexOption.IGNORE_CASE) to { it },
            Regex("""supports at most\s+(\d+)\s+completion tokens""", RegexOption.IGNORE_CASE) to { it },
            Regex("""supported range is from\s+\d+\s+\(inclusive\)\s+to\s+(\d+)\s+\(exclusive\)""", RegexOption.IGNORE_CASE) to { it - 1 },
            Regex("""max(?:imum)?[_ ](?:completion[_ ]|output[_ ])?tokens?[^0-9]{0,40}(?:<=|less than or equal to|at most)\s*(\d+)""", RegexOption.IGNORE_CASE) to { it },
        )

        private val TAG_PREFIX_CHARS = charArrayOf('#', '-', '*', '•', ' ')

        fun buildProviderRequest(prepared: AiPreparedGeneration): ProviderRequestSpec {
            val base = prepared.baseUrl.trim().trimEnd('/')
            if (!base.startsWith("http://", true) && !base.startsWith("https://", true)) {
                throw invalidAiUrlException()
            }
            return when (prepared.provider) {
                "anthropic" -> {
                    val body = buildJsonObject {
                        put("model", prepared.modelId)
                        put("max_tokens", prepared.maxOutputTokens ?: ANTHROPIC_DEFAULT_MAX_TOKENS)
                        put("stream", true)
                        put("system", prepared.system)
                        putJsonArray("messages") {
                            addJsonObject {
                                put("role", "user")
                                put("content", prepared.prompt)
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
                    val modelId = prepared.modelId.removePrefix("models/")
                    val encodedModelId = encodePathSegmentKeepingSafeChars(modelId)
                    val body = buildJsonObject {
                        putJsonObject("system_instruction") {
                            putJsonArray("parts") {
                                addJsonObject { put("text", prepared.system) }
                            }
                        }
                        putJsonArray("contents") {
                            addJsonObject {
                                put("role", "user")
                                putJsonArray("parts") {
                                    addJsonObject { put("text", prepared.prompt) }
                                }
                            }
                        }
                        prepared.maxOutputTokens?.let { maxOut ->
                            putJsonObject("generationConfig") {
                                put("maxOutputTokens", maxOut)
                            }
                        }
                    }.toString()
                    ProviderRequestSpec(
                        url = "$base/models/$encodedModelId:streamGenerateContent?alt=sse",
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
                        prepared.maxOutputTokens?.let { put("max_tokens", it) }
                        putJsonArray("messages") {
                            addJsonObject {
                                put("role", "system")
                                put("content", prepared.system)
                            }
                            addJsonObject {
                                put("role", "user")
                                put("content", prepared.prompt)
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

        private fun encodePathSegmentKeepingSafeChars(segment: String): String {
            if (segment.all { it.isLetterOrDigit() || it == '.' || it == '_' || it == '-' || it == '~' }) {
                return segment
            }
            return URLEncoder.encode(segment, "UTF-8").replace("+", "%20")
        }

        fun extractDelta(provider: String, payload: JsonObject): AiStreamDelta {
            if (provider == "anthropic") {
                val delta = payload["delta"] as? JsonObject
                val usage = payload["usage"] as? JsonObject
                return AiStreamDelta(
                    text = delta?.get("text")?.jsonPrimitive?.contentOrNull.orEmpty(),
                    finishReason = delta?.get("stop_reason")?.jsonPrimitive?.contentOrNull
                        ?: payload["stop_reason"]?.jsonPrimitive?.contentOrNull,
                    inputTokens = usage?.get("input_tokens")?.jsonPrimitive?.intOrNull,
                    outputTokens = usage?.get("output_tokens")?.jsonPrimitive?.intOrNull,
                )
            }
            if (provider == "google") {
                val candidate = (payload["candidates"] as? JsonArray)?.firstOrNull() as? JsonObject
                val content = candidate?.get("content") as? JsonObject
                val parts = (content?.get("parts") as? JsonArray).orEmpty()
                val text = buildString {
                    for (part in parts) {
                        val obj = part as? JsonObject ?: continue
                        obj["text"]?.jsonPrimitive?.contentOrNull?.let(::append)
                    }
                }
                val usage = payload["usageMetadata"] as? JsonObject
                return AiStreamDelta(
                    text = text,
                    finishReason = candidate?.get("finishReason")?.jsonPrimitive?.contentOrNull,
                    inputTokens = usage?.get("promptTokenCount")?.jsonPrimitive?.intOrNull,
                    outputTokens = usage?.get("candidatesTokenCount")?.jsonPrimitive?.intOrNull,
                )
            }
            val choice = (payload["choices"] as? JsonArray)?.firstOrNull() as? JsonObject
            val delta = choice?.get("delta") as? JsonObject
            val message = choice?.get("message") as? JsonObject
            val usage = payload["usage"] as? JsonObject
            val text = delta?.get("content")?.jsonPrimitive?.contentOrNull
                ?: message?.get("content")?.jsonPrimitive?.contentOrNull
                ?: ""
            return AiStreamDelta(
                text = text,
                finishReason = choice?.get("finish_reason")?.jsonPrimitive?.contentOrNull,
                inputTokens = usage?.get("prompt_tokens")?.jsonPrimitive?.intOrNull,
                outputTokens = usage?.get("completion_tokens")?.jsonPrimitive?.intOrNull,
            )
        }

        fun isTruncatedFinishReason(reason: String?): Boolean =
            reason != null && reason in TRUNCATED_FINISH_REASONS

        fun streamEnd(finishReason: String?, normalizer: AiStreamNormalizer): StreamEnd {
            if (finishReason == null && !normalizer.isComplete) return StreamEnd.Interrupted
            return StreamEnd.Finished(truncated = isTruncatedFinishReason(finishReason) || normalizer.isUnterminated)
        }

        fun parseOutputLimitFromError(message: String): Int? {
            for ((regex, adjust) in OUTPUT_LIMIT_PATTERNS) {
                val match = regex.find(message) ?: continue
                val value = match.groupValues.getOrNull(1)?.toIntOrNull() ?: continue
                val adjusted = adjust(value)
                if (adjusted in 1..MAX_CAPABILITY_TOKENS) return adjusted
            }
            return null
        }

        fun redactError(value: String): String = value
            .replace(Regex("""Bearer\s+\S+""", RegexOption.IGNORE_CASE), "Bearer [redacted]")
            .replace(Regex("""x-api-key["'\s:=]+[^\s"']+""", RegexOption.IGNORE_CASE), "x-api-key [redacted]")
            .replace(Regex("""x-goog-api-key["'\s:=]+[^\s"']+""", RegexOption.IGNORE_CASE), "x-goog-api-key [redacted]")
            .take(1000)

        fun extractProviderErrorMessage(raw: String, statusCode: Int): String {
            val fromJson = runCatching {
                val obj = EdgeJson.parseToJsonElement(raw).jsonObject
                (obj["error"] as? JsonObject)?.get("message")?.jsonPrimitive?.contentOrNull
                    ?: obj["message"]?.jsonPrimitive?.contentOrNull
            }.getOrNull()
            return fromJson?.takeIf { it.isNotBlank() }
                ?: raw.trim().takeIf { it.isNotEmpty() }
                ?: AppI18n.t("模型服务返回 HTTP $statusCode", "Model service returned HTTP $statusCode")
        }

        private fun invalidAiUrlException(): ApiException =
            ApiException(502, "ai_generation_failed", AppI18n.t("无效的 AI 服务地址。", "Invalid AI service URL."))

        fun parseTagSuggestions(
            text: String,
            currentTags: List<String>,
            canonicalTags: Map<String, String>,
        ): List<AiTagSuggestion> {
            val trimmed = text.trim()
            var names: List<String>? = null
            val firstIdx = trimmed.indexOfFirst { it == '[' || it == '{' }
            val lastIdx = trimmed.indexOfLast { it == ']' || it == '}' }
            if (firstIdx >= 0 && lastIdx >= firstIdx) {
                val slice = trimmed.substring(firstIdx, lastIdx + 1)
                val parsed = runCatching { EdgeJson.parseToJsonElement(slice) }.getOrNull()
                if (parsed != null) {
                    val list = when (parsed) {
                        is JsonArray -> parsed
                        is JsonObject -> (parsed["suggestions"] as? JsonArray)
                            ?: (parsed["tags"] as? JsonArray)
                            ?: JsonArray(emptyList())
                        else -> JsonArray(emptyList())
                    }
                    names = list.mapNotNull { item ->
                        when (item) {
                            is JsonPrimitive -> if (item.isString) item.content else null
                            is JsonObject -> item["name"]?.jsonPrimitive?.contentOrNull
                                ?: item["tag"]?.jsonPrimitive?.contentOrNull
                            else -> null
                        }
                    }
                }
            }
            val lines = names ?: run {
                val content = trimmed
                    .substringAfter("<edgeever-tags>")
                    .substringBefore("</edgeever-tags>")
                content.lines()
            }
            val seen = currentTags.map { it.lowercase() }.toMutableSet()
            val result = mutableListOf<AiTagSuggestion>()
            for (line in lines) {
                val name = line.trim().trim(*TAG_PREFIX_CHARS)
                val key = name.lowercase()
                if (name.isEmpty() || !seen.add(key)) continue
                val canonical = canonicalTags[key]
                result += AiTagSuggestion(name = canonical ?: name, existing = canonical != null)
                if (result.size == 3) break
            }
            return result
        }
    }
}
