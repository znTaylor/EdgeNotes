package com.nullptr.evernotes.data.api

import com.nullptr.evernotes.i18n.AppI18n
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// Wire types for the EdgeEver REST API (/api/v1). Field names match the server JSON.
// Mirrors apps/ios/EdgeEver/Data/Models/Models.swift in the upstream repository.

@Serializable
data class AuthUser(
    val id: String,
    val username: String,
    val displayName: String? = null,
    val role: String = "member",
)

@Serializable
data class AuthSession(
    val authRequired: Boolean = true,
    val authenticated: Boolean = false,
    val demoMode: Boolean = false,
    val user: AuthUser? = null,
    val sessionToken: String? = null,
    /** True only for a restricted session created with a TOTP recovery code. */
    val mfaRebindRequired: Boolean? = null,
)

@Serializable
data class LoginInput(
    val username: String,
    val password: String,
    val deviceId: String,
    val locale: String? = null,
)

@Serializable
data class LoginMfaInput(
    val challengeToken: String,
    val code: String? = null,
    val recoveryCode: String? = null,
    val deviceId: String,
)

@Serializable
data class MfaChallenge(
    val challengeToken: String,
    val expiresAt: String,
    val methods: List<String> = emptyList(),
)

@Serializable
data class InstanceHealth(
    val ok: Boolean = false,
    val name: String = "",
    val runtime: String? = null,
    val build: String? = null,
)

@Serializable
data class Notebook(
    val id: String,
    val parentId: String? = null,
    val name: String,
    val slug: String? = null,
    val icon: String? = null,
    val color: String? = null,
    /** Can be a millisecond timestamp on real instances, so it must be 64-bit. */
    val sortOrder: Long = 0,
    val memoCount: Int = 0,
    val lastMemoUpdatedAt: String? = null,
    val createdAt: String = "",
    val updatedAt: String = "",
)

fun Notebook.isInbox(): Boolean = slug == "inbox" || id == "nb_inbox" || id.endsWith("_inbox")

@Serializable
data class MemoDetail(
    val id: String,
    val notebookId: String,
    val title: String? = null,
    val excerpt: String = "",
    val tags: List<String> = emptyList(),
    val isPinned: Boolean = false,
    val isArchived: Boolean = false,
    val isDeleted: Boolean = false,
    val revision: Int = 0,
    val createdAt: String,
    val updatedAt: String,
    val deletedAt: String? = null,
    val contentJson: JsonElement = EMPTY_DOC,
    val contentMarkdown: String = "",
    val contentText: String = "",
    val contentHash: String = "",
    val sourceMemoIds: List<String> = emptyList(),
    val mergeSourceCount: Int = 0,
    val mergedIntoMemoId: String? = null,
) {
    companion object {
        val EMPTY_DOC: JsonObject = buildJsonObject {
            put("type", "doc")
            put("content", buildJsonArray { add(buildJsonObject { put("type", "paragraph") }) })
        }
    }
}

@Serializable
data class MemoEditSession(
    val id: String,
    val memoId: String,
    val baseRevision: Int,
    val baseContentHash: String,
    val expiresAt: String = "",
)

@Serializable
data class SyncBootstrapPage(
    val notebooks: List<Notebook> = emptyList(),
    val memos: List<MemoDetail> = emptyList(),
    val snapshotCursor: Long = 0,
    val syncIdentity: String? = null,
    val totalCount: Int? = null,
    val nextAfterId: String? = null,
)

@Serializable
data class SyncChange(
    val cursor: Long,
    val entityType: String,
    val entityId: String,
    val operation: String,
    val notebook: Notebook? = null,
    val memo: MemoDetail? = null,
)

@Serializable
data class SyncChangesPage(
    val changes: List<SyncChange> = emptyList(),
    val cursor: Long,
    val hasMore: Boolean = false,
    val serverCursor: Long? = null,
    val syncIdentity: String? = null,
)

// Envelopes

@Serializable
data class MemoResponse(val memo: MemoDetail)

@Serializable
data class NotebookResponse(val notebook: Notebook)

@Serializable
data class EditSessionResponse(val editSession: MemoEditSession)

@Serializable
data class OkResponse(val ok: Boolean = true)

// Request bodies

@Serializable
data class CreateNotebookBody(val name: String, val parentId: String? = null)

