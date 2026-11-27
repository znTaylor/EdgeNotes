package com.nullptr.evernotes.data.ai

import com.nullptr.evernotes.data.api.ApiClient
import com.nullptr.evernotes.data.api.CompanionPreparedMessage
import com.nullptr.evernotes.data.api.CompanionPreparedTurn
import com.nullptr.evernotes.data.api.CompanionToolDefinition
import com.nullptr.evernotes.data.api.CompanionTurn
import com.nullptr.evernotes.data.api.EdgeJson
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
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

class CompanionDirectClientTest {

    @Test
    fun sanitizeGoogleSchema_stripsUnsupportedMetaKeysRecursively() {
        val raw = buildJsonObject {
            put("\$schema", "https://json-schema.org/draft/2020-12/schema")
            put("type", "object")
            put("additionalProperties", false)
            putJsonObject("properties") {
                putJsonObject("query") {
                    put("type", "string")
                    put("additionalProperties", false)
                }
                putJsonObject("filters") {
                    put("type", "object")
                    put("propertyNames", buildJsonObject { put("pattern", "^[a-z]+$") })
                }
            }
            put(
                "anyOf",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("type", "string")
                            put("additionalProperties", false)
                        },
                    )
                },
            )
        }
        val clean = CompanionDirectClient.sanitizeGoogleSchema(raw).jsonObject
        assertNull(clean["\$schema"])
        assertNull(clean["additionalProperties"])
        val props = clean["properties"]!!.jsonObject
        assertEquals("string", props["query"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertNull(props["query"]!!.jsonObject["additionalProperties"])
        assertNull(props["filters"]!!.jsonObject["propertyNames"])
        assertNull((clean["anyOf"] as JsonArray)[0].jsonObject["additionalProperties"])
    }

    @Test
    fun sealAndFitStrings_respectLimitsAndSurrogates() {
        val (sealedProcess, emptyResp) = CompanionDirectClient.sealCompanionProcess("Step 1", "Draft reply")
        assertEquals("Step 1\n\nDraft reply", sealedProcess)
        assertEquals("", emptyResp)

        val emoji = "\uD83D\uDE80"
        val bigResp = emoji.repeat(400)
        val bigProc = "P".repeat(400)
        val (fittedResp, fittedProc) = CompanionDirectClient.fitCompanionStrings(
            response = bigResp,
            process = bigProc,
            maxBytes = 700,
        )
        assertTrue(fittedResp.length < bigResp.length || fittedProc.length < bigProc.length)
        if (fittedResp.isNotEmpty()) {
            assertFalse(Character.isHighSurrogate(fittedResp.last()))
        }
    }

    @Test
    fun openAiToolCallLoop_sealsNarrationExecutesToolAndCompletesTurn() = runBlocking {
        var providerStep = 0
        val requests = mutableListOf<Pair<String, String>>()
        val jsonType = "application/json; charset=utf-8".toMediaType()
        val sseType = "text/event-stream; charset=utf-8".toMediaType()

        val http = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    val req = chain.request()
                    val bodyStr = req.body?.let { Buffer().also { b -> it.writeTo(b) }.readUtf8() }.orEmpty()
                    requests += req.url.toString() to bodyStr

                    when {
                        req.url.toString() == "https://llm.example.com/v1/chat/completions" -> {
                            providerStep += 1
                            val sse = if (providerStep == 1) {
                                buildString {
                                    append("data: {\"choices\":[{\"delta\":{\"content\":\"Searching notes...\"}}]}\n\n")
                                    append("data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"call_1\",\"function\":{\"name\":\"search_notes\",\"arguments\":\"{\\\"query\\\":\\\"\"}}]}}]}\n\n")
                                    append("data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"function\":{\"arguments\":\"plan\\\"}\"}}]}}],\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":5}}\n\n")
                                    append("data: [DONE]\n\n")
                                }
                            } else {
                                buildString {
                                    append("data: {\"choices\":[{\"delta\":{\"content\":\"Found 1 matching plan.\"}}],\"usage\":{\"prompt_tokens\":20,\"completion_tokens\":6}}\n\n")
                                    append("data: [DONE]\n\n")
                                }
                            }
                            Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(200)
                                .message("OK")
                                .body(sse.toResponseBody(sseType))
                                .build()
                        }
                        req.url.encodedPath == "/api/v1/companion/turns/turn_1/tools" -> {
                            val payload = """
                                {
                                  "result":{"notes":[{"id":"m_1","title":"Plan"}]},
                                  "tools":[{"id":"call_1","name":"search_notes","status":"done","effects":[]}],
                                  "todos":[{"id":"td_1","content":"Search","status":"completed"}],
                                  "questions":[]
                                }
                            """.trimIndent()
                            Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(200)
                                .message("OK")
                                .body(payload.toResponseBody(jsonType))
                                .build()
                        }
                        req.url.encodedPath == "/api/v1/companion/turns/turn_1/complete" -> {
                            val reqJson = EdgeJson.parseToJsonElement(bodyStr).jsonObject
                            val respText = reqJson["response"]!!.jsonPrimitive.content
                            val procText = reqJson["process"]!!.jsonPrimitive.content
                            val payload = """
                                {
                                  "turn":{
                                    "id":"turn_1",
                                    "threadId":"th_1",
                                    "message":"Find my plan",
                                    "response":${EdgeJson.encodeToString(JsonPrimitive.serializer(), JsonPrimitive(respText))},
                                    "process":${EdgeJson.encodeToString(JsonPrimitive.serializer(), JsonPrimitive(procText))},
                                    "status":"completed",
                                    "tools":[{"id":"call_1","name":"search_notes","status":"done","effects":[]}],
                                    "todos":[{"id":"td_1","content":"Search","status":"completed"}]
                                  }
                                }
                            """.trimIndent()
                            Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(200)
                                .message("OK")
                                .body(payload.toResponseBody(jsonType))
                                .build()
                        }
                        else -> error("Unexpected request: ${req.url}")
                    }
                },
            )
            .build()

        val api = ApiClient("https://notes.example.com", "tok_test", http)
        val client = CompanionDirectClient(http)
        val prepared = CompanionPreparedTurn(
            turn = CompanionTurn(id = "turn_1", threadId = "th_1", message = "Find my plan"),
            provider = "openai-compatible",
            baseUrl = "https://llm.example.com/v1",
            apiKey = "sk-open",
            modelId = "gpt-4o",
            instructions = "Help the user",
            messages = listOf(CompanionPreparedMessage("user", JsonPrimitive("Find my plan"))),
            tools = listOf(
                CompanionToolDefinition(
                    name = "search_notes",
                    description = "Search notes",
                    inputSchema = buildJsonObject { put("type", "object") },
                ),
            ),
        )

        val events = mutableListOf<CompanionStreamEvent>()
        client.runTurn(prepared, api) { events += it }

        val done = events.filterIsInstance<CompanionStreamEvent.Done>().single()
        assertEquals("Found 1 matching plan.", done.turn.response)
        assertEquals("Searching notes...", done.turn.process)
        assertEquals("completed", done.turn.status)
        assertTrue(events.any { it is CompanionStreamEvent.Process && it.text == "Searching notes..." })
        assertTrue(events.any { it is CompanionStreamEvent.Tools && it.tools.last().status == "done" })

        // Verify second LLM call received tool role result
        val secondProviderBody = EdgeJson.parseToJsonElement(requests[2].second).jsonObject
        val msgs = secondProviderBody["messages"]!!.jsonArray
        assertTrue(msgs.any { it.jsonObject["role"]?.jsonPrimitive?.content == "tool" })
    }

    @Test
    fun googleProvider_fallsBackToRelayOnDirectIoErrorAndHandlesFunctionCall() = runBlocking {
        var step = 0
        var sawRelay = false
        val jsonType = "application/json; charset=utf-8".toMediaType()
        val sseType = "text/event-stream; charset=utf-8".toMediaType()

        val http = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    val req = chain.request()
                    if (req.url.host == "generativelanguage.googleapis.com") {
                        throw IOException("Direct network unreachable")
                    }
                    when (req.url.encodedPath) {
                        "/api/v1/ai/provider-relay" -> {
                            sawRelay = true
                            assertEquals(
                                "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:streamGenerateContent?alt=sse",
                                req.header("x-edgeever-ai-target"),
                            )
                            val reqBody = Buffer().also { req.body!!.writeTo(it) }.readUtf8()
                            assertFalse(reqBody.contains("\$schema"))
                            step += 1
                            val sse = if (step == 1) {
                                "data: {\"candidates\":[{\"content\":{\"parts\":[{\"functionCall\":{\"name\":\"get_note\",\"args\":{\"memoId\":\"m_9\"}}}]}}]}\n\n"
                            } else {
                                "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Done from Gemini relay\"}]}}]}\n\n"
                            }
                            Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(200)
                                .message("OK")
                                .body(sse.toResponseBody(sseType))
                                .build()
                        }
                        "/api/v1/companion/turns/turn_g/tools" -> {
                            Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(200)
                                .message("OK")
                                .body("""{"result":{"title":"Note 9"},"tools":[{"id":"gc_1","name":"get_note","status":"done","effects":[{"kind":"note_updated","memoId":"m_9"}]}],"todos":[],"questions":[]}""".toResponseBody(jsonType))
                                .build()
                        }
                        "/api/v1/companion/turns/turn_g/complete" -> {
                            Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(200)
                                .message("OK")
                                .body("""{"turn":{"id":"turn_g","threadId":"th_g","message":"Read note 9","response":"Done from Gemini relay","status":"completed"}}""".toResponseBody(jsonType))
                                .build()
                        }
                        else -> error("Unexpected path: ${req.url}")
                    }
                },
            )
            .build()

        val api = ApiClient("https://notes.example.com", "tok_test", http)
        val client = CompanionDirectClient(http)
        val prepared = CompanionPreparedTurn(
            turn = CompanionTurn(id = "turn_g", threadId = "th_g", message = "Read note 9"),
            provider = "google",
            baseUrl = "https://generativelanguage.googleapis.com/v1beta",
            apiKey = "goog-secret",
            modelId = "gemini-2.5-flash",
            instructions = "Assist",
            messages = listOf(CompanionPreparedMessage("user", JsonPrimitive("Read note 9"))),
            tools = listOf(
                CompanionToolDefinition(
                    name = "get_note",
                    description = "Get note",
                    inputSchema = buildJsonObject {
                        put("\$schema", "https://json-schema.org/draft/2020-12/schema")
                        put("type", "object")
                        put("additionalProperties", false)
                    },
                ),
            ),
        )

        val events = mutableListOf<CompanionStreamEvent>()
        client.runTurn(prepared, api) { events += it }

        assertTrue(sawRelay)
        assertTrue(events.any { it is CompanionStreamEvent.UsedRelay })
        val done = events.filterIsInstance<CompanionStreamEvent.Done>().single()
        assertEquals("Done from Gemini relay", done.turn.response)
    }

    @Test
    fun anthropicToolUse_executesToolAndCompletes() = runBlocking {
        var step = 0
        val providerBodies = mutableListOf<String>()
        val jsonType = "application/json; charset=utf-8".toMediaType()
        val sseType = "text/event-stream; charset=utf-8".toMediaType()

        val http = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    val req = chain.request()
                    val bodyStr = req.body?.let { b -> Buffer().also { b.writeTo(it) }.readUtf8() }.orEmpty()
                    when (req.url.toString()) {
                        "https://api.anthropic.com/v1/messages" -> {
                            providerBodies += bodyStr
                            assertEquals("ant-secret", req.header("x-api-key"))
                            step += 1
                            val sse = if (step == 1) {
                                buildString {
                                    append("data: {\"type\":\"message_start\",\"message\":{\"usage\":{\"input_tokens\":12}}}\n\n")
                                    append("data: {\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"tool_use\",\"id\":\"toolu_1\",\"name\":\"list_notebooks\"}}\n\n")
                                    append("data: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"input_json_delta\",\"partial_json\":\"{\\\"limit\\\":5}\"}}\n\n")
                                    append("data: {\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"tool_use\"},\"usage\":{\"output_tokens\":8}}\n\n")
                                }
                            } else {
                                buildString {
                                    append("data: {\"type\":\"message_start\",\"message\":{\"usage\":{\"input_tokens\":20}}}\n\n")
                                    append("data: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"You have 2 notebooks.\"}}\n\n")
                                    append("data: {\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"end_turn\"},\"usage\":{\"output_tokens\":6}}\n\n")
                                }
                            }
                            Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(200)
                                .message("OK")
                                .body(sse.toResponseBody(sseType))
                                .build()
                        }
                        "https://notes.example.com/api/v1/companion/turns/turn_a/tools" -> {
                            Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(200)
                                .message("OK")
                                .body("""{"result":{"count":2},"tools":[{"id":"toolu_1","name":"list_notebooks","status":"done","effects":[]}],"todos":[],"questions":[]}""".toResponseBody(jsonType))
                                .build()
                        }
                        "https://notes.example.com/api/v1/companion/turns/turn_a/complete" -> {
                            Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(200)
                                .message("OK")
                                .body("""{"turn":{"id":"turn_a","threadId":"th_a","message":"List notebooks","response":"You have 2 notebooks.","status":"completed"}}""".toResponseBody(jsonType))
                                .build()
                        }
                        else -> error("Unexpected request: ${req.url}")
                    }
                },
            )
            .build()

        val api = ApiClient("https://notes.example.com", "tok_test", http)
        val client = CompanionDirectClient(http)
        val prepared = CompanionPreparedTurn(
            turn = CompanionTurn(id = "turn_a", threadId = "th_a", message = "List notebooks"),
            provider = "anthropic",
            baseUrl = "https://api.anthropic.com/v1",
            apiKey = "ant-secret",
            modelId = "claude-sonnet",
            instructions = "Assist",
            messages = listOf(CompanionPreparedMessage("user", JsonPrimitive("List notebooks"))),
            tools = listOf(
                CompanionToolDefinition(
                    name = "list_notebooks",
                    description = "List notebooks",
                    inputSchema = buildJsonObject { put("type", "object") },
                ),
            ),
        )

        val events = mutableListOf<CompanionStreamEvent>()
        client.runTurn(prepared, api) { events += it }

        val done = events.filterIsInstance<CompanionStreamEvent.Done>().single()
        assertEquals("You have 2 notebooks.", done.turn.response)
        assertEquals(2, providerBodies.size)
        assertTrue(providerBodies[1].contains("\"tool_result\""))
        assertTrue(providerBodies[1].contains("toolu_1"))
    }
}
