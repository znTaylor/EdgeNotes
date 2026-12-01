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
import com.nullptr.evernotes.editor.ResourceCache
import com.nullptr.evernotes.i18n.AppI18n
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonElement
import java.io.IOException

data class FlushResult(var attempted: Int = 0, var synced: Int = 0, var failed: Int = 0, var conflicted: Int = 0)

/**
 * Pushes queued local writes to the server.
 * Uploads any offline-staged pending resources first and rewrites their placeholder URLs
 * before persisting the memo body to the server, so `local-` URLs never leave the device.
 */
class OutboxFlusher(
    private val outbox: OutboxStore,
    private val local: LocalStore,
    private val client: ApiClient,
    private val pendingResources: PendingResourceStore,
    private val resourceCache: ResourceCache,
    private val onResourcesRewritten: (memoId: String, replacements: Map<String, String>) -> Unit = { _, _ -> },
) {
    private sealed class SyncOutcome {
        data class Synced(val item: OutboxEntity, val memo: MemoDetail) : SyncOutcome()
        data object Discarded : SyncOutcome()
    }

    suspend fun flush(scope: String, force: Boolean): FlushResult {
        if (force) {
            outbox.armImmediateRetry(scope)
            pendingResources.armImmediateRetry(scope)
        }
        val result = FlushResult()
        for (item in outbox.flushable(scope)) {
            result.attempted++
            if (!outbox.markSyncing(scope, item)) continue
            var activeItem = item
            try {
                when (val outcome = syncItemAndResources(scope, item)) {
                    is SyncOutcome.Discarded -> result.synced++
                    is SyncOutcome.Synced -> {
                        activeItem = outcome.item
                        applySuccess(scope, outcome.item, outcome.memo)
                        val latestLocal = local.getMemo(scope, outcome.memo.id) ?: outcome.memo
                        val latestJson = EdgeJson.encodeToString(JsonElement.serializer(), latestLocal.contentJson)
                        pendingResources.cleanupAfterMemoSync(scope, outcome.memo.id, latestLocal.contentMarkdown, latestJson)
                        result.synced++
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val conflict = (e as? ApiException)?.isRevisionConflict == true
                Log.w(TAG, "sync ${activeItem.id} failed", e)
                outbox.markFailed(
                    scope, activeItem,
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

    private suspend fun syncItemAndResources(scope: String, item: OutboxEntity): SyncOutcome {
        val preUploaded = pendingResources.uploadedMap(scope)
        if (item.kind == KIND_CREATE) {
            val raw = item.createPayload()
            val md = PendingResourceStore.rewriteUrls(raw.contentMarkdown, preUploaded)
            val json = raw.contentJson?.let { PendingResourceStore.rewriteUrls(it, preUploaded) }
            val localIds = PendingResourceStore.referencedLocalIds(md, json)
            if (localIds.isEmpty()) {
                val created = client.createMemo(
                    CreateMemoBody(
                        notebookId = raw.notebookId,
                        title = raw.title,
                        contentMarkdown = md,
                        contentJson = parseJson(json),
                        tags = raw.tags,
                        createdAt = raw.createdAt,
                    ),
                )
                return SyncOutcome.Synced(item, created)
            }

            // Materialize the memo without local placeholder URLs, then upload resources onto its server id.
            val created = client.createMemo(
                CreateMemoBody(
                    notebookId = raw.notebookId,
                    title = raw.title,
                    contentMarkdown = PendingResourceStore.stripLocalPlaceholdersFromMarkdown(md),
                    contentJson = null,
                    tags = raw.tags,
                    createdAt = raw.createdAt,
                ),
            )
            local.replaceLocalMemoId(scope, item.memoId, mergeServerBase(local.getMemo(scope, item.memoId), created))
            pendingResources.reassignMemo(scope, item.memoId, created.id)
            val promoted = outbox.promoteCreateAfterMaterialize(scope, item, created)
            if (promoted == null) {
                runCatching { client.deleteMemo(created.id) }
                pendingResources.deleteForMemo(scope, created.id)
                return SyncOutcome.Discarded
            }
            val updatedPayload = uploadAndRewriteForUpdate(scope, created.id, promoted.updatePayload())
            val memo = applyMemoUpdate(scope, created.id, updatedPayload)
            return SyncOutcome.Synced(promoted, memo)
        }

        val rawUpdate = item.updatePayload()
        var targetId = item.memoId
        if (targetId.startsWith("local:")) {
            val mapped = local.remoteIdFor(scope, targetId)
            if (mapped != null) {
                targetId = mapped
                pendingResources.reassignMemo(scope, item.memoId, targetId)
            } else {
                val localMemo = local.getMemo(scope, targetId)
                val created = client.createMemo(
                    CreateMemoBody(
                        notebookId = rawUpdate.notebookId,
                        title = rawUpdate.title,
                        contentMarkdown = PendingResourceStore.stripLocalPlaceholdersFromMarkdown(rawUpdate.contentMarkdown),
                        contentJson = null,
                        tags = rawUpdate.tags,
                        createdAt = localMemo?.createdAt,
                    ),
                )
                local.replaceLocalMemoId(scope, targetId, mergeServerBase(localMemo, created))
                pendingResources.reassignMemo(scope, targetId, created.id)
                targetId = created.id
            }
        }
        val updatedPayload = uploadAndRewriteForUpdate(scope, targetId, rawUpdate)
        val memo = applyMemoUpdate(scope, targetId, updatedPayload)
        return SyncOutcome.Synced(item, memo)
    }

    private suspend fun uploadAndRewriteForUpdate(
        scope: String,
        memoId: String,
        payload: MemoUpdatePayload,
    ): MemoUpdatePayload {
        val replacements = LinkedHashMap<String, String>()
        replacements.putAll(pendingResources.uploadedMap(scope))
        var md = PendingResourceStore.rewriteUrls(payload.contentMarkdown, replacements)
        var json = payload.contentJson?.let { PendingResourceStore.rewriteUrls(it, replacements) }

        val localIds = PendingResourceStore.referencedLocalIds(md, json)
        if (localIds.isNotEmpty() && !memoId.startsWith("local:")) {
            val uploadedNow = LinkedHashMap<String, String>()
            for (localId in localIds) {
                val row = pendingResources.get(scope, localId)
                    ?: throw IOException(AppI18n.t("待上传的本地附件已丢失（$localId）", "Pending local attachment is missing ($localId)"))
                val existingRemote = row.remoteUrl?.takeIf { it.isNotBlank() }
                if (existingRemote != null) {
                    uploadedNow[row.placeholderUrl] = existingRemote
                    continue
                }
                val file = pendingResources.fileFor(row)
                if (!file.isFile || file.length() <= 0L) {
                    pendingResources.markFailed(scope, row, AppI18n.t("本地附件文件已丢失", "Local attachment file is missing"), retry = false)
                    throw IOException(
                        AppI18n.t(
                            "待上传的本地附件文件已丢失：${row.filename}",
                            "Pending local attachment file is missing: ${row.filename}",
                        ),
                    )
                }
                pendingResources.markUploading(scope, row.id)
                try {
                    val resource = client.uploadMemoResource(
                        memoId = memoId,
                        file = file,
                        filename = row.filename,
                        mimeType = row.mimeType,
                    )
                    val remoteUrl = resource.url.takeIf { it.contains("/api/v1/resources/") }
                        ?: "/api/v1/resources/${resource.id}/blob"
                    resourceCache.putCachedFromFile(client, remoteUrl, file, row.mimeType)
                    pendingResources.markUploaded(scope, row.id, resource.id, remoteUrl)
                    uploadedNow[row.placeholderUrl] = remoteUrl
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val retryable = e !is ApiException || e.status == 408 || e.status == 429 || e.status >= 500
                    pendingResources.markFailed(scope, row, e.message ?: e.javaClass.simpleName, retry = retryable)
                    throw e
                }
            }
            if (uploadedNow.isNotEmpty()) {
                replacements.putAll(uploadedNow)
                md = PendingResourceStore.rewriteUrls(md, uploadedNow)
                json = json?.let { PendingResourceStore.rewriteUrls(it, uploadedNow) }
            }
        }

        if (replacements.isNotEmpty()) {
            local.rewriteMemoResourceUrls(scope, memoId, replacements)
            outbox.rewritePendingUrls(scope, memoId, replacements)
            onResourcesRewritten(memoId, replacements)
        }
        return payload.copy(memoId = memoId, contentMarkdown = md, contentJson = json)
    }

    private suspend fun applyMemoUpdate(scope: String, memoId: String, p: MemoUpdatePayload): MemoDetail {
        if (memoId.startsWith("local:")) return recreate(scope, p)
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
            if (shouldRecreateMissing(scope, memoId, p, e)) return recreate(scope, p)
            throw e
        }
    }

    /** Only a never-synced local draft is recreated; a real server memo that 404s was deleted elsewhere. */
    private suspend fun shouldRecreateMissing(scope: String, memoId: String, p: MemoUpdatePayload, e: ApiException): Boolean {
        if (!e.isMemoNotFound) return false
        if (memoId.startsWith("local:") || p.expectedContentHash.startsWith("local:")) return true
        return local.getMemo(scope, memoId)?.contentHash?.startsWith("local:") == true
    }

    private suspend fun recreate(scope: String, p: MemoUpdatePayload): MemoDetail {
        val localIds = PendingResourceStore.referencedLocalIds(p.contentMarkdown, p.contentJson)
        val created = client.createMemo(
            CreateMemoBody(
                notebookId = p.notebookId,
                title = p.title,
                contentMarkdown = PendingResourceStore.stripLocalPlaceholdersFromMarkdown(p.contentMarkdown),
                contentJson = if (localIds.isEmpty()) parseJson(p.contentJson) else null,
                tags = p.tags,
            ),
        )
        if (localIds.isEmpty()) return created
        pendingResources.reassignMemo(scope, p.memoId, created.id)
        val rewritten = uploadAndRewriteForUpdate(scope, created.id, p.copy(expectedRevision = created.revision, expectedContentHash = created.contentHash))
        return applyMemoUpdate(scope, created.id, rewritten)
    }

    private fun parseJson(raw: String?): JsonElement? =
        raw?.takeIf { it.isNotBlank() }?.let { runCatching { EdgeJson.parseToJsonElement(it) }.getOrNull() }

    private companion object {
        const val TAG = "OutboxFlusher"
    }
}
