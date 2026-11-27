package com.nullptr.evernotes.data.sync

import androidx.room.withTransaction
import com.nullptr.evernotes.data.api.EdgeJson
import com.nullptr.evernotes.data.api.MemoDetail
import com.nullptr.evernotes.data.db.AppDatabase
import com.nullptr.evernotes.data.db.OutboxEntity
import com.nullptr.evernotes.data.db.OutboxEntity.Companion.KIND_CREATE
import com.nullptr.evernotes.data.db.OutboxEntity.Companion.KIND_UPDATE
import com.nullptr.evernotes.data.db.OutboxEntity.Companion.STATUS_PENDING
import kotlinx.serialization.Serializable
import kotlin.math.min
import kotlin.math.pow

@Serializable
data class MemoCreatePayload(
    val memoId: String,
    val title: String,
    val contentMarkdown: String,
    /** TipTap JSON; keeps attributes (image width) that Markdown drops. */
    val contentJson: String? = null,
    val notebookId: String,
    val tags: List<String>,
    val createdAt: String,
)

@Serializable
data class MemoUpdatePayload(
    val memoId: String,
    val expectedRevision: Int,
    val expectedContentHash: String,
    val title: String,
    val contentMarkdown: String,
    val contentJson: String? = null,
    val notebookId: String,
    val tags: List<String>,
)

fun OutboxEntity.createPayload(): MemoCreatePayload = EdgeJson.decodeFromString(MemoCreatePayload.serializer(), payloadJson)
fun OutboxEntity.updatePayload(): MemoUpdatePayload = EdgeJson.decodeFromString(MemoUpdatePayload.serializer(), payloadJson)

object SyncRetry {
    /** Exponential backoff: 2^min(attempt, 6) seconds. */
    fun nextAttemptAt(attempts: Int, now: Long = System.currentTimeMillis()): Long =
        now + (2.0.pow(min(attempts, 6)) * 1000).toLong()
}

/**
 * Queue of local writes waiting to reach the server.
 * Port of apps/ios/EdgeEver/Data/Database/SyncOutboxRepository.swift.
 */
class OutboxStore(private val db: AppDatabase) {
    private val dao = db.outbox()

    suspend fun enqueueCreate(scope: String, payload: MemoCreatePayload) = db.withTransaction {
        val id = OutboxEntity.createId(payload.memoId)
        val existing = dao.get(scope, id)
        val now = System.currentTimeMillis()
        dao.upsert(
            OutboxEntity(
                scope = scope, id = id, kind = KIND_CREATE, memoId = payload.memoId, status = STATUS_PENDING,
                payloadJson = EdgeJson.encodeToString(MemoCreatePayload.serializer(), payload),
                attemptCount = 0, lastError = null, nextAttemptAt = null,
                createdAt = existing?.createdAt ?: now, updatedAt = now, version = (existing?.version ?: 0) + 1,
            ),
        )
    }

    suspend fun enqueueUpdate(scope: String, payload: MemoUpdatePayload) = db.withTransaction {
        val now = System.currentTimeMillis()
        val createId = OutboxEntity.createId(payload.memoId)

        // A pending create absorbs later edits.
        dao.get(scope, createId)?.let { create ->
            val merged = create.createPayload().copy(
                title = payload.title,
                contentMarkdown = payload.contentMarkdown,
                contentJson = payload.contentJson ?: create.createPayload().contentJson,
                notebookId = payload.notebookId,
                tags = payload.tags,
            )
            dao.upsert(
                create.copy(
                    status = STATUS_PENDING,
                    payloadJson = EdgeJson.encodeToString(MemoCreatePayload.serializer(), merged),
                    lastError = null, nextAttemptAt = null, updatedAt = now, version = create.version + 1,
                ),
            )
            return@withTransaction
        }

        // An offline `local:` id has no server row; never queue a bare update for it.
        if (payload.memoId.startsWith("local:")) {
            val create = MemoCreatePayload(
                memoId = payload.memoId, title = payload.title, contentMarkdown = payload.contentMarkdown,
                contentJson = payload.contentJson, notebookId = payload.notebookId, tags = payload.tags,
                createdAt = EdgeTime.now(),
            )
            dao.upsert(
                OutboxEntity(
                    scope = scope, id = createId, kind = KIND_CREATE, memoId = payload.memoId, status = STATUS_PENDING,
                    payloadJson = EdgeJson.encodeToString(MemoCreatePayload.serializer(), create),
                    attemptCount = 0, lastError = null, nextAttemptAt = null,
                    createdAt = now, updatedAt = now, version = 1,
                ),
            )
            return@withTransaction
        }

        val updateId = OutboxEntity.updateId(payload.memoId)
        val existing = dao.get(scope, updateId)
        // Keep the revision base of the first queued edit: it is what the server last confirmed.
        val base = existing?.updatePayload()
        val effective = if (base != null) {
            payload.copy(expectedRevision = base.expectedRevision, expectedContentHash = base.expectedContentHash)
        } else {
            payload
        }
        dao.upsert(
            OutboxEntity(
                scope = scope, id = updateId, kind = KIND_UPDATE, memoId = payload.memoId, status = STATUS_PENDING,
                payloadJson = EdgeJson.encodeToString(MemoUpdatePayload.serializer(), effective),
                attemptCount = existing?.attemptCount ?: 0, lastError = null, nextAttemptAt = null,
                createdAt = existing?.createdAt ?: now, updatedAt = now, version = (existing?.version ?: 0) + 1,
            ),
        )
    }