@Serializable
data class CreateMemoBody(
    val notebookId: String,
    val title: String? = null,
    val contentMarkdown: String? = null,
    val contentJson: JsonElement? = null,
    val tags: List<String>? = null,
    val createdAt: String? = null,
    val updatedAt: String? = null,
)

@Serializable
data class UpdateMemoBody(
    val expectedRevision: Int? = null,
    val expectedContentHash: String? = null,
    val editSessionId: String? = null,
    val notebookId: String? = null,
    val title: String? = null,
    val isPinned: Boolean? = null,
    val contentMarkdown: String? = null,
    val contentJson: JsonElement? = null,
    val tags: List<String>? = null,
)

// Resources & chunked upload

@Serializable
data class Resource(
    val id: String,
    val memoId: String,
    val originalMemoId: String? = null,
    val kind: String = "attachment",
    val mimeType: String? = null,
    val filename: String? = null,
    val byteSize: Long = 0,
    val sha256: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    val createdAt: String = "",
    val updatedAt: String = "",
    val url: String = "",
)

@Serializable
data class ResourceResponse(val resource: Resource)

@Serializable
data class ResourceUploadSession(
    val id: String,
    val resourceId: String = "",
    val partSize: Long,
    val partCount: Int,
    val byteSize: Long = 0,
    val expiresAt: String = "",
)

@Serializable
data class ResourceUploadResponse(val upload: ResourceUploadSession)

@Serializable
data class ResourceUploadPart(
    val partNumber: Int,
    val byteSize: Long,
)

@Serializable
data class ResourceUploadPartResponse(val part: ResourceUploadPart)

@Serializable
data class StartResourceUploadBody(
    val filename: String,
    val mimeType: String,
    val byteSize: Long,
)

@Serializable
data class RenameResourceBody(val filename: String)

// Phase 3: Notebooks update, tags, trash, revisions, templates

@Serializable
data class UpdateNotebookBody(
    val name: String? = null,
    val parentId: String? = null,
    val sortOrder: Long? = null,
)

@Serializable
data class EmptyTrashResponse(
    val ok: Boolean = true,
    val deleted: Int = 0,
)

@Serializable
data class TagSummary(
    val name: String,
    val memoCount: Int = 0,
    val updatedAt: String? = null,
)

@Serializable
data class TagsResponse(val tags: List<TagSummary> = emptyList())

@Serializable
data class RenameTagBody(val name: String)

@Serializable
data class MemoRevision(
    val id: String,
    val memoId: String,
    val revision: Int,
    val title: String? = null,
    val tags: List<String> = emptyList(),
    val contentMarkdown: String = "",
    val contentText: String = "",
    val contentHash: String = "",
    val createdBy: String = "",
    val createdAt: String = "",
)

@Serializable
data class RevisionsResponse(val revisions: List<MemoRevision> = emptyList())

@Serializable
data class MemoTemplate(
    val id: String,
    val name: String,
    val description: String? = null,
    val title: String? = null,
    val contentJson: JsonElement? = null,
    val contentMarkdown: String = "",
    val tags: List<String> = emptyList(),
    val createdAt: String = "",
    val updatedAt: String = "",
)

@Serializable
data class TemplatesResponse(val templates: List<MemoTemplate> = emptyList())

@Serializable
data class TemplateResponse(val template: MemoTemplate)

@Serializable
data class MemoTemplateGalleryEntry(
    val key: String,
    val name: String,
    val description: String = "",
    val title: String = "",
    val contentMarkdown: String = "",
    val tags: List<String> = emptyList(),
)

@Serializable
data class TemplateGalleryResponse(val templates: List<MemoTemplateGalleryEntry> = emptyList())

@Serializable
data class CreateTemplateBody(
    val name: String,
    val description: String? = null,
    val memoId: String? = null,
    val title: String? = null,
    val contentMarkdown: String? = null,
    val tags: List<String>? = null,
)

@Serializable
data class TemplateUseBody(
    val notebookId: String,
    val locale: String? = AppI18n.apiLocale,
)

// Phase 4: AI Assistant

@Serializable
data class AiModelConfig(
    val id: String,
    val providerConfigId: String,
    val modelId: String,
    val displayName: String,
)

@Serializable
data class AiProviderConfig(
    val id: String,
    val provider: String,
    val displayName: String,
    val baseUrl: String,
    val isEnabled: Boolean = true,
    val hasApiKey: Boolean = false,
    val credentialsUnavailable: Boolean = false,
    val models: List<AiModelConfig> = emptyList(),
)

