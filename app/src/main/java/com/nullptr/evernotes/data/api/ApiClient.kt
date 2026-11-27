package com.nullptr.evernotes.data.api

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.serializer
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

val EdgeJson: Json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = true
    coerceInputValues = true
}

/** API failure with the server's `{ "error": { code, message, details } }` envelope decoded. */
class ApiException(
    val status: Int,
    val code: String?,
    override val message: String,
    val mfaChallenge: MfaChallenge? = null,
    val retryAfterSeconds: Int? = null,
) : IOException(message) {
    val isUnauthorized get() = status == 401
    val isMfaRebindRequired get() = status == 403 && code == "mfa_rebind_required"
    val isRevisionConflict get() = code == "revision_conflict" || status == 409

    /** Server has no memo row for this id. Kept tight like the iOS client. */
    val isMemoNotFound: Boolean
        get() {
            val lower = message.trim().lowercase()
            val messageIsMemo = lower.startsWith("memo not found") ||
                (lower.contains("memo") && lower.contains("not found") &&
                    listOf("notebook", "resource", "revision", "workspace").none { lower.contains(it) })
            return status == 404 && (code == null || code == "not_found") && messageIsMemo
        }
}

/** Callbacks for session-level failures observed on business requests. */
interface SessionFailureListener {
    fun onUnauthorized()
    fun onMfaRebindRequired()
}

/**
 * Thin client for one EdgeEver instance. All calls send `Authorization: Bearer <token>`
 * when a token is set; the token is only ever sent to [baseUrl].
 */
