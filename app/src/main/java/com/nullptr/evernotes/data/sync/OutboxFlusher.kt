package com.nullptr.evernotes.data.sync

import android.util.Log
import com.nullptr.evernotes.data.api.ApiClient
import com.nullptr.evernotes.data.api.ApiException
import com.nullptr.evernotes.data.api.CreateMemoBody
import com.nullptr.evernotes.data.api.EdgeJson
import com.nullptr.evernotes.data.api.MemoDetail
import com.nullptr.evernotes.data.api.UpdateMemoBody
import com.nullptr.evernotes.data.db.OutboxEntity
import com.nullptr.evernotes.data.db.OutboxEntity.Companion.KIND_CREATE
import com.nullptr.evernotes.data.db.OutboxEntity.Companion.STATUS_CONFLICT
import com.nullptr.evernotes.data.db.OutboxEntity.Companion.STATUS_ERROR
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonElement

data class FlushResult(var attempted: Int = 0, var synced: Int = 0, var failed: Int = 0, var conflicted: Int = 0)

/**
 * Pushes queued local writes to the server.
 * Port of apps/ios/EdgeEver/Data/Sync/OutboxFlusher.swift, including its policy:
 * when the server moved on since the edit started, the local body is applied on top
 * of the latest server revision (the server keeps the previous one in revision history).
 */
class OutboxFlusher(
    private val outbox: OutboxStore,
    private val local: LocalStore,
    private val client: ApiClient,
) {
    suspend fun flush(scope: String, force: Boolean): FlushResult {
        if (force) outbox.armImmediateRetry(scope)
        val result = FlushResult()
        for (item in outbox.flushable(scope)) {
            result.attempted++
            if (!outbox.markSyncing(scope, item)) continue
            try {
                val memo = syncItem(scope, item)
                applySuccess(scope, item, memo)
                result.synced++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val conflict = (e as? ApiException)?.isRevisionConflict == true
                Log.w(TAG, "sync ${item.id} failed", e)
                outbox.markFailed(
                    scope, item,
                    status = if (conflict) STATUS_CONFLICT else STATUS_ERROR,
                    error = e.message ?: e.javaClass.simpleName,
                    retry = !conflict,
                )
                if (conflict) result.conflicted++ else result.failed++
                // Session problems affect every item; stop instead of failing them all.
                if (e is ApiException && (e.isUnauthorized || e.isMfaRebindRequired)) break
            }
        }
        return result
    }

    private suspend fun applySuccess(scope: String, item: OutboxEntity, memo: MemoDetail) {
        if (outbox.removeIfVersion(scope, item)) {
            if (item.memoId != memo.id) local.replaceLocalMemoId(scope, item.memoId, memo)
            else local.upsertMemo(scope, memo)
            return
        }
        // The user edited the note while it was syncing.
        if (item.kind == KIND_CREATE) {
            if (outbox.promoteCreateToUpdate(scope, item, memo)) {
                val localCopy = local.getMemo(scope, item.memoId)
                local.replaceLocalMemoId(scope, item.memoId, mergeServerBase(localCopy, memo))
            } else {
                // Discarded while in flight: move the orphan server copy to the trash.
                runCatching { client.deleteMemo(memo.id) }
            }
        } else {
            outbox.rebaseUpdate(scope, item, memo)
            local.upsertMemo(scope, mergeServerBase(local.getMemo(scope, memo.id), memo))
        }
    }

    /** Keeps the newer local body but adopts the server's revision base and id. */
    private fun mergeServerBase(localCopy: MemoDetail?, server: MemoDetail): MemoDetail =
        localCopy?.copy(
            id = server.id,
            revision = server.revision,
            contentHash = server.contentHash,
            createdAt = server.createdAt,
        ) ?: server

    private suspend fun syncItem(scope: String, item: OutboxEntity): MemoDetail = when (item.kind) {
        KIND_CREATE -> {
            val p = item.createPayload()
            client.createMemo(
                CreateMemoBody(
                    notebookId = p.notebookId, title = p.title, contentMarkdown = p.contentMarkdown,
                    contentJson = parseJson(p.contentJson), tags = p.tags, createdAt = p.createdAt,
                ),
            )
        }
        else -> applyMemoUpdate(scope, item.memoId, item.updatePayload())
    }

    private suspend fun applyMemoUpdate(scope: String, memoId: String, p: MemoUpdatePayload): MemoDetail {
        if (memoId.startsWith("local:")) return recreate(p)
        try {
            val session = client.createEditSession(memoId)
            val baseMatches = session.baseRevision == p.expectedRevision && session.baseContentHash == p.expectedContentHash
            if (!baseMatches) Log.i(TAG, "rebasing $memoId local=${p.expectedRevision} server=${session.baseRevision}")
            return client.updateMemo(
                memoId,
                UpdateMemoBody(
                    expectedRevision = session.baseRevision,
                    expectedContentHash = session.baseContentHash,
                    editSessionId = session.id,
                    notebookId = p.notebookId,
                    title = p.title,
                    contentMarkdown = p.contentMarkdown,
                    contentJson = parseJson(p.contentJson),
                    tags = p.tags,
                ),
            )
        } catch (e: ApiException) {
            if (shouldRecreateMissing(scope, memoId, p, e)) return recreate(p)
            throw e
        }
    }

    /** Only a never-synced local draft is recreated; a real server memo that 404s was deleted elsewhere. */
    private suspend fun shouldRecreateMissing(scope: String, memoId: String, p: MemoUpdatePayload, e: ApiException): Boolean {
        if (!e.isMemoNotFound) return false
        if (memoId.startsWith("local:") || p.expectedContentHash.startsWith("local:")) return true
        return local.getMemo(scope, memoId)?.contentHash?.startsWith("local:") == true
    }

    private suspend fun recreate(p: MemoUpdatePayload): MemoDetail = client.createMemo(
        CreateMemoBody(
            notebookId = p.notebookId, title = p.title, contentMarkdown = p.contentMarkdown,
            contentJson = parseJson(p.contentJson), tags = p.tags,
        ),
    )

    private fun parseJson(raw: String?): JsonElement? =
        raw?.takeIf { it.isNotBlank() }?.let { runCatching { EdgeJson.parseToJsonElement(it) }.getOrNull() }

    private companion object {
        const val TAG = "OutboxFlusher"
    }
}
