package com.nullptr.evernotes.data

import com.nullptr.evernotes.AppContainer
import com.nullptr.evernotes.data.api.ApiClient
import com.nullptr.evernotes.data.api.ApiException
import com.nullptr.evernotes.data.api.AuthUser
import com.nullptr.evernotes.data.session.Session
import com.nullptr.evernotes.data.sync.SyncCoordinator
import com.nullptr.evernotes.editor.ResourceCache
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

class LocalModeIsolationTest {
    @Test
    fun resolveUrlOrNullAllowsExternalHttpWithoutClientAndRejectsRelativeApiPaths() {
        assertEquals(
            "https://cdn.example.com/pic.png",
            ResourceCache.resolveUrlOrNull(null, "https://cdn.example.com/pic.png")?.toString(),
        )
        assertNull(ResourceCache.resolveUrlOrNull(null, "/api/v1/resources/abc/blob"))
        assertNull(ResourceCache.resolveUrlOrNull(null, "not-a-url"))
    }

    @Test
    fun resolveUrlOrNullHandlesBlankNonHttpSchemesAndCloudRelativePaths() {
        assertNull(ResourceCache.resolveUrlOrNull(null, ""))
        assertNull(ResourceCache.resolveUrlOrNull(null, "   "))
        assertNull(ResourceCache.resolveUrlOrNull(null, "ftp://cdn.example.com/pic.png"))
        assertNull(ResourceCache.resolveUrlOrNull(null, "file:///etc/passwd"))
        assertEquals(
            "http://cdn.example.com/a.jpg",
            ResourceCache.resolveUrlOrNull(null, "  HTTP://cdn.example.com/a.jpg  ")?.toString(),
        )

        val cloudClient = ApiClient("https://notes.example.com", "tok_secret", OkHttpClient())
        assertEquals(
            "https://notes.example.com/api/v1/resources/abc/blob",
            ResourceCache.resolveUrlOrNull(cloudClient, "/api/v1/resources/abc/blob")?.toString(),
        )
        assertEquals(
            "https://cdn.example.com/pic.png",
            ResourceCache.resolveUrlOrNull(cloudClient, "https://cdn.example.com/pic.png")?.toString(),
        )
        assertNull(ResourceCache.resolveUrlOrNull(cloudClient, "   "))
    }

    @Test
    fun downloadAnonymousToFileSniffsGenericMimeAndSendsNoAuthHeader() {
        val tempDir = Files.createTempDirectory("local_res_ok").toFile()
        try {
            var seenAuthHeader: String? = "unexpected"
            val pngBytes = byteArrayOf(
                0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
                0x00, 0x00, 0x00, 0x0D,
            )
            val http = OkHttpClient.Builder()
                .addInterceptor(Interceptor { chain ->
                    val req = chain.request()
                    seenAuthHeader = req.header("Authorization")
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .header("Content-Type", "application/octet-stream")
                        .body(pngBytes.toResponseBody("application/octet-stream".toMediaType()))
                        .build()
                })
                .build()

            val url = ResourceCache.resolveUrlOrNull(null, "https://cdn.example.com/pic.png")!!
            val dest = File(tempDir, "dl-test")
            val downloaded = ResourceCache.downloadAnonymousToFile(http, url, dest)
            val resolvedMime = ResourceCache.resolveMimeType(downloaded.mimeType, downloaded.file)

            assertNull(seenAuthHeader)
            assertTrue(dest.isFile)
            assertEquals(pngBytes.size.toLong(), downloaded.byteSize)
            assertEquals("image/png", resolvedMime)
            assertEquals(listOf("dl-test"), tempDir.list()?.toList())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun downloadAnonymousToFileThrowsOnNon2xxAndLeavesNoTempFile() {
        val tempDir = Files.createTempDirectory("local_res_err").toFile()
        try {
            var responseClosed = false
            val http = OkHttpClient.Builder()
                .addInterceptor(Interceptor { chain ->
                    val body = object : okhttp3.ResponseBody() {
                        override fun contentType() = "text/plain".toMediaType()
                        override fun contentLength() = 9L
                        override fun source() = okio.Buffer().writeUtf8("not found")
                        override fun close() {
                            responseClosed = true
                            super.close()
                        }
                    }
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(404)
                        .message("Not Found")
                        .body(body)
                        .build()
                })
                .build()

            val url = ResourceCache.resolveUrlOrNull(null, "https://cdn.example.com/missing.png")!!
            val dest = File(tempDir, "dl-missing")

            assertThrows(IOException::class.java) {
                ResourceCache.downloadAnonymousToFile(http, url, dest)
            }
            assertTrue(responseClosed)
            assertFalse(dest.exists())
            assertEquals(emptyList<String>(), tempDir.list()?.toList().orEmpty())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun appContainerCreateCloudClientFailsFastForLocalSession() {
        val err = assertThrows(IllegalStateException::class.java) {
            AppContainer.createCloudClient(Session.local(), OkHttpClient())
        }
        assertEquals("本地模式不连接远程服务器", err.message)

        val cloud = Session("https://notes.example.com", "tok", AuthUser("u1", "admin"))
        val client = AppContainer.createCloudClient(cloud, OkHttpClient())
        assertEquals("https://notes.example.com/", client.baseUrl.toString())
    }

    @Test
    fun syncCoordinatorSkipsSyncForNullAndLocalSessions() {
        assertTrue(SyncCoordinator.shouldSkipSync(null))
        assertTrue(SyncCoordinator.shouldSkipSync(Session.local()))
        assertFalse(
            SyncCoordinator.shouldSkipSync(
                Session("https://notes.example.com", "tok", AuthUser("u1", "admin")),
            ),
        )
    }

    @Test
    fun syncCoordinatorSuppressesBackgroundRetryInLocalOrSignedOutSession() {
        val cloud = Session("https://notes.example.com", "tok", AuthUser("u1", "admin"))
        val ioErr = IOException("network reset")
        val apiErr = ApiException(500, "internal", "boom")

        assertFalse(SyncCoordinator.shouldScheduleBackgroundRetry(Session.local(), ioErr))
        assertFalse(SyncCoordinator.shouldScheduleBackgroundRetry(Session.local(), null))
        assertFalse(SyncCoordinator.shouldScheduleBackgroundRetry(null, ioErr))
        assertFalse(SyncCoordinator.shouldScheduleBackgroundRetry(null, null))
        assertTrue(SyncCoordinator.shouldScheduleBackgroundRetry(cloud, ioErr))
        assertTrue(SyncCoordinator.shouldScheduleBackgroundRetry(cloud, null))
        assertFalse(SyncCoordinator.shouldScheduleBackgroundRetry(cloud, apiErr))
        assertFalse(SyncCoordinator.shouldScheduleBackgroundRetry(cloud, IllegalStateException("bad")))
    }
}
