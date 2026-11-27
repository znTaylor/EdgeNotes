package com.nullptr.evernotes.data.ai

import com.nullptr.evernotes.data.api.ApiClient
import com.nullptr.evernotes.data.api.AuthUser
import com.nullptr.evernotes.data.api.EdgeJson
import com.nullptr.evernotes.data.session.Session
import kotlinx.coroutines.runBlocking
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
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

class SpeechTranscriptionTest {

    private val testSession = Session(
        baseUrl = "https://notes.example.com",
        token = "tok_test",
        user = AuthUser(id = "u_1", username = "tester"),
    )

    @Test
    fun isTranscribableAttachment_matchesUpstreamExtensionsAndMimes() {
        assertTrue(SpeechTranscriptionService.isTranscribableAttachment("memo.m4a", null))
        assertTrue(SpeechTranscriptionService.isTranscribableAttachment("clip.MP3", "audio/mpeg"))
        assertTrue(SpeechTranscriptionService.isTranscribableAttachment("voice.wav", "application/octet-stream"))
        assertTrue(SpeechTranscriptionService.isTranscribableAttachment("video.mp4", "video/mp4"))
        assertTrue(SpeechTranscriptionService.isTranscribableAttachment("audio.ogg", "audio/ogg"))
        assertTrue(SpeechTranscriptionService.isTranscribableAttachment("lossless.flac", "audio/flac"))
        assertTrue(SpeechTranscriptionService.isTranscribableAttachment("meeting.webm", "audio/webm"))

        assertFalse(SpeechTranscriptionService.isTranscribableAttachment("slides.pdf", "application/pdf"))
        assertFalse(SpeechTranscriptionService.isTranscribableAttachment("notes.txt", "text/plain"))
        assertFalse(SpeechTranscriptionService.isTranscribableAttachment("photo.png", "image/png"))
        assertFalse(SpeechTranscriptionService.isTranscribableAttachment("video.mp4", "image/png"))
        assertFalse(SpeechTranscriptionService.isTranscribableAttachment(null, "audio/mp4"))
    }

    @Test
    fun transcribeNoteResource_uploadsMultipartDirectlyAndParsesText() = runBlocking {
        val tempAudio = File.createTempFile("voice", ".m4a").apply {
            writeBytes(byteArrayOf(0, 0, 0, 24, 102, 116, 121, 112))
        }
        try {
            val jsonType = "application/json; charset=utf-8".toMediaType()
            var directAuthHeader = ""
            var directContentType = ""
            var directBodyText = ""

            val http = OkHttpClient.Builder()
                .addInterceptor(
                    Interceptor { chain ->
                        val req = chain.request()
                        val bodyStr = req.body?.let { b -> Buffer().also { b.writeTo(it) }.readUtf8() }.orEmpty()
                        when {
                            req.method == "POST" && req.url.encodedPath == "/api/v1/memos/m_1/resources/res_1/transcription-target" -> {
                                Response.Builder()
                                    .request(req)
                                    .protocol(Protocol.HTTP_1_1)
                                    .code(200)
                                    .message("OK")
                                    .body(
                                        """{"baseUrl":"https://whisper.example.com/v1","modelId":"whisper-1","apiKey":"sk-whisper","resourceId":"res_1","filename":"voice.m4a"}"""
                                            .toResponseBody(jsonType),
                                    )
                                    .build()
                            }
                            req.method == "POST" && req.url.toString() == "https://whisper.example.com/v1/audio/transcriptions" -> {
                                directAuthHeader = req.header("Authorization").orEmpty()
                                directContentType = req.body?.contentType().toString()
                                directBodyText = bodyStr
                                Response.Builder()
                                    .request(req)
                                    .protocol(Protocol.HTTP_1_1)
                                    .code(200)
                                    .message("OK")
                                    .body("""{"text":"Hello EdgeEver"}""".toResponseBody(jsonType))
                                    .build()
                            }
                            else -> error("Unexpected request: ${req.method} ${req.url}")
                        }
                    },
                )
                .build()

            val api = ApiClient("https://notes.example.com", "tok_test", http)
            val service = SpeechTranscriptionService(http) { api }
            val result = service.transcribeNoteResource(
                session = testSession,
                memoId = "m_1",
                resourceId = "res_1",
                localFile = tempAudio,
                mimeType = "audio/mp4",
            )

            assertEquals("Hello EdgeEver", result.text)
            assertFalse(result.usedRelay)
            assertEquals("Bearer sk-whisper", directAuthHeader)
            assertTrue(directContentType.startsWith("multipart/form-data; boundary="))
            assertTrue(directBodyText.contains("name=\"model\""))
            assertTrue(directBodyText.contains("whisper-1"))
            assertTrue(directBodyText.contains("name=\"file\""))
        } finally {
            tempAudio.delete()
        }
    }