@Serializable
data class AiSettingsResponse(
    val providers: List<AiProviderConfig> = emptyList(),
    val defaultModelId: String? = null,
    val encryptionConfigured: Boolean = true,
    val readOnly: Boolean = false,
)

@Serializable
data class AiDefaultModelUpdateBody(
    val modelConfigId: String?,
)

@Serializable
data class AiPromptTemplate(
    val id: String,
    val origin: String = "default",
    val seedKey: String? = null,
    val action: String = "custom",
    val parameterKind: String = "none",
    val resultMode: String = "both",
    val nameCustomized: Boolean = false,
    val descriptionCustomized: Boolean = false,
    val instructionCustomized: Boolean = false,
    val name: String = "",
    val description: String? = null,
    val instruction: String = "",
    val createdAt: String = "",
    val updatedAt: String = "",
)

@Serializable
data class AiPromptsResponse(val prompts: List<AiPromptTemplate> = emptyList())

@Serializable
data class AiSegmentationRequest(val depth: Int = 0)

@Serializable
data class AiSegmentContext(
    val index: Int,
    val count: Int,
    val headingPath: List<String> = emptyList(),
    val previousSourceTail: String? = null,
    val previousOutputTail: String? = null,
)

@Serializable
data class AiContinuationRequest(
    val round: Int,
    val previousOutput: String,
)

@Serializable
data class AiGenerateBody(
    val action: String,
    val promptId: String? = null,
    val locale: String? = AppI18n.apiLocale,
    val title: String = "",
    val contentMarkdown: String,
    val stream: Boolean = true,
    val targetLanguage: String? = null,
    val tone: String? = null,
    val instruction: String? = null,
    val allowUnboundedOutput: Boolean? = null,
    val segmentation: AiSegmentationRequest? = null,
    val segment: AiSegmentContext? = null,
    val continuation: AiContinuationRequest? = null,
) {
    /** Coerces blank optional strings to null and preserves mutual exclusion for continuation. */
    fun sanitized(): AiGenerateBody {
        val cleanContinuation = continuation
        return copy(
            promptId = promptId?.trim()?.takeIf { it.isNotEmpty() },
            locale = locale?.trim()?.takeIf { it.length >= 2 },
            title = title.trim().take(160),
            targetLanguage = targetLanguage?.trim()?.takeIf { it.isNotEmpty() },
            tone = tone?.trim()?.takeIf { it.isNotEmpty() },
            instruction = instruction?.trim()?.takeIf { it.isNotEmpty() }?.take(2_000),
            segmentation = if (cleanContinuation != null) null else segmentation,
            segment = if (cleanContinuation != null) null else segment,
            continuation = cleanContinuation,
        )
    }
}

@Serializable
data class AiGenerationResultBoundary(
    val start: String,
    val end: String,
)

@Serializable
data class AiGenerationSegment(
    val markdown: String,
    val headingPath: List<String> = emptyList(),
    val passthrough: Boolean = false,
)

@Serializable
data class AiModelCapabilityTarget(
    val providerConfigId: String,
    val modelConfigId: String,
    val configVersion: String,
)

@Serializable
data class AiPreparedGeneration(
    val provider: String,
    val baseUrl: String,
    val apiKey: String,
    val modelId: String,
    val system: String,
    val prompt: String,
    val maxOutputTokens: Int? = null,
    val resultBoundary: AiGenerationResultBoundary,
    val segments: List<AiGenerationSegment>? = null,
    val longGeneration: Boolean? = null,
    val capabilityTarget: AiModelCapabilityTarget? = null,
    val detectCapabilities: Boolean? = null,
)

@Serializable
data class AiTagSuggestionsBody(
    val title: String = "",
    val contentMarkdown: String,
    val currentTags: List<String> = emptyList(),
    val locale: String? = AppI18n.apiLocale,
) {
    fun sanitized(): AiTagSuggestionsBody = copy(
        title = title.trim().take(160),
        currentTags = currentTags.map { it.trim() }.filter { it.isNotEmpty() }.take(24),
        locale = locale?.trim()?.takeIf { it.length >= 2 },
    )
}

