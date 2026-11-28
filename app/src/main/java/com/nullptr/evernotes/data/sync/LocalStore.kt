package com.nullptr.evernotes.data.sync

import androidx.room.withTransaction
import com.nullptr.evernotes.data.LocalWorkspaceRules
import com.nullptr.evernotes.data.api.EdgeJson
import com.nullptr.evernotes.data.api.MemoDetail
import com.nullptr.evernotes.data.api.Notebook
import com.nullptr.evernotes.data.api.SyncChange
import com.nullptr.evernotes.data.api.isInbox
import com.nullptr.evernotes.data.db.AppDatabase
import com.nullptr.evernotes.data.db.IdMappingEntity
import com.nullptr.evernotes.data.db.MemoEntity
import com.nullptr.evernotes.data.db.NotebookEntity
import com.nullptr.evernotes.data.db.SyncMetaEntity
import com.nullptr.evernotes.data.session.Session
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

object EdgeTime {
    // Millisecond precision, same shape the server writes, so string order equals time order.
    private val FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)
    fun now(): String = FORMAT.format(Instant.now())
}

/** The local mirror of server notebooks and memos, plus sync metadata. */
class LocalStore(private val db: AppDatabase) {
    private val memos = db.memos()
    private val notebooks = db.notebooks()
    private val meta = db.syncMeta()
    private val outbox = db.outbox()

    suspend fun getCursor(scope: String): Long? = meta.get(scope, KEY_CURSOR)?.trim()?.toLongOrNull()
    suspend fun getIdentity(scope: String): String? = meta.get(scope, KEY_IDENTITY)?.takeIf { it.isNotBlank() }

    suspend fun setCursorAndIdentity(scope: String, cursor: Long, identity: String) = db.withTransaction {
        meta.set(SyncMetaEntity(scope, KEY_CURSOR, cursor.toString()))
        meta.set(SyncMetaEntity(scope, KEY_IDENTITY, identity))
    }

    suspend fun setLastSyncedAt(scope: String, value: String) = meta.set(SyncMetaEntity(scope, KEY_LAST_SYNC, value))
    fun observeLastSyncedAt(scope: String) = meta.observe(scope, KEY_LAST_SYNC)

    suspend fun clearSyncCursor(scope: String) = meta.delete(scope, listOf(KEY_CURSOR, KEY_IDENTITY))

    suspend fun clearRemoteMirrorKeepingLocal(scope: String) = db.withTransaction {
        notebooks.deleteAll(scope)
        memos.deleteRemoteKeepingPending(scope)
    }

    suspend fun applyBootstrapBatch(scope: String, notebookPage: List<Notebook>?, memoPage: List<MemoDetail>) =
        db.withTransaction {
            notebookPage?.let { page -> notebooks.upsertAll(page.map { it.toEntity(scope) }) }
            memos.upsertAll(memoPage.filterNot { outbox.hasPending(scope, it.id) }.map { it.toEntity(scope) })
        }

    suspend fun applyChanges(scope: String, changes: List<SyncChange>, cursor: Long) = db.withTransaction {
        for (change in changes) {
            if (change.entityType == "memo") {
                // A memo with unsynced local edits keeps its local copy; the outbox
                // rebases onto the server version when it pushes.
                if (outbox.hasPending(scope, change.entityId)) continue
                val memo = change.memo
                if (memo != null) memos.upsert(memo.toEntity(scope)) else memos.delete(scope, change.entityId)
            } else {
                val notebook = change.notebook
                if (notebook != null) notebooks.upsertAll(listOf(notebook.toEntity(scope)))
                else notebooks.delete(scope, change.entityId)
            }
        }
        meta.set(SyncMetaEntity(scope, KEY_CURSOR, cursor.toString()))
    }

    suspend fun upsertMemo(scope: String, memo: MemoDetail) = memos.upsert(memo.toEntity(scope))

    suspend fun upsertNotebook(scope: String, notebook: Notebook) =
        notebooks.upsertAll(listOf(notebook.toEntity(scope)))

    suspend fun getMemo(scope: String, id: String): MemoDetail? = memos.get(scope, id)?.toDetail()

    /** Looks up a memo by id, following the local→server id mapping for offline-created notes. */
    suspend fun resolveMemo(scope: String, id: String): MemoDetail? {
        getMemo(scope, id)?.let { return it }
        val remote = db.idMappings().remoteId(scope, id) ?: return null
        return getMemo(scope, remote)
    }

    suspend fun remoteIdFor(scope: String, temporaryId: String): String? = db.idMappings().remoteId(scope, temporaryId)

    suspend fun replaceLocalMemoId(scope: String, temporaryId: String, memo: MemoDetail) = db.withTransaction {
        memos.upsert(memo.toEntity(scope))
        memos.delete(scope, temporaryId)
        db.idMappings().insert(IdMappingEntity(scope, temporaryId, memo.id, EdgeTime.now()))
    }

