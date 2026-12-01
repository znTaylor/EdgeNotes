package com.nullptr.evernotes.data.api

import com.nullptr.evernotes.i18n.AppI18n
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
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
import okio.BufferedSink
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.UUID
import java.util.concurrent.TimeUnit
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

    suspend fun updateNotebook(id: String, body: UpdateNotebookBody): Notebook =
        send<UpdateNotebookBody, NotebookResponse>("/api/v1/notebooks/${seg(id)}", "PATCH", body).notebook

    suspend fun trashNotebook(id: String) {
        send<Empty, OkResponse>("/api/v1/notebooks/${seg(id)}/trash", "POST", Empty)
    }

    suspend fun deleteNotebook(id: String) {
        execute<OkResponse>(buildRequest("/api/v1/notebooks/${seg(id)}", "DELETE", emptyList(), null), serializer(), true)
    }

    // Memos

    suspend fun createMemo(body: CreateMemoBody): MemoDetail =
        send<CreateMemoBody, MemoResponse>("/api/v1/memos", "POST", body).memo

    suspend fun updateMemo(id: String, body: UpdateMemoBody): MemoDetail =
        send<UpdateMemoBody, MemoResponse>("/api/v1/memos/${seg(id)}", "PATCH", body).memo

    suspend fun getMemo(id: String, includeDeleted: Boolean = false): MemoDetail {
        val query = if (includeDeleted) listOf("includeDeleted" to "1") else emptyList()
        return get<MemoResponse>("/api/v1/memos/${seg(id)}", query).memo
    }

    suspend fun deleteMemo(id: String, permanent: Boolean = false) {
        val query = if (permanent) listOf("permanent" to "1") else emptyList()
        execute<OkResponse>(buildRequest("/api/v1/memos/${seg(id)}", "DELETE", query, null), serializer(), true)
    }

    suspend fun restoreMemo(id: String): MemoDetail =
        send<Empty, MemoResponse>("/api/v1/memos/${seg(id)}/restore", "POST", Empty).memo

    suspend fun emptyTrash(): Int =
        execute<EmptyTrashResponse>(
            buildRequest("/api/v1/memos/trash/empty", "DELETE", emptyList(), null),
            serializer(),
            true,
        ).deleted

    suspend fun listMemoRevisions(memoId: String, limit: Int = 50): List<MemoRevision> =
        get<RevisionsResponse>(
            "/api/v1/memos/${seg(memoId)}/revisions",
            listOf("limit" to limit.toString()),
        ).revisions

    suspend fun restoreMemoRevision(memoId: String, revisionId: String): MemoDetail =
        send<Empty, MemoResponse>(
            "/api/v1/memos/${seg(memoId)}/revisions/${seg(revisionId)}/restore",
            "POST",
            Empty,
        ).memo

    suspend fun createEditSession(memoId: String): MemoEditSession =
        send<Empty, EditSessionResponse>("/api/v1/memos/${seg(memoId)}/edit-sessions", "POST", Empty).editSession

    // Tags

    suspend fun listTags(): List<TagSummary> =
        get<TagsResponse>("/api/v1/tags").tags

    suspend fun renameTag(tag: String, newName: String) {
        send<RenameTagBody, OkResponse>("/api/v1/tags/${seg(tag)}", "PATCH", RenameTagBody(newName))
    }

    suspend fun deleteTag(tag: String) {
        execute<OkResponse>(buildRequest("/api/v1/tags/${seg(tag)}", "DELETE", emptyList(), null), serializer(), true)
    }

    // Templates

    suspend fun listTemplates(): List<MemoTemplate> =
        get<TemplatesResponse>("/api/v1/templates").templates

    suspend fun listTemplateGallery(locale: String = AppI18n.apiLocale): List<MemoTemplateGalleryEntry> =
        get<TemplateGalleryResponse>("/api/v1/templates/gallery", listOf("locale" to locale)).templates

    suspend fun createTemplate(body: CreateTemplateBody): MemoTemplate =
        send<CreateTemplateBody, TemplateResponse>("/api/v1/templates", "POST", body).template

    suspend fun useTemplate(templateId: String, notebookId: String, locale: String = AppI18n.apiLocale): MemoDetail =
        send<TemplateUseBody, MemoResponse>(
            "/api/v1/templates/${seg(templateId)}/use",
            "POST",
            TemplateUseBody(notebookId, locale),
        ).memo

    suspend fun deleteTemplate(templateId: String) {
        execute<OkResponse>(buildRequest("/api/v1/templates/${seg(templateId)}", "DELETE", emptyList(), null), serializer(), true)
    }

    // AI Assistant

    suspend fun getAiSettings(): AiSettingsResponse = get("/api/v1/ai/settings")

    suspend fun updateDefaultAiModel(modelConfigId: String?): AiSettingsResponse {
        val json = ExplicitNullJson.encodeToString(AiDefaultModelUpdateBody.serializer(), AiDefaultModelUpdateBody(modelConfigId))
        return execute(
            buildRequest("/api/v1/ai/default-model", "PUT", emptyList(), json.toRequestBody(JSON_TYPE)),
            AiSettingsResponse.serializer(),
            notifyUnauthorized = true,
        )
    }

    suspend fun listAiPrompts(locale: String = AppI18n.apiLocale): List<AiPromptTemplate> =
        get<AiPromptsResponse>("/api/v1/ai/prompts", listOf("locale" to locale)).prompts

    suspend fun prepareAiGeneration(body: AiGenerateBody): AiPreparedGeneration =
        send("/api/v1/ai/generate/prepare", "POST", body.sanitized())

    suspend fun prepareAiTagSuggestions(body: AiTagSuggestionsBody): AiPreparedTagSuggestions =
        send("/api/v1/ai/tag-suggestions/prepare", "POST", body.sanitized())

    /**
     * Reports limits learned from provider errors. Uses explicit nulls because the server
     * schema marks all capability token fields as required-nullable and strict.
     */
    suspend fun reportAiModelCapabilities(
        target: AiModelCapabilityTarget,
        report: AiCapabilityReportBody,
    ): Boolean = runCatching {
        val json = ExplicitNullJson.encodeToString(AiCapabilityReportBody.serializer(), report)
        val path = "/api/v1/ai/providers/${seg(target.providerConfigId)}/models/${seg(target.modelConfigId)}/capabilities"
        execute(
            buildRequest(path, "PUT", emptyList(), json.toRequestBody(JSON_TYPE)),
            kotlinx.serialization.json.JsonElement.serializer(),
            notifyUnauthorized = false,
        )
        true
    }.getOrDefault(false)

    /** Builds an authenticated POST request for `/api/v1/ai/provider-relay` fallback streaming. */
    fun buildProviderRelayRequest(
        targetUrl: String,
        headers: Map<String, String>,
        jsonBody: String,
    ): Request = buildProviderRelayRawRequest(
        targetUrl = targetUrl,
        headers = headers,
        body = jsonBody.toRequestBody(JSON_TYPE),
        accept = "text/event-stream",
    )

    /** Builds an authenticated POST request for `/api/v1/ai/provider-relay` supporting JSON or multipart bodies. */
    fun buildProviderRelayRawRequest(
        targetUrl: String,
        headers: Map<String, String>,
        body: RequestBody,
        accept: String = "application/json",
    ): Request {
        val url = baseUrl.newBuilder().apply {
            encodedPath(baseUrl.encodedPath.trimEnd('/') + "/api/v1/ai/provider-relay")
        }.build()
        val relayHeadersMap = LinkedHashMap<String, String>()
        headers.forEach { (key, value) ->
            val lower = key.lowercase()
            if (lower in RELAY_ALLOWED_HEADERS) relayHeadersMap[lower] = value
        }
        body.contentType()?.toString()?.let { ct ->
            relayHeadersMap.putIfAbsent("content-type", ct)
        }
        val relayHeadersJson = buildJsonObject {
            relayHeadersMap.forEach { (k, v) -> put(k, v) }
        }.toString()
        val builder = Request.Builder()
            .url(url)
            .header("Accept", accept)
            .header("x-edgeever-ai-method", "POST")
            .header("x-edgeever-ai-target", targetUrl)
            .header("x-edgeever-ai-headers", relayHeadersJson)
            .post(body)
        if (token != null) builder.header("Authorization", "Bearer $token")
        return builder.build()
    }

    // Memo public sharing

    suspend fun getMemoShare(memoId: String): MemoShare? =
        get<MemoShareResponse>("/api/v1/memos/${seg(memoId)}/share").share

    suspend fun createMemoShare(memoId: String): MemoShare =
        send<Empty, MemoShareResponse>("/api/v1/memos/${seg(memoId)}/share", "POST", Empty).share
            ?: throw ApiException(500, "invalid_response", AppI18n.t("服务器未返回分享信息", "The server did not return share info"))

    suspend fun updateMemoShare(memoId: String, patch: JsonObject): MemoShare =
        execute(
            buildRequest("/api/v1/memos/${seg(memoId)}/share", "PATCH", emptyList(), patch.toString().toRequestBody(JSON_TYPE)),
            MemoShareResponse.serializer(),
            notifyUnauthorized = true,
        ).share ?: throw ApiException(500, "invalid_response", AppI18n.t("服务器未返回分享信息", "The server did not return share info"))

    suspend fun revokeMemoShare(memoId: String) {
        execute(
            buildRequest("/api/v1/memos/${seg(memoId)}/share", "DELETE", emptyList(), null),
            OkResponse.serializer(),
            notifyUnauthorized = true,
        )
    }

    // AI Prompt templates management

    suspend fun createAiPrompt(body: AiPromptCreateBody): AiPromptTemplate =
        send<AiPromptCreateBody, AiPromptResponse>("/api/v1/ai/prompts", "POST", body).prompt

    suspend fun updateAiPrompt(id: String, patch: JsonObject): AiPromptTemplate =
        execute(
            buildRequest("/api/v1/ai/prompts/${seg(id)}", "PATCH", emptyList(), patch.toString().toRequestBody(JSON_TYPE)),
            AiPromptResponse.serializer(),
            notifyUnauthorized = true,
        ).prompt

    suspend fun deleteAiPrompt(id: String) {
        execute(
            buildRequest("/api/v1/ai/prompts/${seg(id)}", "DELETE", emptyList(), null),
            OkResponse.serializer(),
            notifyUnauthorized = true,
        )
    }

    suspend fun restoreDefaultAiPrompts(locale: String = AppI18n.apiLocale): AiPromptRestoreDefaultsResponse =
        execute(
            buildRequest(
                path = "/api/v1/ai/prompts/restore-defaults",
                method = "POST",
                query = listOf("locale" to locale),
                body = "{}".toRequestBody(JSON_TYPE),
            ),
            AiPromptRestoreDefaultsResponse.serializer(),
            notifyUnauthorized = true,
        )

    // Speech transcription

    suspend fun getAiTranscriptionSettings(): AiTranscriptionSettingsResponse =
        get("/api/v1/ai/transcription-settings")

    suspend fun getAiTranscriptionDirectCredential(providerId: String): String =
        send<Empty, AiDirectCredentialResponse>(
            "/api/v1/ai/transcription-providers/${seg(providerId)}/direct-credential",
            "POST",
            Empty,
        ).apiKey

    suspend fun prepareNoteResourceTranscription(memoId: String, resourceId: String): NoteResourceTranscriptionTarget =
        send<Empty, NoteResourceTranscriptionTarget>(
            "/api/v1/memos/${seg(memoId)}/resources/${seg(resourceId)}/transcription-target",
            "POST",
            Empty,
        )

    // AI Companion

    suspend fun listCompanionTurns(threadId: String? = null): List<CompanionTurn> {
        val query = threadId?.takeIf { it.isNotBlank() }?.let { listOf("threadId" to it) } ?: emptyList()
        return get<CompanionTurnsResponse>("/api/v1/companion/turns", query).turns
    }

    suspend fun clearCompanionHistory() {
        execute(
            buildRequest("/api/v1/companion/history", "DELETE", emptyList(), null),
            OkResponse.serializer(),
            notifyUnauthorized = true,
        )
    }

    suspend fun prepareCompanionTurn(body: CompanionTurnInput): CompanionPreparedTurn =
        send("/api/v1/companion/turns/prepare", "POST", body)

    suspend fun resumeCompanionTurn(turnId: String, answers: List<CompanionAnswer>? = null): CompanionPreparedTurn =
        send(
            "/api/v1/companion/turns/${seg(turnId)}/resume/prepare",
            "POST",
            CompanionTurnResumeBody(answers),
        )

    suspend fun executeCompanionTool(turnId: String, body: CompanionToolExecuteBody): CompanionToolExecuteResponse =
        send("/api/v1/companion/turns/${seg(turnId)}/tools", "POST", body)

    suspend fun checkpointCompanionTurn(turnId: String, body: CompanionTurnCheckpointBody) {
        send<CompanionTurnCheckpointBody, OkResponse>("/api/v1/companion/turns/${seg(turnId)}/checkpoint", "POST", body)
    }

    suspend fun completeCompanionTurn(turnId: String, body: CompanionTurnCompleteBody): CompanionTurn =
        send<CompanionTurnCompleteBody, CompanionTurnResponse>("/api/v1/companion/turns/${seg(turnId)}/complete", "POST", body).turn

    suspend fun cancelCompanionTurn(turnId: String) {
        send<Empty, OkResponse>("/api/v1/companion/turns/${seg(turnId)}/cancel", "POST", Empty)
    }

    suspend fun listCompanionMemories(): List<CompanionMemory> =
        get<CompanionMemoriesResponse>("/api/v1/companion/memories").memories

    suspend fun saveCompanionMemory(content: String, sourceTurnId: String? = null): CompanionMemory =
        send<CompanionMemoryCreateBody, CompanionMemoryResponse>(
            "/api/v1/companion/memories",
            "POST",
            CompanionMemoryCreateBody(content, sourceTurnId),
        ).memory

    suspend fun deleteCompanionMemory(id: String, version: Int) {
        execute(
            buildRequest(
                "/api/v1/companion/memories/${seg(id)}",
                "DELETE",
                listOf("version" to version.toString()),
                null,
            ),
            OkResponse.serializer(),
            notifyUnauthorized = true,
        )
    }

    suspend fun listCompanionActions(): List<CompanionAction> =
        get<CompanionActionsResponse>("/api/v1/companion/actions").actions

    suspend fun applyCompanionAction(id: String): CompanionAction =
        send<Empty, CompanionActionResponse>("/api/v1/companion/actions/${seg(id)}/apply", "POST", Empty).action

    suspend fun dismissCompanionAction(id: String): CompanionAction =
        send<Empty, CompanionActionResponse>("/api/v1/companion/actions/${seg(id)}/dismiss", "POST", Empty).action

    // Resources

    data class DownloadedResource(
        val file: File,
        val mimeType: String,
        val byteSize: Long,
    )

    /** True when [url] points at this instance, so it may carry the session token. */
    fun isSameOrigin(url: HttpUrl): Boolean =
        url.scheme == baseUrl.scheme && url.host == baseUrl.host && url.port == baseUrl.port

    /** Builds an authenticated GET for a resource on this instance. */
    fun resourceRequest(url: HttpUrl): Request {
        val builder = Request.Builder().url(url).get().header("Accept", "*/*")
        if (token != null && isSameOrigin(url)) builder.header("Authorization", "Bearer $token")
        return builder.build()
    }

    /**
     * Uploads a file to a memo via the server's resumable multipart upload endpoints:
     * POST `/api/v1/memos/:id/resource-uploads` -> PUT parts -> POST complete.
     * Streams each slice directly from disk in 64 KiB chunks so large attachments fit in low memory.
     */
    suspend fun uploadMemoResource(
        memoId: String,
        file: File,
        filename: String,
        mimeType: String,
        onProgress: (uploadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): Resource {
        require(file.isFile && file.length() > 0L) { AppI18n.t("待上传的文件不存在或为空", "The file to upload does not exist or is empty") }
        val totalBytes = file.length()
        val cleanName = filename.trim().ifEmpty { "attachment" }
        val cleanMime = mimeType.trim().ifEmpty { "application/octet-stream" }

        val upload = send<StartResourceUploadBody, ResourceUploadResponse>(
            path = "/api/v1/memos/${seg(memoId)}/resource-uploads",
            method = "POST",
            body = StartResourceUploadBody(cleanName, cleanMime, totalBytes),
        ).upload
        if (upload.partSize <= 0L || upload.partCount <= 0) {
            throw ApiException(500, "invalid_upload_session", AppI18n.t("服务器返回了无效的分片配置", "The server returned an invalid upload part configuration"))
        }

        val uploadHttp = http.newBuilder()
            .writeTimeout(180, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .build()

        try {
            for (partNumber in 1..upload.partCount) {
                val start = (partNumber - 1L) * upload.partSize
                val partLen = minOf(upload.partSize, totalBytes - start)
                if (partLen <= 0L) break

                var attempt = 0
                while (true) {
                    try {
                        val partRequest = buildRequest(
                            path = "/api/v1/resource-uploads/${seg(upload.id)}/parts/$partNumber",
                            method = "PUT",
                            query = emptyList(),
                            body = FileSliceRequestBody(file, start, partLen),
                        )
                        execute(partRequest, ResourceUploadPartResponse.serializer(), true, uploadHttp)
                        onProgress(minOf(start + partLen, totalBytes), totalBytes)
                        break
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        attempt += 1
                        val retryable = when (e) {
                            is ApiException -> e.status == 408 || e.status == 429 || e.status >= 500
                            is IOException -> true
                            else -> false
                        }
                        if (!retryable || attempt >= 3) throw e
                        delay(attempt * 300L)
                    }
                }
            }

            val completeRequest = buildRequest(
                path = "/api/v1/resource-uploads/${seg(upload.id)}/complete",
                method = "POST",
                query = emptyList(),
                body = "{}".toRequestBody(JSON_TYPE),
            )
            return execute(completeRequest, ResourceResponse.serializer(), true, uploadHttp).resource
        } catch (t: Throwable) {
            withContext(NonCancellable) {
                runCatching { abortResourceUpload(upload.id) }
            }
            throw t
        }
    }

    private suspend fun abortResourceUpload(uploadId: String) {
        val request = buildRequest(
            path = "/api/v1/resource-uploads/${seg(uploadId)}",
            method = "DELETE",
            query = emptyList(),
            body = null,
        )
        execute(request, OkResponse.serializer(), notifyUnauthorized = false)
    }

    suspend fun renameResource(id: String, filename: String): Resource =
        send<RenameResourceBody, ResourceResponse>(
            path = "/api/v1/resources/${seg(id)}",
            method = "PATCH",
            body = RenameResourceBody(filename),
        ).resource

    suspend fun deleteResource(id: String) {
        execute(
            buildRequest("/api/v1/resources/${seg(id)}", "DELETE", emptyList(), null),
            OkResponse.serializer(),
            notifyUnauthorized = true,
        )
    }

    /** Streams a resource directly to [destination] on disk without buffering the full file in RAM. */
    suspend fun downloadResourceToFile(
        url: HttpUrl,
        destination: File,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): DownloadedResource = withContext(Dispatchers.IO) {
        destination.parentFile?.mkdirs()
        val tempFile = File(destination.parentFile, "${destination.name}.tmp.${UUID.randomUUID()}")
        val sameOrigin = isSameOrigin(url)
        val response = http.newCall(resourceRequest(url)).await()
        try {
            response.use { res ->
                if (!res.isSuccessful) {
                    val text = runCatching { res.body.string() }.getOrDefault("")
                    val error = decodeError(res.code, text, res.header("Retry-After"))
                    if (res.code == 401 && sameOrigin) failureListener?.onUnauthorized()
                    if (error.isMfaRebindRequired && sameOrigin) failureListener?.onMfaRebindRequired()
                    throw error
                }
                val body = res.body
                val totalBytes = body.contentLength()
                val mimeType = res.header("Content-Type")
                    ?.substringBefore(';')
                    ?.trim()
                    ?.lowercase()
                    ?.takeIf { it.isNotBlank() }
                    ?: "application/octet-stream"

                var downloaded = 0L
                val buffer = ByteArray(STREAM_BUFFER_BYTES)
                body.byteStream().use { input ->
                    tempFile.outputStream().use { output ->
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            onProgress(downloaded, totalBytes)
                        }
                    }
                }
                if (destination.exists()) destination.delete()
                if (!tempFile.renameTo(destination)) {
                    tempFile.copyTo(destination, overwrite = true)
                    tempFile.delete()
                }
                DownloadedResource(file = destination, mimeType = mimeType, byteSize = downloaded)
            }
        } catch (t: Throwable) {
            tempFile.delete()
            throw t
        }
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

    private suspend fun <T> execute(
        request: Request,
        deserializer: KSerializer<T>,
        notifyUnauthorized: Boolean,
        client: OkHttpClient = http,
    ): T {
        val response = client.newCall(request).await()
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
                throw ApiException(
                    it.code,
                    "invalid_response",
                    AppI18n.t("服务器返回了无法解析的数据：${e.message}", "The server returned unparseable data: ${e.message}"),
                )
            }
        }
    }

    private class FileSliceRequestBody(
        private val file: File,
        private val offset: Long,
        private val length: Long,
    ) : RequestBody() {
        override fun contentType() = OCTET_STREAM_TYPE
        override fun contentLength() = length

        override fun writeTo(sink: BufferedSink) {
            val buffer = ByteArray(STREAM_BUFFER_BYTES)
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(offset)
                var remaining = length
                while (remaining > 0L) {
                    val toRead = minOf(remaining, buffer.size.toLong()).toInt()
                    val read = raf.read(buffer, 0, toRead)
                    if (read <= 0) throw IOException(AppI18n.t("文件在上传过程中发生变化", "The file changed while uploading"))
                    sink.write(buffer, 0, read)
                    remaining -= read
                }
            }
        }
    }

    companion object {
        private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
        private val OCTET_STREAM_TYPE = "application/octet-stream".toMediaType()
        private const val STREAM_BUFFER_BYTES = 64 * 1024

        private val ExplicitNullJson: Json = Json {
            ignoreUnknownKeys = true
            explicitNulls = true
            encodeDefaults = true
        }

        private val RELAY_ALLOWED_HEADERS = setOf(
            "authorization",
            "x-api-key",
            "x-goog-api-key",
            "content-type",
            "accept",
            "anthropic-version",
            "anthropic-beta",
            "anthropic-dangerous-direct-browser-access",
            "http-referer",
            "x-title",
        )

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
