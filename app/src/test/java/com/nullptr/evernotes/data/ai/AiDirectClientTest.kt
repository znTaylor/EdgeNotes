package com.nullptr.evernotes.data.ai

import com.nullptr.evernotes.data.api.AiCapabilityReportBody
import com.nullptr.evernotes.data.api.AiContinuationRequest
import com.nullptr.evernotes.data.api.AiGenerateBody
import com.nullptr.evernotes.data.api.AiGenerationResultBoundary
import com.nullptr.evernotes.data.api.AiModelCapabilityTarget
import com.nullptr.evernotes.data.api.AiPreparedGeneration
import com.nullptr.evernotes.data.api.AiSegmentationRequest
import com.nullptr.evernotes.data.api.AiTagSuggestion
import com.nullptr.evernotes.data.api.AiTagSuggestionsBody
import com.nullptr.evernotes.data.api.ApiClient
import com.nullptr.evernotes.data.api.EdgeJson
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class AiDirectClientTest {

    @Test
    fun buildProviderRequest_formatsOpenAiAnthropicAndGoogleCorrectly() {
        val boundary = AiGenerationResultBoundary("<s>", "</s>")

        val openAi = AiDirectClient.buildProviderRequest(
            AiPreparedGeneration(
                provider = "openai-compatible",
                baseUrl = "https://api.openai.com/v1/",
                apiKey = "sk-test",
                modelId = "gpt-4o",
                system = "sys",
                prompt = "usr",
                maxOutputTokens = 2048,
                resultBoundary = boundary,
            ),
        )
        assertEquals("https://api.openai.com/v1/chat/completions", openAi.url)
        assertEquals("Bearer sk-test", openAi.headers["authorization"])
        val openAiJson = EdgeJson.parseToJsonElement(openAi.body).jsonObject
        assertEquals("gpt-4o", openAiJson["model"]!!.jsonPrimitive.content)
        assertEquals("2048", openAiJson["max_tokens"]!!.jsonPrimitive.content)

        val anthropic = AiDirectClient.buildProviderRequest(
            AiPreparedGeneration(
                provider = "anthropic",
                baseUrl = "https://api.anthropic.com/v1",
                apiKey = "ant-key",
                modelId = "claude-3-7-sonnet",
                system = "sys",
                prompt = "usr",
                maxOutputTokens = null,
                resultBoundary = boundary,
            ),
        )
        assertEquals("https://api.anthropic.com/v1/messages", anthropic.url)
        assertEquals("ant-key", anthropic.headers["x-api-key"])
        assertEquals("2023-06-01", anthropic.headers["anthropic-version"])
        val antJson = EdgeJson.parseToJsonElement(anthropic.body).jsonObject
        assertEquals("4096", antJson["max_tokens"]!!.jsonPrimitive.content)

        val google = AiDirectClient.buildProviderRequest(
            AiPreparedGeneration(
                provider = "google",
                baseUrl = "https://generativelanguage.googleapis.com/v1beta/",
                apiKey = "goog-key",
                modelId = "models/gemini-2.5-flash",
                system = "sys",
                prompt = "usr",
                maxOutputTokens = 1024,
                resultBoundary = boundary,
            ),
        )
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:streamGenerateContent?alt=sse",
            google.url,
        )
        assertEquals("goog-key", google.headers["x-goog-api-key"])
        val gJson = EdgeJson.parseToJsonElement(google.body).jsonObject
        assertEquals(
            "1024",
            gJson["generationConfig"]!!.jsonObject["maxOutputTokens"]!!.jsonPrimitive.content,
        )
    }

    @Test
    fun extractDelta_parsesAllThreeProviders() {
        val oa = EdgeJson.parseToJsonElement(
            """{"choices":[{"delta":{"content":"你好"},"finish_reason":"stop"}],"usage":{"prompt_tokens":10,"completion_tokens":5}}""",
        ).jsonObject
        val oaDelta = AiDirectClient.extractDelta("openai-compatible", oa)
        assertEquals("你好", oaDelta.text)
        assertEquals("stop", oaDelta.finishReason)
        assertEquals(10, oaDelta.inputTokens)
        assertEquals(5, oaDelta.outputTokens)

        val ant = EdgeJson.parseToJsonElement(
            """{"type":"message_delta","delta":{"text":"世界","stop_reason":"max_tokens"},"usage":{"input_tokens":12,"output_tokens":99}}""",
        ).jsonObject
        val antDelta = AiDirectClient.extractDelta("anthropic", ant)
        assertEquals("世界", antDelta.text)
        assertEquals("max_tokens", antDelta.finishReason)
        assertEquals(12, antDelta.inputTokens)
        assertEquals(99, antDelta.outputTokens)

        val gg = EdgeJson.parseToJsonElement(
            """{"candidates":[{"content":{"parts":[{"text":"A"},{"text":"B"}]},"finishReason":"MAX_TOKENS"}],"usageMetadata":{"promptTokenCount":7,"candidatesTokenCount":8}}""",
        ).jsonObject
        val ggDelta = AiDirectClient.extractDelta("google", gg)
        assertEquals("AB", ggDelta.text)
        assertEquals("MAX_TOKENS", ggDelta.finishReason)
        assertEquals(7, ggDelta.inputTokens)
        assertEquals(8, ggDelta.outputTokens)
    }

    @Test
    fun parseOutputLimitFromErrorAndRedaction_matchUpstreamRules() {
        assertEquals(
            64000,
            AiDirectClient.parseOutputLimitFromError("max_tokens: 128001 > 64000, which is the maximum allowed"),
        )
        assertEquals(
            4096,
            AiDirectClient.parseOutputLimitFromError("This model supports at most 4096 completion tokens"),
        )
        assertEquals(
            65536,
            AiDirectClient.parseOutputLimitFromError("supported range is from 1 (inclusive) to 65537 (exclusive)"),
        )
        assertNull(AiDirectClient.parseOutputLimitFromError("rate limit exceeded"))

        val redacted = AiDirectClient.redactError("Bad Bearer sk-secret-123 and x-api-key=ant-456 and x-goog-api-key: gk-789")
        assertFalse(redacted.contains("sk-secret-123"))
        assertFalse(redacted.contains("ant-456"))
        assertFalse(redacted.contains("gk-789"))
        assertTrue(redacted.contains("[redacted]"))
    }

    @Test
    fun parseTagSuggestions_handlesJsonFallbackDedupCanonicalAndMaxThree() {
        val jsonText = """{"suggestions":[{"name":"work"},{"tag":"AI Tools"},{"name":"NewTag"},{"name":"Fourth"},{"name":"AlreadyHas"}]}"""
        val res = AiDirectClient.parseTagSuggestions(
            text = jsonText,
            currentTags = listOf("alreadyhas"),
            canonicalTags = mapOf("work" to "Work", "ai tools" to "AI Tools"),
        )
        assertEquals(
            listOf(
                AiTagSuggestion("Work", existing = true),
                AiTagSuggestion("AI Tools", existing = true),
                AiTagSuggestion("NewTag", existing = false),
            ),
            res,
        )

        val xmlText = "建议：\n<edgeever-tags>\n# Work\n- 日常记录\n* 灵感\n• 第四项\n</edgeever-tags>"
        val fallback = AiDirectClient.parseTagSuggestions(
            text = xmlText,
            currentTags = emptyList(),
            canonicalTags = mapOf("work" to "Work"),
        )
        assertEquals(3, fallback.size)
        assertEquals("Work", fallback[0].name)
        assertTrue(fallback[0].existing)
        assertEquals("日常记录", fallback[1].name)
        assertFalse(fallback[1].existing)
    }

    @Test
    fun aiEndpointsAndRelayFallback_matchUpstreamContract() = runBlocking {
        val requests = mutableListOf<Triple<String, String, String>>()
        val relayHeaderSnapshots = mutableListOf<Map<String, String>>()
        var directAttempts = 0

        val interceptor = Interceptor { chain ->
            val req = chain.request()
            val urlStr = req.url.toString()
            val bodyText = req.body?.let {
                val buf = Buffer()
                it.writeTo(buf)
                buf.readUtf8()
            }.orEmpty()
            requests += Triple(req.method, req.url.encodedPath, bodyText)

            if (req.url.host == "llm.unreachable.example") {
                directAttempts++
                throw IOException("Simulated mobile network block")
            }

            if (req.url.encodedPath == "/api/v1/ai/provider-relay") {
                relayHeaderSnapshots += mapOf(
                    "target" to req.header("x-edgeever-ai-target").orEmpty(),
                    "method" to req.header("x-edgeever-ai-method").orEmpty(),
                    "headers" to req.header("x-edgeever-ai-headers").orEmpty(),
                )
                val sse = """
                    data: {"choices":[{"delta":{"content":"<s>\n中继结果</s>"},"finish_reason":"stop"}]}

                    data: [DONE]
                """.trimIndent()
                return@Interceptor Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(sse.toResponseBody("text/event-stream; charset=utf-8".toMediaType()))
                    .build()
            }

            val jsonType = "application/json; charset=utf-8".toMediaType()
            val (code, json) = when {
                req.method == "PUT" && req.url.encodedPath == "/api/v1/ai/providers/p1/models/m1/capabilities" ->
                    200 to """{"ok":true}"""
                req.method == "PUT" && req.url.encodedPath == "/api/v1/ai/default-model" ->
                    200 to """{"providers":[],"defaultModelId":"m2","encryptionConfigured":true,"readOnly":false}"""
                else -> 404 to """{"error":{"code":"not_found"}}"""
            }
            Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("OK")
                .body(json.toResponseBody(jsonType))
                .build()
        }

        val http = OkHttpClient.Builder().addInterceptor(interceptor).build()
        val api = ApiClient("https://notes.example.com", "tok", http)

        // Verify capability report preserves explicit nulls required by strict schema
        assertTrue(
            api.reportAiModelCapabilities(
                target = AiModelCapabilityTarget("p1", "m1", "2026-11-27T00:00:00Z"),
                report = AiCapabilityReportBody(
                    provider = "openai-compatible",
                    modelId = "gpt-4o",
                    baseUrl = "https://api.openai.com/v1",
                    configVersion = "2026-11-27T00:00:00Z",
                    maxOutputTokens = 4096,
                    maxInputTokens = null,
                    contextWindowTokens = null,
                ),
            ),
        )
        val capPayload = requests.last().third
        assertTrue(capPayload.contains("\"maxInputTokens\":null"))
        assertTrue(capPayload.contains("\"contextWindowTokens\":null"))

        // Verify sanitized AiGenerateBody drops empty optional fields & avoids continuation+segmentation
        val sanitized = AiGenerateBody(
            action = "custom",
            promptId = "  ",
            instruction = "简写",
            contentMarkdown = "正文",
            segmentation = AiSegmentationRequest(0),
            continuation = AiContinuationRequest(1, "prev"),
        ).sanitized()
        assertNull(sanitized.promptId)
        assertNull(sanitized.segmentation)
        val bodyJson = EdgeJson.encodeToString(AiGenerateBody.serializer(), sanitized)
        assertFalse(bodyJson.contains("promptId"))
        assertFalse(bodyJson.contains("segmentation"))

        // Verify direct connection IOException falls back cleanly to /api/v1/ai/provider-relay
        val directClient = AiDirectClient(http)
        val events = mutableListOf<AiStreamEvent>()
        var usedRelay = false
        directClient.streamPrepared(
            prepared = AiPreparedGeneration(
                provider = "openai-compatible",
                baseUrl = "https://llm.unreachable.example/v1",
                apiKey = "sk-relay",
                modelId = "gpt-4o-mini",
                system = "sys",
                prompt = "usr",
                resultBoundary = AiGenerationResultBoundary("<s>", "</s>"),
            ),
            apiClient = api,
            emit = { events += it },
            onUsedRelay = { usedRelay = true },
        )

        assertEquals(1, directAttempts)
        assertTrue(usedRelay)
        val combinedText = events.filterIsInstance<AiStreamEvent.TextDelta>().joinToString("") { it.text }
        assertEquals("中继结果", combinedText)
        assertTrue(events.any { it is AiStreamEvent.Finish && !it.truncated })
        assertEquals(
            "https://llm.unreachable.example/v1/chat/completions",
            relayHeaderSnapshots.single()["target"],
        )
        assertTrue(relayHeaderSnapshots.single()["headers"]!!.contains("\"authorization\":\"Bearer sk-relay\""))
    }
}