    suspend fun rewriteMemoResourceUrls(scope: String, memoId: String, replacements: Map<String, String>) {
        if (replacements.isEmpty()) return
        db.withTransaction {
            val memo = resolveMemo(scope, memoId) ?: return@withTransaction
            val newMd = PendingResourceStore.rewriteUrls(memo.contentMarkdown, replacements)
            val rawJson = EdgeJson.encodeToString(kotlinx.serialization.json.JsonElement.serializer(), memo.contentJson)
            val newJsonStr = PendingResourceStore.rewriteUrls(rawJson, replacements)
            val newJson = runCatching { EdgeJson.parseToJsonElement(newJsonStr) }.getOrNull() ?: memo.contentJson
            if (newMd != memo.contentMarkdown || newJsonStr != rawJson) {
                memos.upsert(memo.copy(contentMarkdown = newMd, contentJson = newJson).toEntity(scope))
            }
        }
    }

    suspend fun deleteMemo(scope: String, id: String) = memos.delete(scope, id)

    suspend fun getNotebooks(scope: String): List<Notebook> =
        notebooks.getAll(scope).map { it.toNotebook() }

    suspend fun ensureLocalInbox(scope: String = Session.LOCAL_SCOPE): Notebook = db.withTransaction {
        notebooks.getAll(scope).asSequence().map { it.toNotebook() }.firstOrNull { it.isInbox() }
            ?: LocalWorkspaceRules.createInboxNotebook(EdgeTime.now()).also { inbox ->
                notebooks.upsertAll(listOf(inbox.toEntity(scope)))
            }
    }

    suspend fun getDeletedMemoIds(scope: String): List<String> = memos.getDeletedIds(scope)

    suspend fun getActiveTaggedMemos(scope: String): List<MemoDetail> =
        memos.getAllActiveTagged(scope).map { it.toDetail() }

    suspend fun upsertMemos(scope: String, items: List<MemoDetail>) {
        if (items.isEmpty()) return
        db.withTransaction { memos.upsertAll(items.map { it.toEntity(scope) }) }
    }

    suspend fun deleteAllDeletedMemos(scope: String) = memos.deleteAllDeleted(scope)

    /**
     * Marks synced notes in [notebookIds] as trashed locally, drops never-synced `local:` drafts
     * unless [softDeleteLocalMemos] is true (local mode), and removes the notebooks from the local mirror.
     * Returns all affected memo ids so callers can clean up pending resource rows if needed.
     */
    suspend fun markNotebookTreeTrashed(
        scope: String,
        notebookIds: List<String>,
        now: String,
        softDeleteLocalMemos: Boolean = false,
    ): List<String> {
        if (notebookIds.isEmpty()) return emptyList()
        return db.withTransaction {
            val affected = memos.getActiveInNotebooks(scope, notebookIds)
            val trashedEntities = mutableListOf<MemoEntity>()
            for (entity in affected) {
                if (!softDeleteLocalMemos) {
                    outbox.deleteForMemo(scope, entity.id)
                }
                val detail = entity.toDetail()
                if (!softDeleteLocalMemos && (detail.id.startsWith("local:") || detail.contentHash.startsWith("local:"))) {
                    memos.delete(scope, entity.id)
                } else {
                    trashedEntities += detail.copy(
                        isDeleted = true,
                        deletedAt = now,
                        updatedAt = now,
                    ).toEntity(scope)
                }
            }
            if (trashedEntities.isNotEmpty()) {
                memos.upsertAll(trashedEntities)
            }
            notebooks.deleteByIds(scope, notebookIds)
            affected.map { it.id }
        }
    }

    companion object {
        const val KEY_CURSOR = "cursor"
        const val KEY_IDENTITY = "identity"
        const val KEY_LAST_SYNC = "last_synced_at"
    }
}

fun Notebook.toEntity(scope: String) = NotebookEntity(
    scope = scope,
    id = id,
    parentId = parentId,
    name = name,
    sortOrder = sortOrder,
    dataJson = EdgeJson.encodeToString(Notebook.serializer(), this),
)

fun MemoDetail.toEntity(scope: String) = MemoEntity(
    scope = scope,
    id = id,
    notebookId = notebookId,
    title = title.orEmpty(),
    excerpt = excerpt,
    contentText = contentText,
    tagsText = tags.joinToString(" "),
    isPinned = isPinned,
    isDeleted = isDeleted,
    createdAt = createdAt,
    updatedAt = updatedAt,
    deletedAt = deletedAt,
    dataJson = EdgeJson.encodeToString(MemoDetail.serializer(), this),
)

fun MemoEntity.toDetail(): MemoDetail = EdgeJson.decodeFromString(MemoDetail.serializer(), dataJson)

fun NotebookEntity.toNotebook(): Notebook = EdgeJson.decodeFromString(Notebook.serializer(), dataJson)