class ApiClient(
    baseUrl: String,
    private val token: String?,
    private val http: OkHttpClient,
    private val failureListener: SessionFailureListener? = null,
) {
    val baseUrl: HttpUrl = normalizeBaseUrl(baseUrl).toHttpUrl()

    // Instance

    suspend fun health(): InstanceHealth = get("/api/health")

    // Auth

    suspend fun login(input: LoginInput): AuthSession =
        send("/api/v1/auth/login", "POST", input, notifyUnauthorized = false)

    suspend fun completeMfaLogin(input: LoginMfaInput): AuthSession =
        send("/api/v1/auth/login/mfa", "POST", input, notifyUnauthorized = false)

    suspend fun session(): AuthSession = get("/api/v1/auth/session")

    suspend fun logout() {
        send<Empty, OkResponse>("/api/v1/auth/logout", "POST", Empty, notifyUnauthorized = false)
    }

    // Sync

    suspend fun syncBootstrap(afterId: String?, limit: Int): SyncBootstrapPage {
        val query = buildList {
            add("limit" to limit.toString())
            if (!afterId.isNullOrEmpty()) {
                add("afterId" to afterId)
                add("includeMetadata" to "0")
            }
        }
        return get("/api/v1/sync/bootstrap", query)
    }

    suspend fun syncChanges(cursor: Long, limit: Int): SyncChangesPage =
        get("/api/v1/sync/changes", listOf("cursor" to cursor.toString(), "limit" to limit.toString()))

    // Notebooks

    suspend fun createNotebook(name: String, parentId: String?): Notebook =
        send<CreateNotebookBody, NotebookResponse>("/api/v1/notebooks", "POST", CreateNotebookBody(name, parentId)).notebook

    // Memos

    suspend fun createMemo(body: CreateMemoBody): MemoDetail =
        send<CreateMemoBody, MemoResponse>("/api/v1/memos", "POST", body).memo

    suspend fun updateMemo(id: String, body: UpdateMemoBody): MemoDetail =
        send<UpdateMemoBody, MemoResponse>("/api/v1/memos/${seg(id)}", "PATCH", body).memo

    suspend fun getMemo(id: String): MemoDetail =
        get<MemoResponse>("/api/v1/memos/${seg(id)}").memo

    suspend fun deleteMemo(id: String, permanent: Boolean = false) {
        val query = if (permanent) listOf("permanent" to "1") else emptyList()
        execute<OkResponse>(buildRequest("/api/v1/memos/${seg(id)}", "DELETE", query, null), serializer(), true)
    }

    suspend fun createEditSession(memoId: String): MemoEditSession =
        send<Empty, EditSessionResponse>("/api/v1/memos/${seg(memoId)}/edit-sessions", "POST", Empty).editSession

    // Resources

    /** True when [url] points at this instance, so it may carry the session token. */
    fun isSameOrigin(url: HttpUrl): Boolean =
        url.scheme == baseUrl.scheme && url.host == baseUrl.host && url.port == baseUrl.port

    /** Builds an authenticated GET for a resource on this instance. */
    fun resourceRequest(url: HttpUrl): Request {
        val builder = Request.Builder().url(url).get().header("Accept", "*/*")
        if (token != null && isSameOrigin(url)) builder.header("Authorization", "Bearer $token")
        return builder.build()
    }

    // Core

    @Serializable
    private object Empty

    private suspend inline fun <reified T> get(path: String, query: List<Pair<String, String>> = emptyList()): T =
        execute(buildRequest(path, "GET", query, null), serializer<T>(), true)

    private suspend inline fun <reified B, reified T> send(
        path: String,
        method: String,
        body: B,
        notifyUnauthorized: Boolean = true,
    ): T {
        val json = EdgeJson.encodeToString(serializer<B>(), body)
        return execute(
            buildRequest(path, method, emptyList(), json.toRequestBody(JSON_TYPE)),
            serializer<T>(),
            notifyUnauthorized,
        )
    }

    private fun buildRequest(
        path: String,
        method: String,
        query: List<Pair<String, String>>,
        body: RequestBody?,
    ): Request {
        val url = baseUrl.newBuilder().apply {
            encodedPath(baseUrl.encodedPath.trimEnd('/') + path)
            query.forEach { (k, v) -> addQueryParameter(k, v) }
        }.build()
        val builder = Request.Builder().url(url).header("Accept", "application/json")
        if (token != null) builder.header("Authorization", "Bearer $token")
        builder.method(method, body ?: if (method == "GET" || method == "DELETE") null else ByteArray(0).toRequestBody())
        return builder.build()
    }

    private suspend fun <T> execute(request: Request, deserializer: KSerializer<T>, notifyUnauthorized: Boolean): T {
        val response = http.newCall(request).await()
        response.use {
            val text = it.body.string()
            if (!it.isSuccessful) {
                val error = decodeError(it.code, text, it.header("Retry-After"))
                if (it.code == 401 && notifyUnauthorized) failureListener?.onUnauthorized()
                if (error.isMfaRebindRequired) failureListener?.onMfaRebindRequired()
                throw error
            }
            return try {
                EdgeJson.decodeFromString(deserializer, text)
            } catch (e: Exception) {
                throw ApiException(it.code, "invalid_response", "服务器返回了无法解析的数据：${e.message}")
            }
        }
    }

    companion object {
        private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()

        /** Trims, defaults to https://, and strips trailing slashes. */
        fun normalizeBaseUrl(input: String): String {
            var value = input.trim()
            if (!value.startsWith("http://", true) && !value.startsWith("https://", true)) {
                value = "https://$value"
            }
            return value.trimEnd('/')
        }

        private fun seg(value: String): String = HttpUrl.Builder()
            .scheme("https").host("x").addPathSegment(value).build().encodedPath.removePrefix("/")

        fun decodeError(status: Int, body: String, retryAfter: String?): ApiException {
            var code: String? = null
            var message: String? = null
            var challenge: MfaChallenge? = null
            runCatching {
                val error = EdgeJson.parseToJsonElement(body).jsonObject["error"]?.jsonObject
                code = error?.get("code")?.jsonPrimitive?.contentOrNull
                message = error?.get("message")?.jsonPrimitive?.contentOrNull
                if (code == "mfa_required") {
                    (error?.get("details") as? JsonObject)?.let {
                        challenge = EdgeJson.decodeFromJsonElement(MfaChallenge.serializer(), it)
                    }
                }
            }
            return ApiException(
                status = status,
                code = code,
                message = message ?: "HTTP $status",
                mfaChallenge = challenge,
                retryAfterSeconds = retryAfter?.trim()?.toIntOrNull(),
            )
        }
    }
}

/** Suspends until the call completes; cancels the call if the coroutine is cancelled. */
suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    enqueue(object : Callback {
        override fun onResponse(call: Call, response: Response) {
            cont.resume(response) { _, r, _ -> r.close() }
        }

        override fun onFailure(call: Call, e: IOException) {
            if (!cont.isCancelled) cont.resumeWithException(e)
        }
    })
    cont.invokeOnCancellation { runCatching { cancel() } }
}
