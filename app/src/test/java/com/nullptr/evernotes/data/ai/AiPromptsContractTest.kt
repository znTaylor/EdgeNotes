package com.nullptr.evernotes.data.ai

import com.nullptr.evernotes.data.api.AiPromptCreateBody
import com.nullptr.evernotes.data.api.ApiClient
import com.nullptr.evernotes.data.api.EdgeJson
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AiPromptsContractTest {

    @Test
    fun aiPromptsCrudAndRestoreDefaults_matchUpstreamContracts() = runBlocking {
        val requests = mutableListOf<Triple<String, String, String>>()
        val jsonType = "application/json; charset=utf-8".toMediaType()
        val interceptor = Interceptor { chain ->
            val req = chain.request()
            val fullPath = buildString {
                append(req.url.encodedPath)
                req.url.encodedQuery?.let { append('?').append(it) }
            }
            val body = req.body?.let { b -> Buffer().also { b.writeTo(it) }.readUtf8() }.orEmpty()
            requests += Triple(req.method, fullPath, body)

            val (code, payload) = when {
                req.method == "GET" && fullPath == "/api/v1/ai/prompts?locale=zh-CN" ->
                    200 to """{"prompts":[{"id":"p_def","origin":"default","seedKey":"summarize","action":"summarize","parameterKind":"none","resultMode":"append","name":"摘要","instruction":"总结正文"}]}"""
                req.method == "POST" && req.url.encodedPath == "/api/v1/ai/prompts" ->
                    201 to """{"prompt":{"id":"p_custom","origin":"custom","action":"custom","parameterKind":"none","resultMode":"both","name":"周报格式化","description":"整理为周报","instruction":"整理为三段周报"}}"""
                req.method == "PATCH" && req.url.encodedPath == "/api/v1/ai/prompts/p_custom" ->
                    200 to """{"prompt":{"id":"p_custom","origin":"custom","action":"custom","parameterKind":"tone","resultMode":"replace","name":"正式周报","description":null,"instruction":"改为正式语气周报"}}"""
                req.method == "DELETE" && req.url.encodedPath == "/api/v1/ai/prompts/p_custom" ->
                    200 to """{"ok":true}"""
                req.method == "POST" && fullPath == "/api/v1/ai/prompts/restore-defaults?locale=zh-CN" ->
                    200 to """{"prompts":[{"id":"p_def","origin":"default","seedKey":"summarize","action":"summarize","name":"摘要","instruction":"总结正文"}],"restoredCount":1}"""
                else -> 404 to """{"error":{"code":"not_found","message":"unexpected"}}"""
            }
            Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("OK")
                .body(payload.toResponseBody(jsonType))
                .build()
        }

        val api = ApiClient("https://notes.example.com", "tok", OkHttpClient.Builder().addInterceptor(interceptor).build())

        val listed = api.listAiPrompts("zh-CN")
        assertEquals(1, listed.size)
        assertEquals("summarize", listed[0].seedKey)

        val created = api.createAiPrompt(
            AiPromptCreateBody(
                name = "周报格式化",
                description = "整理为周报",
                instruction = "整理为三段周报",
                parameterKind = "none",
                resultMode = "both",
            ),
        )
        assertEquals("p_custom", created.id)
        assertEquals("custom", created.origin)

        val updated = api.updateAiPrompt(
            "p_custom",
            buildJsonObject {
                put("name", "正式周报")
                put("description", JsonNull)
                put("parameterKind", "tone")
                put("resultMode", "replace")
            },
        )
        assertEquals("正式周报", updated.name)
        assertNull(updated.description)
        val sentPatch = EdgeJson.parseToJsonElement(requests[2].third).jsonObject
        assertEquals(JsonNull, sentPatch["description"])
        assertEquals("tone", sentPatch["parameterKind"]!!.jsonPrimitive.content)

        api.deleteAiPrompt("p_custom")
        assertEquals("DELETE", requests[3].first)

        val restored = api.restoreDefaultAiPrompts("zh-CN")
        assertEquals(1, restored.restoredCount)
        assertEquals(1, restored.prompts.size)
    }
}
