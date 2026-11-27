package com.nullptr.evernotes.data.api

import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ChunkedUploadTest {

    @Test
    fun uploadMemoResource_splitsIntoExactPartsAndCompletes() = runBlocking {
        val payload = ByteArray(25) { (it + 1).toByte() }
        val tempFile = File.createTempFile("chunk-test", ".bin").apply {
            writeBytes(payload)
            deleteOnExit()
        }

        val receivedParts = linkedMapOf<Int, ByteArray>()
        val seenRequests = mutableListOf<String>()

        val interceptor = Interceptor { chain ->
            val req = chain.request()
            seenRequests += "${req.method} ${req.url.encodedPath}"
            assertEquals("Bearer tok_secret", req.header("Authorization"))

            val jsonType = "application/json; charset=utf-8".toMediaType()
            val (code, body) = when {
                req.method == "POST" && req.url.encodedPath == "/api/v1/memos/memo_1/resource-uploads" -> {
                    201 to """{"upload":{"id":"up_1","resourceId":"res_99","partSize":10,"partCount":3,"byteSize":25,"expiresAt":"2026-12-01T00:00:00Z"}}"""
                }
                req.method == "PUT" && req.url.encodedPath.startsWith("/api/v1/resource-uploads/up_1/parts/") -> {
                    val partNum = req.url.encodedPath.substringAfterLast('/').toInt()
                    assertEquals("application/octet-stream", req.body?.contentType()?.toString())
                    val buf = Buffer()
                    req.body!!.writeTo(buf)
                    val bytes = buf.readByteArray()
                    assertEquals(req.body!!.contentLength(), bytes.size.toLong())
                    receivedParts[partNum] = bytes
                    200 to """{"part":{"partNumber":$partNum,"byteSize":${bytes.size}}}"""
                }
                req.method == "POST" && req.url.encodedPath == "/api/v1/resource-uploads/up_1/complete" -> {
                    201 to """{"resource":{"id":"res_99","memoId":"memo_1","kind":"attachment","mimeType":"application/pdf","filename":"doc.pdf","byteSize":25,"url":"/api/v1/resources/res_99/blob"}}"""
                }
                else -> 404 to """{"error":{"code":"not_found","message":"unexpected route"}}"""
            }

            Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("OK")
                .body(body.toResponseBody(jsonType))
                .build()
        }

        val client = ApiClient(
            baseUrl = "https://notes.example.com",
            token = "tok_secret",
            http = OkHttpClient.Builder().addInterceptor(interceptor).build(),
        )

        val progress = mutableListOf<Pair<Long, Long>>()
        val resource = client.uploadMemoResource(
            memoId = "memo_1",
            file = tempFile,
            filename = "doc.pdf",
            mimeType = "application/pdf",
        ) { up, total -> progress += up to total }

        assertEquals("res_99", resource.id)
        assertEquals(3, receivedParts.size)
        assertEquals(10, receivedParts[1]?.size)
        assertEquals(10, receivedParts[2]?.size)
        assertEquals(5, receivedParts[3]?.size)
        val reassembled = receivedParts[1]!! + receivedParts[2]!! + receivedParts[3]!!
        assertArrayEquals(payload, reassembled)
        assertEquals(listOf(10L to 25L, 20L to 25L, 25L to 25L), progress)
        assertEquals(
            listOf(
                "POST /api/v1/memos/memo_1/resource-uploads",
                "PUT /api/v1/resource-uploads/up_1/parts/1",
                "PUT /api/v1/resource-uploads/up_1/parts/2",
                "PUT /api/v1/resource-uploads/up_1/parts/3",
                "POST /api/v1/resource-uploads/up_1/complete",
            ),
            seenRequests,
        )
    }

    @Test
    fun uploadMemoResource_retriesTransientPartErrorAndAbortsOnFatalError() = runBlocking {
        val tempFile = File.createTempFile("chunk-retry", ".bin").apply {
            writeBytes(ByteArray(15) { 7 })
            deleteOnExit()
        }

        // Case A: transient 503 on part 2 recovers on attempt 2.
        var part2Calls = 0
        val retryClient = ApiClient(
            baseUrl = "https://notes.example.com",
            token = "tok",
            http = OkHttpClient.Builder().addInterceptor { chain ->
                val req = chain.request()
                val jsonType = "application/json; charset=utf-8".toMediaType()
                val (code, body) = when (req.url.encodedPath) {
                    "/api/v1/memos/m1/resource-uploads" ->
                        201 to """{"upload":{"id":"up_r","resourceId":"r1","partSize":10,"partCount":2,"byteSize":15}}"""
                    "/api/v1/resource-uploads/up_r/parts/1" ->
                        200 to """{"part":{"partNumber":1,"byteSize":10}}"""
                    "/api/v1/resource-uploads/up_r/parts/2" -> {
                        part2Calls++
                        if (part2Calls == 1) 503 to """{"error":{"code":"unavailable","message":"busy"}}"""
                        else 200 to """{"part":{"partNumber":2,"byteSize":5}}"""
                    }
                    "/api/v1/resource-uploads/up_r/complete" ->
                        201 to """{"resource":{"id":"r1","memoId":"m1","byteSize":15,"url":"/api/v1/resources/r1/blob"}}"""
                    else -> 404 to "{}"
                }
                Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(code).message("OK")
                    .body(body.toResponseBody(jsonType)).build()
            }.build(),
        )
        val okRes = retryClient.uploadMemoResource("m1", tempFile, "a.bin", "application/octet-stream")
        assertEquals("r1", okRes.id)
        assertEquals(2, part2Calls)

        // Case B: fatal 413 triggers DELETE abort and throws ApiException.
        var aborted = false
        val abortClient = ApiClient(
            baseUrl = "https://notes.example.com",
            token = "tok",
            http = OkHttpClient.Builder().addInterceptor { chain ->
                val req = chain.request()
                val jsonType = "application/json; charset=utf-8".toMediaType()
                val (code, body) = when {
                    req.method == "POST" && req.url.encodedPath == "/api/v1/memos/m1/resource-uploads" ->
                        201 to """{"upload":{"id":"up_abort","resourceId":"r2","partSize":10,"partCount":2,"byteSize":15}}"""
                    req.method == "PUT" && req.url.encodedPath == "/api/v1/resource-uploads/up_abort/parts/1" ->
                        413 to """{"error":{"code":"upload_too_large","message":"too big"}}"""
                    req.method == "DELETE" && req.url.encodedPath == "/api/v1/resource-uploads/up_abort" -> {
                        aborted = true
                        200 to """{"ok":true}"""
                    }
                    else -> 404 to "{}"
                }
                Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(code).message("OK")
                    .body(body.toResponseBody(jsonType)).build()
            }.build(),
        )

        var thrown: ApiException? = null
        try {
            abortClient.uploadMemoResource("m1", tempFile, "a.bin", "application/octet-stream")
        } catch (e: ApiException) {
            thrown = e
        }
        assertEquals(413, thrown?.status)
        assertTrue(aborted)
    }
}