    @Test
    fun transcribeAudioFile_fallsBackToProviderRelayPreservingMultipartBoundary() = runBlocking {
        val tempAudio = File.createTempFile("record", ".m4a").apply {
            writeBytes(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8))
        }
        try {
            val jsonType = "application/json; charset=utf-8".toMediaType()
            var relayTargetUrl = ""
            var relayHeadersRaw = ""
            var relayBodyText = ""

            val http = OkHttpClient.Builder()
                .addInterceptor(
                    Interceptor { chain ->
                        val req = chain.request()
                        if (req.url.host == "whisper.example.com") {
                            throw IOException("Direct whisper host blocked")
                        }
                        when {
                            req.method == "GET" && req.url.encodedPath == "/api/v1/ai/transcription-settings" -> {
                                Response.Builder()
                                    .request(req)
                                    .protocol(Protocol.HTTP_1_1)
                                    .code(200)
                                    .message("OK")
                                    .body(
                                        """
                                        {
                                          "enabled":true,
                                          "defaultModelId":"tm_1",
                                          "providers":[
                                            {
                                              "id":"p_1",
                                              "provider":"openai-compatible",
                                              "displayName":"Whisper",
                                              "baseUrl":"https://whisper.example.com/v1",
                                              "isEnabled":true,
                                              "hasApiKey":true,
                                              "models":[{"id":"tm_1","providerId":"p_1","modelId":"whisper-large-v3","displayName":"Whisper v3"}]
                                            }
                                          ]
                                        }
                                        """.trimIndent().toResponseBody(jsonType),
                                    )
                                    .build()
                            }
                            req.method == "POST" && req.url.encodedPath == "/api/v1/ai/transcription-providers/p_1/direct-credential" -> {
                                Response.Builder()
                                    .request(req)
                                    .protocol(Protocol.HTTP_1_1)
                                    .code(200)
                                    .message("OK")
                                    .body("""{"apiKey":"sk-w2"}""".toResponseBody(jsonType))
                                    .build()
                            }
                            req.method == "POST" && req.url.encodedPath == "/api/v1/ai/provider-relay" -> {
                                relayTargetUrl = req.header("x-edgeever-ai-target").orEmpty()
                                relayHeadersRaw = req.header("x-edgeever-ai-headers").orEmpty()
                                relayBodyText = req.body?.let { b -> Buffer().also { b.writeTo(it) }.readUtf8() }.orEmpty()
                                Response.Builder()
                                    .request(req)
                                    .protocol(Protocol.HTTP_1_1)
                                    .code(200)
                                    .message("OK")
                                    .body("""{"text":"Relay transcript"}""".toResponseBody(jsonType))
                                    .build()
                            }
                            else -> error("Unexpected request: ${req.method} ${req.url}")
                        }
                    },
                )
                .build()

            val api = ApiClient("https://notes.example.com", "tok_test", http)
            val service = SpeechTranscriptionService(http) { api }
            val result = service.transcribeAudioFile(
                session = testSession,
                file = tempAudio,
                mimeType = "audio/mp4",
            )

            assertEquals("Relay transcript", result.text)
            assertTrue(result.usedRelay)
            assertEquals("https://whisper.example.com/v1/audio/transcriptions", relayTargetUrl)
            val headersJson = EdgeJson.parseToJsonElement(relayHeadersRaw).jsonObject
            assertEquals("Bearer sk-w2", headersJson["authorization"]!!.jsonPrimitive.content)
            val cType = headersJson["content-type"]!!.jsonPrimitive.content
            assertTrue(cType.startsWith("multipart/form-data; boundary="))
            assertTrue(relayBodyText.contains("whisper-large-v3"))
            assertTrue(relayBodyText.contains("name=\"file\""))
        } finally {
            tempAudio.delete()
        }
    }
}