@Serializable
data class AiPreparedTagSuggestions(
    val provider: String,
    val baseUrl: String,
    val apiKey: String,
    val modelId: String,
    val system: String,
    val prompt: String,
    val maxOutputTokens: Int = 512,
    val currentTags: List<String> = emptyList(),
    val canonicalTags: Map<String, String> = emptyMap(),
)

@Serializable
data class AiTagSuggestion(
    val name: String,
    val existing: Boolean,
)

@Serializable
data class AiCapabilityReportBody(
    val provider: String,
    val modelId: String,
    val baseUrl: String,
    val configVersion: String,
    val maxOutputTokens: Int? = null,
    val maxInputTokens: Int? = null,
    val contextWindowTokens: Int? = null,
    val source: String = "provider-error",
)

// Phase 5 Category 1 & 2: Public Share, Prompts CRUD, Speech Transcription, AI Companion

object ShareSlugValidator {
    private val SLUG_PATTERN = Regex("^[a-z0-9][a-z0-9-]{1,38}[a-z0-9]$")
    private val RESERVED = setOf("notebook")

    fun normalize(raw: String): String = raw.trim().lowercase()

    fun isValid(raw: String): Boolean {
        val value = normalize(raw)
        return SLUG_PATTERN.matches(value) && !value.contains("--") && value !in RESERVED
    }
}

@Serializable
data class MemoShare(
    val memoId: String,
    val token: String,
    val slug: String? = null,
    val createdAt: String = "",
    val updatedAt: String = "",
    val passwordProtected: Boolean = false,
    val showUpdatedAt: Boolean = true,
    val showBranding: Boolean = true,
    val password: String? = null,
    val expiresAt: String? = null,
    val expired: Boolean = false,
    val viewCount: Int = 0,
    val lastViewedAt: String? = null,
) {
    fun publicUrl(baseUrl: String): String =
        "${baseUrl.trimEnd('/')}/share/${slug?.takeIf { it.isNotBlank() } ?: token}"
}

@Serializable
data class MemoShareResponse(val share: MemoShare? = null)

@Serializable
data class AiPromptCreateBody(
    val name: String,
    val description: String? = null,
    val instruction: String,
    val parameterKind: String = "none",
    val resultMode: String = "both",
)

@Serializable
data class AiPromptResponse(val prompt: AiPromptTemplate)

@Serializable
data class AiPromptRestoreDefaultsResponse(
    val prompts: List<AiPromptTemplate> = emptyList(),
    val restoredCount: Int = 0,
)

@Serializable
data class AiTranscriptionModel(
    val id: String,
    val providerId: String,
    val modelId: String,
    val displayName: String,
)

@Serializable
data class AiTranscriptionProvider(
    val id: String,
    val provider: String = "openai-compatible",
    val displayName: String,
    val baseUrl: String,
    val isEnabled: Boolean = true,
    val hasApiKey: Boolean = false,
    val credentialsUnavailable: Boolean = false,
    val models: List<AiTranscriptionModel> = emptyList(),
)

@Serializable
data class AiTranscriptionSettingsResponse(
    val providers: List<AiTranscriptionProvider> = emptyList(),
    val defaultModelId: String? = null,
    val enabled: Boolean = false,
    val encryptionConfigured: Boolean = true,
    val readOnly: Boolean = false,
)

@Serializable
data class AiDirectCredentialResponse(val apiKey: String)

@Serializable
data class NoteResourceTranscriptionTarget(
    val baseUrl: String,
    val modelId: String,
    val apiKey: String,
    val resourceId: String,
    val filename: String = "",
)

@Serializable
data class CompanionTurnFocus(
    val memoId: String? = null,
    val notebookId: String? = null,
    val notebookTitle: String? = null,
    val title: String? = null,
    val selectionMarkdown: String? = null,
    val contentMarkdown: String? = null,
    val contentTruncated: Boolean? = null,
)

@Serializable
data class CompanionTurnInput(
    val id: String,
    val threadId: String,
    val message: String,
    val useMemory: Boolean = true,
    val allowNotes: Boolean = true,
    val allowWrites: Boolean = true,
    val locale: String = AppI18n.apiLocale,
    val focus: CompanionTurnFocus? = null,
)

@Serializable
data class CompanionToolDefinition(
    val name: String,
    val description: String,
    val inputSchema: JsonObject,
)

@Serializable
data class CompanionPreparedMessage(
    val role: String,
    val content: JsonElement,
)

