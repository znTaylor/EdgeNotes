package com.nullptr.evernotes.data.api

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
