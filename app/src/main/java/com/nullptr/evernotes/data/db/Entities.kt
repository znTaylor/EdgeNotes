package com.nullptr.evernotes.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index

/**
 * Local mirror of the server data. Every row is keyed by `scope`
 * (`<baseUrl>|<userId>`), so several accounts or instances never mix.
 * `dataJson` holds the full wire object; the other columns exist for queries.
 */
@Entity(tableName = "notebooks", primaryKeys = ["scope", "id"])
data class NotebookEntity(
    val scope: String,
    val id: String,
    @ColumnInfo(name = "parent_id") val parentId: String?,
    val name: String,
    @ColumnInfo(name = "sort_order") val sortOrder: Long,
    @ColumnInfo(name = "data_json") val dataJson: String,
)

@Entity(
    tableName = "memos",
    primaryKeys = ["scope", "id"],
    indices = [
        Index(value = ["scope", "is_deleted", "updated_at"]),
        Index(value = ["scope", "notebook_id", "is_deleted", "updated_at"]),
    ],
)
data class MemoEntity(
    val scope: String,
    val id: String,
    @ColumnInfo(name = "notebook_id") val notebookId: String,
    val title: String,
    val excerpt: String,
    @ColumnInfo(name = "content_text") val contentText: String,
    @ColumnInfo(name = "tags_text") val tagsText: String,
    @ColumnInfo(name = "is_pinned") val isPinned: Boolean,
    @ColumnInfo(name = "is_deleted") val isDeleted: Boolean,
    @ColumnInfo(name = "created_at") val createdAt: String,
    @ColumnInfo(name = "updated_at") val updatedAt: String,
    @ColumnInfo(name = "deleted_at") val deletedAt: String?,
    @ColumnInfo(name = "data_json") val dataJson: String,
)

/** Projection used by the note list; avoids loading note bodies. */
data class MemoListRow(
    val id: String,
    @ColumnInfo(name = "notebook_id") val notebookId: String,
    val title: String,
    val excerpt: String,
    @ColumnInfo(name = "tags_text") val tagsText: String,
    @ColumnInfo(name = "is_pinned") val isPinned: Boolean,
    @ColumnInfo(name = "is_deleted") val isDeleted: Boolean = false,
    @ColumnInfo(name = "updated_at") val updatedAt: String,
    @ColumnInfo(name = "deleted_at") val deletedAt: String? = null,
    @ColumnInfo(name = "has_pending") val hasPending: Boolean,
)

data class MemoTagRow(
    @ColumnInfo(name = "updated_at") val updatedAt: String,
    @ColumnInfo(name = "data_json") val dataJson: String,
)

data class MemoListWithJsonRow(
    val id: String,
    @ColumnInfo(name = "notebook_id") val notebookId: String,
    val title: String,
    val excerpt: String,
    @ColumnInfo(name = "tags_text") val tagsText: String,
    @ColumnInfo(name = "is_pinned") val isPinned: Boolean,
    @ColumnInfo(name = "is_deleted") val isDeleted: Boolean,
    @ColumnInfo(name = "updated_at") val updatedAt: String,
    @ColumnInfo(name = "deleted_at") val deletedAt: String?,
    @ColumnInfo(name = "has_pending") val hasPending: Boolean,
    @ColumnInfo(name = "data_json") val dataJson: String,
) {
    fun toListRow() = MemoListRow(
        id = id,
        notebookId = notebookId,
        title = title,
        excerpt = excerpt,
        tagsText = tagsText,
        isPinned = isPinned,
        isDeleted = isDeleted,
        updatedAt = updatedAt,
        deletedAt = deletedAt,
        hasPending = hasPending,
    )
}

data class NotebookCount(
    @ColumnInfo(name = "notebook_id") val notebookId: String,
    val count: Int,
)

@Entity(tableName = "sync_meta", primaryKeys = ["scope", "key"])
data class SyncMetaEntity(
    val scope: String,
    val key: String,
    val value: String,
)

/** Maps an offline `local:` memo id to the id the server assigned on create. */
@Entity(tableName = "id_mappings", primaryKeys = ["scope", "temporary_id"])
data class IdMappingEntity(
    val scope: String,
    @ColumnInfo(name = "temporary_id") val temporaryId: String,
    @ColumnInfo(name = "remote_id") val remoteId: String,
    @ColumnInfo(name = "created_at") val createdAt: String,
)

/**
 * Pending local writes. One row per memo and kind (`memo.create:<id>` / `memo.update:<id>`).
 * `version` increments on every local edit so an in-flight sync can detect newer edits.
 */
@Entity(
    tableName = "outbox",
    primaryKeys = ["scope", "id"],
    indices = [Index(value = ["scope", "status", "next_attempt_at", "created_at"])],
)
data class OutboxEntity(
    val scope: String,
    val id: String,
    val kind: String,
    @ColumnInfo(name = "memo_id") val memoId: String,
    val status: String,
    @ColumnInfo(name = "payload_json") val payloadJson: String,
    @ColumnInfo(name = "attempt_count") val attemptCount: Int,
    @ColumnInfo(name = "last_error") val lastError: String?,
    @ColumnInfo(name = "next_attempt_at") val nextAttemptAt: Long?,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    val version: Int,
) {
    companion object {
        const val KIND_CREATE = "memo.create"
        const val KIND_UPDATE = "memo.update"
        const val STATUS_PENDING = "pending"
        const val STATUS_SYNCING = "syncing"
        const val STATUS_CONFLICT = "conflict"
        const val STATUS_ERROR = "error"

        fun createId(memoId: String) = "$KIND_CREATE:$memoId"
        fun updateId(memoId: String) = "$KIND_UPDATE:$memoId"
    }
}

/**
 * Local images and attachments staged offline before reaching `/api/v1/memos/:id/resource-uploads`.
 * Files live under `filesDir/pending_resources/` until the owning memo syncs cleanly.
 */
@Entity(
    tableName = "pending_resources",
    primaryKeys = ["scope", "id"],
    indices = [
        Index(value = ["scope", "memo_id"]),
        Index(value = ["scope", "status"]),
    ],
)
data class PendingResourceEntity(
    val scope: String,
    val id: String,
    @ColumnInfo(name = "memo_id") val memoId: String,
    @ColumnInfo(name = "placeholder_url") val placeholderUrl: String,
    @ColumnInfo(name = "local_path") val localPath: String,
    val filename: String,
    @ColumnInfo(name = "mime_type") val mimeType: String,
    @ColumnInfo(name = "byte_size") val byteSize: Long,
    val kind: String,
    val status: String,
    @ColumnInfo(name = "remote_resource_id") val remoteResourceId: String? = null,
    @ColumnInfo(name = "remote_url") val remoteUrl: String? = null,
    @ColumnInfo(name = "attempt_count") val attemptCount: Int = 0,
    @ColumnInfo(name = "last_error") val lastError: String? = null,
    @ColumnInfo(name = "next_attempt_at") val nextAttemptAt: Long? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
) {
    companion object {
        const val STATUS_PENDING = "pending"
        const val STATUS_UPLOADING = "uploading"
        const val STATUS_UPLOADED = "uploaded"
        const val STATUS_ERROR = "error"

        const val KIND_IMAGE = "image"
        const val KIND_ATTACHMENT = "attachment"
    }
}
