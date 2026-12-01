package com.nullptr.evernotes.data.ai

import com.nullptr.evernotes.data.api.ApiClient
import com.nullptr.evernotes.data.api.ApiException
import com.nullptr.evernotes.data.api.EdgeJson
import com.nullptr.evernotes.data.api.await
import com.nullptr.evernotes.data.session.Session
import com.nullptr.evernotes.i18n.AppI18n
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

data class TranscriptionResult(
    val text: String,
    val usedRelay: Boolean,
)

/**
 * Direct speech-to-text transcription client targeting OpenAI-compatible `/audio/transcriptions`
 * endpoints (e.g., Whisper), falling back to `/api/v1/ai/provider-relay` if direct connection fails.
 */
class SpeechTranscriptionService(
    baseHttp: OkHttpClient,
    private val clientFor: (Session) -> ApiClient,
) {
    private val speechHttp: OkHttpClient = baseHttp.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(180, TimeUnit.SECONDS)
        .build()

    suspend fun transcribeAudioFile(
        session: Session,
        file: File,
        mimeType: String = "audio/mp4",
    ): TranscriptionResult {
        require(file.isFile && file.length() > 0L) { AppI18n.t("录音文件为空或不存在", "Recording file is empty or does not exist") }
        val api = clientFor(session)
        val settings = api.getAiTranscriptionSettings()
        val provider = settings.providers.firstOrNull { p ->
            p.isEnabled && p.hasApiKey && !p.credentialsUnavailable && p.models.any { it.id == settings.defaultModelId }
        }
        val model = provider?.models?.firstOrNull { it.id == settings.defaultModelId }
        if (!settings.enabled || provider == null || model == null) {
            throw ApiException(
                status = 409,
                code = "ai_transcription_not_configured",
                message = AppI18n.t(
                    "尚未在 EdgeEver 网页端配置可用的语音识别模型",
                    "No speech transcription model is configured on EdgeEver web yet",
                ),
            )
        }
        val apiKey = api.getAiTranscriptionDirectCredential(provider.id)
        return postTranscription(
            apiClient = api,
            baseUrl = provider.baseUrl,
            modelId = model.modelId,
            apiKey = apiKey,
            file = file,
            mimeType = mimeType,
        )
    }

    suspend fun transcribeNoteResource(
        session: Session,
        memoId: String,
        resourceId: String,
        localFile: File,
        mimeType: String,
    ): TranscriptionResult {
        require(localFile.isFile && localFile.length() > 0L) { AppI18n.t("附件文件为空或不可读", "Attachment file is empty or unreadable") }
        val api = clientFor(session)
        val target = api.prepareNoteResourceTranscription(memoId, resourceId)
        return postTranscription(
            apiClient = api,
            baseUrl = target.baseUrl,
            modelId = target.modelId,
            apiKey = target.apiKey,
            file = localFile,
            mimeType = mimeType,
        )
    }

    private suspend fun postTranscription(
        apiClient: ApiClient,
        baseUrl: String,
        modelId: String,
        apiKey: String,
        file: File,
        mimeType: String,
    ): TranscriptionResult = withContext(Dispatchers.IO) {
        val cleanBase = baseUrl.trim().trimEnd('/')
        val targetUrl = "$cleanBase/audio/transcriptions"
        val parsed = targetUrl.toHttpUrlOrNull()
            ?: throw ApiException(502, "ai_transcription_failed", AppI18n.t("语音识别服务地址无效", "Invalid speech transcription service URL"))

        fun buildMultipartBody(): MultipartBody = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("model", modelId)
            .addFormDataPart("file", file.name, file.asRequestBody(mimeType.toMediaType()))
            .build()

        var usedRelay = false
        val bodyForDirect = buildMultipartBody()
        val directRequest = Request.Builder()
            .url(parsed)
            .header("Authorization", "Bearer $apiKey")
            .header("Accept", "application/json")
            .post(bodyForDirect)
            .build()

        val response = try {
            speechHttp.newCall(directRequest).await()
        } catch (c: CancellationException) {
            throw c
        } catch (_: IOException) {
            usedRelay = true
            val bodyForRelay = buildMultipartBody()
            val relayReq = apiClient.buildProviderRelayRawRequest(
                targetUrl = targetUrl,
                headers = mapOf(
                    "authorization" to "Bearer $apiKey",
                    "accept" to "application/json",
                ),
                body = bodyForRelay,
                accept = "application/json",
            )
            speechHttp.newCall(relayReq).await()
        }

        val cancelReg: kotlinx.coroutines.DisposableHandle? =
            currentCoroutineContext()[Job]?.invokeOnCompletion { runCatching { response.close() } }
        try {
            response.use { res ->
                val raw = runCatching { res.body.string() }.getOrDefault("")
                if (res.code in 300..399) {
                    throw ApiException(
                        res.code,
                        "ai_transcription_failed",
                        AppI18n.t("语音服务返回重定向 (HTTP ${res.code})", "Speech service returned a redirect (HTTP ${res.code})"),
                    )
                }
                if (!res.isSuccessful) {
                    throw ApiException(
                        status = res.code,
                        code = "ai_transcription_failed",
                        message = AiDirectClient.redactError(AiDirectClient.extractProviderErrorMessage(raw, res.code)),
                    )
                }
                val text = runCatching {
                    EdgeJson.parseToJsonElement(raw).jsonObject["text"]?.jsonPrimitive?.contentOrNull?.trim()
                }.getOrNull().orEmpty()
                if (text.isEmpty()) {
                    throw ApiException(
                        502,
                        "ai_transcription_failed",
                        AppI18n.t("语音识别服务未返回有效文字内容", "Speech transcription service returned no valid text"),
                    )
                }
                TranscriptionResult(text = text, usedRelay = usedRelay)
            }
        } finally {
            cancelReg?.dispose()
        }
    }

    companion object {
        private val SUPPORTED_EXTENSIONS = setOf(
            "flac", "mp3", "mp4", "mpeg", "mpga", "m4a", "ogg", "wav", "webm",
        )

        fun isTranscribableAttachment(filename: String?, mimeType: String?): Boolean {
            val ext = filename?.substringAfterLast('.', "")?.trim()?.lowercase().orEmpty()
            if (ext !in SUPPORTED_EXTENSIONS) return false
            val mime = mimeType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
            if (mime.isEmpty() || mime == "application/octet-stream") return true
            return mime.startsWith("audio/") || mime == "video/mp4" || mime == "video/webm"
        }
    }
}