    suspend fun get(scope: String, id: String): OutboxEntity? = dao.get(scope, id)
    suspend fun flushable(scope: String) = dao.flushable(scope, System.currentTimeMillis())
    suspend fun markSyncing(scope: String, item: OutboxEntity) =
        dao.markSyncing(scope, item.id, item.version, System.currentTimeMillis()) > 0
    suspend fun removeIfVersion(scope: String, item: OutboxEntity) = dao.deleteIfVersion(scope, item.id, item.version) > 0
    suspend fun armImmediateRetry(scope: String) = dao.armImmediateRetry(scope)
    suspend fun resetStaleSyncing() = dao.resetStaleSyncing()
    suspend fun cancelMemo(scope: String, memoId: String) = dao.deleteForMemo(scope, memoId)
    suspend fun discard(scope: String, id: String) = dao.delete(scope, id)
    suspend fun hasPending(scope: String, memoId: String) = dao.hasPending(scope, memoId)
    fun observe(scope: String) = dao.observeAll(scope)
    fun observeForMemo(scope: String, memoId: String) = dao.observeForMemo(scope, memoId)

    /** Rebases a conflicting local update onto [serverMemo] so the next sync overwrites with the local body. */
    suspend fun rebaseConflictToKeepLocal(scope: String, item: OutboxEntity, serverMemo: MemoDetail) = db.withTransaction {
        val row = dao.get(scope, item.id) ?: return@withTransaction
        if (row.kind != KIND_UPDATE) return@withTransaction
        val rebased = row.updatePayload().copy(
            expectedRevision = serverMemo.revision,
            expectedContentHash = serverMemo.contentHash,
        )
        dao.upsert(
            row.copy(
                payloadJson = EdgeJson.encodeToString(MemoUpdatePayload.serializer(), rebased),
                status = STATUS_PENDING,
                attemptCount = 0,
                lastError = null,
                nextAttemptAt = null,
                updatedAt = System.currentTimeMillis(),
                version = row.version + 1,
            ),
        )
    }

    /**
     * Converts a `local:` create item into an active `syncing` update item after the server memo
     * is materialized so pending resources can be uploaded and then patched onto the memo.
     */
    suspend fun promoteCreateAfterMaterialize(
        scope: String,
        item: OutboxEntity,
        serverMemo: MemoDetail,
    ): OutboxEntity? = db.withTransaction {
        val row = dao.get(scope, item.id) ?: return@withTransaction null
        val create = row.createPayload()
        val update = MemoUpdatePayload(
            memoId = serverMemo.id,
            expectedRevision = serverMemo.revision,
            expectedContentHash = serverMemo.contentHash,
            title = create.title,
            contentMarkdown = create.contentMarkdown,
            contentJson = create.contentJson,
            notebookId = create.notebookId,
            tags = create.tags,
        )
        val now = System.currentTimeMillis()
        val promoted = OutboxEntity(
            scope = scope,
            id = OutboxEntity.updateId(serverMemo.id),
            kind = KIND_UPDATE,
            memoId = serverMemo.id,
            status = OutboxEntity.STATUS_SYNCING,
            payloadJson = EdgeJson.encodeToString(MemoUpdatePayload.serializer(), update),
            attemptCount = 0,
            lastError = null,
            nextAttemptAt = null,
            createdAt = row.createdAt,
            updatedAt = now,
            version = 1,
        )
        dao.delete(scope, item.id)
        dao.upsert(promoted)
        promoted
    }

