package com.nullptr.evernotes.data.share

import com.nullptr.evernotes.data.api.ApiClient
import com.nullptr.evernotes.data.api.EdgeJson
import com.nullptr.evernotes.data.api.MemoShare
import com.nullptr.evernotes.data.api.ShareSlugValidator
import com.nullptr.evernotes.editor.ImageExportBuffer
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
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class ShareAndExportTest {

    @Test
    fun shareSlugValidator_matchesUpstreamRules() {
        assertTrue(ShareSlugValidator.isValid("my-note-2026"))
        assertTrue(ShareSlugValidator.isValid("  My_Clean-Slug1  ".replace('_', '-')))
        assertEquals("abc-123", ShareSlugValidator.normalize("  ABC-123 "))

        assertFalse(ShareSlugValidator.isValid("ab")) // < 3 chars
        assertFalse(ShareSlugValidator.isValid("a".repeat(41))) // > 40 chars
        assertFalse(ShareSlugValidator.isValid("-abc"))
        assertFalse(ShareSlugValidator.isValid("abc-"))
        assertFalse(ShareSlugValidator.isValid("a--b"))
        assertFalse(ShareSlugValidator.isValid("notebook"))
        assertFalse(ShareSlugValidator.isValid("NOTEBOOK"))
    }

    @Test
    fun memoSharePublicUrl_prefersSlugOverToken() {
        val withTokenOnly = MemoShare(memoId = "m_1", token = "tok_abc")
        assertEquals("https://notes.example.com/share/tok_abc", withTokenOnly.publicUrl("https://notes.example.com/"))

        val withSlug = withTokenOnly.copy(slug = "roadmap-q4")
        assertEquals("https://notes.example.com/share/roadmap-q4", withSlug.publicUrl("https://notes.example.com"))
    }

    @Test
    fun shareApiEndpoints_preserveExplicitNullsOnPatch() = runBlocking {
        val requests = mutableListOf<Triple<String, String, String>>()
        val jsonType = "application/json; charset=utf-8".toMediaType()
        val interceptor = Interceptor { chain ->
            val req = chain.request()
            val body = req.body?.let { b ->
                Buffer().also { b.writeTo(it) }.readUtf8()
            }.orEmpty()
            requests += Triple(req.method, req.url.encodedPath, body)
            val (code, payload) = when {
                req.method == "GET" && req.url.encodedPath == "/api/v1/memos/m_1/share" ->
                    200 to """{"share":null}"""
                req.method == "POST" && req.url.encodedPath == "/api/v1/memos/m_1/share" ->
                    201 to """{"share":{"memoId":"m_1","token":"tok_1","slug":null,"passwordProtected":false,"showUpdatedAt":true,"showBranding":true}}"""
                req.method == "PATCH" && req.url.encodedPath == "/api/v1/memos/m_1/share" ->
                    200 to """{"share":{"memoId":"m_1","token":"tok_1","slug":"custom-1","passwordProtected":true,"showUpdatedAt":false,"showBranding":true,"expiresAt":null}}"""
                req.method == "DELETE" && req.url.encodedPath == "/api/v1/memos/m_1/share" ->
                    200 to """{"ok":true}"""
                else -> 404 to """{"error":{"code":"not_found","message":"bad route"}}"""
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

        assertNull(api.getMemoShare("m_1"))
        val created = api.createMemoShare("m_1")
        assertEquals("tok_1", created.token)

        val patched = api.updateMemoShare(
            "m_1",
            buildJsonObject {
                put("slug", "custom-1")
                put("expiresAt", JsonNull)
                put("password", JsonNull)
                put("showUpdatedAt", false)
            },
        )
        assertEquals("custom-1", patched.slug)
        assertTrue(patched.passwordProtected)
        assertFalse(patched.showUpdatedAt)

        val sentPatch = EdgeJson.parseToJsonElement(requests[2].third).jsonObject
        assertEquals(JsonNull, sentPatch["expiresAt"])
        assertEquals(JsonNull, sentPatch["password"])
        assertEquals("custom-1", sentPatch["slug"]!!.jsonPrimitive.content)

        api.revokeMemoShare("m_1")
        assertEquals("DELETE", requests[3].first)
    }

    @Test
    fun imageExportBuffer_reassemblesChunksAndIgnoresStaleRequests() {
        val rawBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3, 4, 5, 6)
        val b64 = Base64.getEncoder().encodeToString(rawBytes)
        val half = b64.length / 2

        val buffer = ImageExportBuffer()
        buffer.start("req-2")

        // Stale request must be ignored without corrupting req-2
        assertNull(
            buffer.consume(
                "imageExportChunk",
                buildJsonObject {
                    put("requestId", "req-1")
                    put("chunk", "INVALID!!!")
                },
            ),
        )

        assertNull(
            buffer.consume(
                "imageExportChunk",
                buildJsonObject {
                    put("requestId", "req-2")
                    put("chunk", b64.substring(0, half))
                },
            ),
        )
        assertNull(
            buffer.consume(
                "imageExportChunk",
                buildJsonObject {
                    put("requestId", "req-2")
                    put("chunk", b64.substring(half))
                },
            ),
        )

        val result = buffer.consume(
            "imageExportComplete",
            buildJsonObject {
                put("requestId", "req-2")
                put("filename", "roadmap.jpg")
                put("width", 1200)
                put("height", 2400)
                put("totalImages", 3)
                put("failedImages", 1)
                put("fontFallback", true)
            },
        ) as ImageExportBuffer.Result.Complete

        assertArrayEquals(rawBytes, result.bytes)
        assertEquals("roadmap.jpg", result.filename)
        assertEquals("image/jpeg", result.mimeType)
        assertEquals(1200, result.width)
        assertEquals(2400, result.height)
        assertEquals(3, result.totalImages)
        assertEquals(1, result.failedImages)
        assertTrue(result.fontFallback)

        // Error case resets active request
        buffer.start("req-3")
        val err = buffer.consume(
            "imageExportError",
            buildJsonObject {
                put("requestId", "req-3")
                put("message", "canvas overflow")
            },
        ) as ImageExportBuffer.Result.Error
        assertEquals("canvas overflow", err.message)
    }
}
