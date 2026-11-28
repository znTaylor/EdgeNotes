package com.nullptr.evernotes.data

import com.nullptr.evernotes.data.api.ApiClient
import com.nullptr.evernotes.data.api.AuthUser
import com.nullptr.evernotes.data.session.Session
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
import java.io.IOException
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class AuthRepositoryLocalSwitchTest {
    private val cloudSession = Session("https://notes.example.com", "tok_cloud_123", AuthUser("u1", "admin"))

    @Test
    fun switchToLocalSessionReturnsImmediatelyWithoutBlockingOnSlowCloudLogout() = runBlocking {
        val server = ServerSocket(0)
        val requestReceived = CountDownLatch(1)
        val allowServerResponse = CountDownLatch(1)
        val capturedRequest = AtomicReference<String>("")
        val serverThread = Thread {
            try {
                server.accept().use { socket ->
                    val reader = socket.getInputStream().bufferedReader()
                    val requestText = buildString {
                        while (true) {
                            val line = reader.readLine() ?: break
                            appendLine(line)
                            if (line.isEmpty()) break
                        }
                    }
                    capturedRequest.set(requestText)
                    requestReceived.countDown()
                    allowServerResponse.await(5, TimeUnit.SECONDS)
                    val body = """{"ok":true}"""
                    val response = buildString {
                        append("HTTP/1.1 200 OK\r\n")
                        append("Content-Type: application/json\r\n")
                        append("Content-Length: ${body.toByteArray().size}\r\n")
                        append("Connection: close\r\n\r\n")
                        append(body)
                    }
                    socket.getOutputStream().write(response.toByteArray())
                    socket.getOutputStream().flush()
                }
            } catch (_: Throwable) {
            }
        }
        serverThread.start()

        val bgJob = SupervisorJob()
        val bgScope = CoroutineScope(bgJob + Dispatchers.IO)
        val revokeJobRef = AtomicReference<Job?>(null)
        val events = mutableListOf<String>()
        var savedSession: Session? = null

        try {
            val localUrl = "http://127.0.0.1:${server.localPort}"
            val localCloudSession = cloudSession.copy(baseUrl = localUrl)
            val http = OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .build()

            val result = withTimeout(1_000) {
                AuthRepository.switchToLocalSession(
                    currentSession = localCloudSession,
                    cancelBackgroundSync = { events += "cancelSync" },
                    ensureLocalWorkspace = { events += "ensureWorkspace" },
                    clearRemoteCache = { events += "clearCache" },
                    saveSession = { session ->
                        events += "save:${session.scope}"
                        savedSession = session
                    },
                    revokeCloudAsync = { prev ->
                        events += "revoke:${prev.scope}"
                        revokeJobRef.set(
                            AuthRepository.revokeCloudSessionAsync(
                                session = prev,
                                clientFor = { s -> ApiClient(s.baseUrl, s.token, http) },
                                scope = bgScope,
                            ),
                        )
                    },
                )
            }

            assertTrue(result.isLocal)
            assertEquals(Session.local(), result)
            assertEquals(Session.local(), savedSession)
            assertEquals(
                listOf(
                    "cancelSync",
                    "ensureWorkspace",
                    "clearCache",
                    "save:${Session.LOCAL_SCOPE}",
                    "revoke:${localCloudSession.scope}",
                ),
                events,
            )

            // Prove switch completed BEFORE the server responded to /api/v1/auth/logout.
            assertTrue(requestReceived.await(3, TimeUnit.SECONDS))
            val revokeJob = revokeJobRef.get()!!
            assertTrue(revokeJob.isActive)
            assertTrue(capturedRequest.get().contains("POST /api/v1/auth/logout"))
            assertTrue(capturedRequest.get().contains("Authorization: Bearer tok_cloud_123"))

            allowServerResponse.countDown()
            withTimeout(3_000) { revokeJob.join() }
            assertTrue(revokeJob.isCompleted)
            assertFalse(revokeJob.isCancelled)
        } finally {
            allowServerResponse.countDown()
            bgJob.cancel()
            server.close()
            serverThread.join(1_000)
        }
    }

    @Test
    fun switchToLocalSessionSwallowsBestEffortLogoutNetworkAndServerErrorsWithNullScopeFallback() = runBlocking {
        val logoutAttempts = AtomicInteger(0)
        val http = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                logoutAttempts.incrementAndGet()
                if (logoutAttempts.get() == 1) {
                    throw IOException("offline")
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(500)
                    .message("Server Error")
                    .body("""{"error":{"code":"internal","message":"boom"}}""".toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        var revokeJob: Job? = null
        val first = AuthRepository.switchToLocalSession(
            currentSession = cloudSession,
            cancelBackgroundSync = {},
            ensureLocalWorkspace = {},
            clearRemoteCache = {},
            saveSession = {},
            revokeCloudAsync = { prev ->
                revokeJob = AuthRepository.revokeCloudSessionAsync(
                    session = prev,
                    clientFor = { s -> ApiClient(s.baseUrl, s.token, http) },
                    scope = null,
                )
            },
        )
        assertTrue(first.isLocal)
        withTimeout(2_000) { revokeJob!!.join() }
        assertEquals(1, logoutAttempts.get())

        val second = AuthRepository.switchToLocalSession(
            currentSession = cloudSession,
            cancelBackgroundSync = {},
            ensureLocalWorkspace = {},
            clearRemoteCache = {},
            saveSession = {},
            revokeCloudAsync = { prev ->
                revokeJob = AuthRepository.revokeCloudSessionAsync(
                    session = prev,
                    clientFor = { s -> ApiClient(s.baseUrl, s.token, http) },
                    scope = null,
                )
            },
        )
        assertTrue(second.isLocal)
        withTimeout(2_000) { revokeJob!!.join() }
        assertEquals(2, logoutAttempts.get())
    }

    @Test
    fun switchToLocalSessionSkipsCacheClearAndRevokeWhenAlreadyLocalOrUnauthenticated() = runBlocking {
        val cleared = AtomicBoolean(false)
        val revoked = AtomicBoolean(false)
        var saved: Session? = null

        val fromNull = AuthRepository.switchToLocalSession(
            currentSession = null,
            cancelBackgroundSync = {},
            ensureLocalWorkspace = {},
            clearRemoteCache = { cleared.set(true) },
            saveSession = { saved = it },
            revokeCloudAsync = { revoked.set(true) },
        )
        assertTrue(fromNull.isLocal)
        assertEquals(Session.local(), saved)
        assertFalse(cleared.get())
        assertFalse(revoked.get())

        val fromLocal = AuthRepository.switchToLocalSession(
            currentSession = Session.local(),
            cancelBackgroundSync = {},
            ensureLocalWorkspace = {},
            clearRemoteCache = { cleared.set(true) },
            saveSession = { saved = it },
            revokeCloudAsync = { revoked.set(true) },
        )
        assertTrue(fromLocal.isLocal)
        assertFalse(cleared.get())
        assertFalse(revoked.get())
    }

    @Test
    fun switchToLocalSessionPropagatesWorkspaceErrorBeforeClearingCacheOrSavingSession() {
        val cleared = AtomicBoolean(false)
        val saved = AtomicBoolean(false)
        val revoked = AtomicBoolean(false)

        val err = assertThrows(IllegalStateException::class.java) {
            runBlocking {
                AuthRepository.switchToLocalSession(
                    currentSession = cloudSession,
                    cancelBackgroundSync = {},
                    ensureLocalWorkspace = { throw IllegalStateException("disk full") },
                    clearRemoteCache = { cleared.set(true) },
                    saveSession = { saved.set(true) },
                    revokeCloudAsync = { revoked.set(true) },
                )
            }
        }
        assertEquals("disk full", err.message)
        assertFalse(cleared.get())
        assertFalse(saved.get())
        assertFalse(revoked.get())
    }

    @Test
    fun performLogoutClearsSessionImmediatelyAndPropagatesCancellationInAsyncRevoke() = runBlocking {
        val serverStarted = CompletableDeferred<Unit>()
        val server = ServerSocket(0)
        val serverThread = Thread {
            try {
                server.accept().use { socket ->
                    serverStarted.complete(Unit)
                    Thread.sleep(3_000)
                }
            } catch (_: Throwable) {
            }
        }
        serverThread.start()

        val bgJob = SupervisorJob()
        val bgScope = CoroutineScope(bgJob + Dispatchers.IO)
        val events = mutableListOf<String>()
        var revokeJob: Job? = null

        try {
            val localCloudSession = cloudSession.copy(baseUrl = "http://127.0.0.1:${server.localPort}")
            val http = OkHttpClient()
            AuthRepository.performLogout(
                currentSession = localCloudSession,
                cancelBackgroundSync = { events += "cancelSync" },
                clearSession = { events += "clearSession" },
                revokeCloudAsync = { session ->
                    events += "revokeAsync"
                    revokeJob = AuthRepository.revokeCloudSessionAsync(
                        session = session,
                        clientFor = { s -> ApiClient(s.baseUrl, s.token, http) },
                        scope = bgScope,
                    )
                },
            )
            assertEquals(listOf("cancelSync", "clearSession", "revokeAsync"), events)

            withTimeout(2_000) { serverStarted.await() }
            val job = revokeJob!!
            job.cancel(CancellationException("user left"))
            withTimeout(2_000) { job.join() }
            assertTrue(job.isCancelled)
        } finally {
            bgJob.cancel()
            server.close()
            serverThread.join(1_000)
        }
    }
}