    /**
     * Used when online resource insertion materializes a `local:` memo before syncing.
     * Drops empty creates or converts non-empty creates into pending updates.
     */
    suspend fun convertCreateAfterExternalMaterialize(
        scope: String,
        localMemoId: String,
        serverMemo: MemoDetail,
    ) = db.withTransaction {
        val createId = OutboxEntity.createId(localMemoId)
        val row = dao.get(scope, createId) ?: return@withTransaction
        val create = row.createPayload()
        dao.delete(scope, createId)
        val hasContent = create.title.isNotBlank() ||
            create.contentMarkdown.isNotBlank() ||
            !create.contentJson.isNullOrBlank()
        if (!hasContent) return@withTransaction
        val now = System.currentTimeMillis()
        val update = MemoUpdatePayload(
            memoId = serverMemo.id,
            expectedRevision = serverMemo.revision,
            expectedContentHash = serverMemo.contentHash,
            title = create.title,
            contentMarkdown = create.contentMarkdown,
            contentJson = create.contentJson,
            notebookId = create.notebookId,
            tags = create.tags,
        )
        dao.upsert(
            OutboxEntity(
                scope = scope,
                id = OutboxEntity.updateId(serverMemo.id),
                kind = KIND_UPDATE,
                memoId = serverMemo.id,
                status = STATUS_PENDING,
                payloadJson = EdgeJson.encodeToString(MemoUpdatePayload.serializer(), update),
                attemptCount = 0,
                lastError = null,
                nextAttemptAt = null,
                createdAt = row.createdAt,
                updatedAt = now,
                version = 1,
            ),
        )
    }

    suspend fun rewritePendingUrls(scope: String, memoId: String, replacements: Map<String, String>) {
        if (replacements.isEmpty()) return
        db.withTransaction {
            dao.get(scope, OutboxEntity.createId(memoId))?.let { row ->
                val p = row.createPayload()
                val newMd = PendingResourceStore.rewriteUrls(p.contentMarkdown, replacements)
                val newJson = p.contentJson?.let { PendingResourceStore.rewriteUrls(it, replacements) }
                if (newMd != p.contentMarkdown || newJson != p.contentJson) {
                    val updated = p.copy(contentMarkdown = newMd, contentJson = newJson)
                    dao.upsert(row.copy(payloadJson = EdgeJson.encodeToString(MemoCreatePayload.serializer(), updated)))
                }
            }
            dao.get(scope, OutboxEntity.updateId(memoId))?.let { row ->
                val p = row.updatePayload()
                val newMd = PendingResourceStore.rewriteUrls(p.contentMarkdown, replacements)
                val newJson = p.contentJson?.let { PendingResourceStore.rewriteUrls(it, replacements) }
                if (newMd != p.contentMarkdown || newJson != p.contentJson) {
                    val updated = p.copy(contentMarkdown = newMd, contentJson = newJson)
                    dao.upsert(row.copy(payloadJson = EdgeJson.encodeToString(MemoUpdatePayload.serializer(), updated)))
                }
            }
        }
    }

    suspend fun markFailed(scope: String, item: OutboxEntity, status: String, error: String, retry: Boolean) {
        val attempts = item.attemptCount + 1
        dao.updateStatus(
            scope, item.id, item.version, status, attempts, error,
            if (retry) SyncRetry.nextAttemptAt(attempts) else null,
            System.currentTimeMillis(),
        )
    }

    /**
     * Called after a create succeeded but the row was edited meanwhile (version moved on).
     * Converts the remaining create into an update based on the new server memo.
     * Returns false when the row is gone (the user discarded the note while it synced).
     */
    suspend fun promoteCreateToUpdate(scope: String, item: OutboxEntity, memo: MemoDetail): Boolean = db.withTransaction {
        val row = dao.get(scope, item.id) ?: return@withTransaction false
        if (row.version == item.version) {
            dao.delete(scope, item.id)
            return@withTransaction true
        }
        val create = row.createPayload()
        val update = MemoUpdatePayload(
            memoId = memo.id, expectedRevision = memo.revision, expectedContentHash = memo.contentHash,
            title = create.title, contentMarkdown = create.contentMarkdown, contentJson = create.contentJson,
            notebookId = create.notebookId, tags = create.tags,
        )
        val now = System.currentTimeMillis()
        dao.delete(scope, item.id)
        dao.upsert(
            OutboxEntity(
                scope = scope, id = OutboxEntity.updateId(memo.id), kind = KIND_UPDATE, memoId = memo.id,
                status = STATUS_PENDING, payloadJson = EdgeJson.encodeToString(MemoUpdatePayload.serializer(), update),
                attemptCount = 0, lastError = null, nextAttemptAt = null, createdAt = now, updatedAt = now, version = 1,
            ),
        )
        true
    }

    /** After an update synced while newer edits were queued, move their base to the new server revision. */
    suspend fun rebaseUpdate(scope: String, item: OutboxEntity, memo: MemoDetail) = db.withTransaction {
        val row = dao.get(scope, item.id) ?: return@withTransaction
        if (row.version <= item.version || row.kind != KIND_UPDATE) return@withTransaction
        val payload = row.updatePayload().copy(expectedRevision = memo.revision, expectedContentHash = memo.contentHash)
        dao.upsert(
            row.copy(
                payloadJson = EdgeJson.encodeToString(MemoUpdatePayload.serializer(), payload),
                status = STATUS_PENDING, lastError = null, nextAttemptAt = null, updatedAt = System.currentTimeMillis(),
            ),
        )
    }
}