@Serializable
data class CompanionToolEffect(
    val kind: String,
    val memoId: String? = null,
    val notebookId: String? = null,
    val title: String? = null,
    val revision: Int? = null,
    val previousRevision: Int? = null,
)

@Serializable
data class CompanionToolCall(
    val id: String,
    val name: String,
    val status: String = "done",
    val effects: List<CompanionToolEffect> = emptyList(),
    val error: String? = null,
)

@Serializable
data class CompanionTodo(
    val id: String,
    val content: String,
    val status: String,
)

@Serializable
data class CompanionQuestionOption(
    val id: String,
    val label: String,
)

@Serializable
data class CompanionQuestion(
    val id: String,
    val prompt: String,
    val inputType: String,
    val options: List<CompanionQuestionOption>? = null,
)

@Serializable
data class CompanionAnswer(
    val questionId: String,
    val optionIds: List<String>? = null,
    val text: String? = null,
)

@Serializable
data class CompanionSource(
    val id: String,
    val title: String,
    val revision: Int = 0,
    val notebookId: String? = null,
)

@Serializable
data class CompanionTurn(
    val id: String,
    val threadId: String,
    val message: String,
    val response: String = "",
    val process: String = "",
    val status: String = "completed",
    val sources: List<CompanionSource> = emptyList(),
    val tools: List<CompanionToolCall> = emptyList(),
    val todos: List<CompanionTodo> = emptyList(),
    val questions: List<CompanionQuestion> = emptyList(),
    val model: String = "",
    val inputTokens: Int? = null,
    val outputTokens: Int? = null,
    val createdAt: String = "",
)

@Serializable
data class CompanionTurnsResponse(val turns: List<CompanionTurn> = emptyList())

@Serializable
data class CompanionTurnResponse(val turn: CompanionTurn)

@Serializable
data class CompanionPreparedTurn(
    val turn: CompanionTurn,
    val provider: String,
    val baseUrl: String,
    val apiKey: String,
    val modelId: String,
    val instructions: String,
    val messages: List<CompanionPreparedMessage> = emptyList(),
    val tools: List<CompanionToolDefinition> = emptyList(),
    val maxSteps: Int = 8,
    val maxOutputTokens: Int = 4096,
)

@Serializable
data class CompanionToolExecuteBody(
    val name: String,
    val input: JsonObject,
    val callId: String? = null,
    val response: String? = null,
    val process: String? = null,
)

@Serializable
data class CompanionToolExecuteResponse(
    val result: JsonElement,
    val tools: List<CompanionToolCall> = emptyList(),
    val todos: List<CompanionTodo> = emptyList(),
    val questions: List<CompanionQuestion> = emptyList(),
    val pause: Boolean = false,
)

@Serializable
data class CompanionTurnCheckpointBody(
    val response: String,
    val process: String? = null,
)

@Serializable
data class CompanionTurnCompleteBody(
    val response: String,
    val process: String? = null,
    val status: String,
    val inputTokens: Int? = null,
    val outputTokens: Int? = null,
)

@Serializable
data class CompanionTurnResumeBody(
    val answers: List<CompanionAnswer>? = null,
)

@Serializable
data class CompanionMemory(
    val id: String,
    val content: String,
    val sourceTurnId: String? = null,
    val kind: String? = null,
    val state: String? = null,
    val version: Int = 1,
    val createdAt: String = "",
    val updatedAt: String = "",
)

@Serializable
data class CompanionMemoriesResponse(val memories: List<CompanionMemory> = emptyList())

@Serializable
data class CompanionMemoryResponse(val memory: CompanionMemory)

@Serializable
data class CompanionMemoryCreateBody(
    val content: String,
    val sourceTurnId: String? = null,
)

@Serializable
data class CompanionActionPlan(
    val kind: String,
    val memoIds: List<String> = emptyList(),
    val memoId: String? = null,
    val title: String? = null,
    val tags: List<String> = emptyList(),
    val toolName: String? = null,
    val arguments: JsonObject? = null,
    val reason: String = "",
)

@Serializable
data class CompanionAction(
    val id: String,
    val turnId: String,
    val plan: CompanionActionPlan,
    val status: String,
    val resultMemoId: String? = null,
    val resultNotebookId: String? = null,
    val createdAt: String = "",
)

@Serializable
data class CompanionActionsResponse(val actions: List<CompanionAction> = emptyList())

@Serializable
data class CompanionActionResponse(val action: CompanionAction)
