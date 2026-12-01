package com.nullptr.evernotes.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.nullptr.evernotes.data.api.ApiClient
import com.nullptr.evernotes.data.api.ApiException
import com.nullptr.evernotes.data.api.CreateTemplateBody
import com.nullptr.evernotes.data.api.EdgeJson
import com.nullptr.evernotes.data.api.MemoDetail
import com.nullptr.evernotes.data.api.MemoRevision
import com.nullptr.evernotes.data.api.MemoTemplate
import com.nullptr.evernotes.data.api.MemoTemplateGalleryEntry
import com.nullptr.evernotes.data.api.Notebook
import com.nullptr.evernotes.data.api.TagSummary
import com.nullptr.evernotes.data.api.UpdateMemoBody
import com.nullptr.evernotes.data.api.UpdateNotebookBody
import com.nullptr.evernotes.data.api.isInbox
import com.nullptr.evernotes.data.db.AppDatabase
import com.nullptr.evernotes.data.db.MemoListRow
import com.nullptr.evernotes.data.db.OutboxEntity
import com.nullptr.evernotes.data.db.PendingResourceEntity
import com.nullptr.evernotes.data.session.Session
import com.nullptr.evernotes.data.sync.EdgeTime
import com.nullptr.evernotes.data.sync.LocalStore
import com.nullptr.evernotes.data.sync.MemoCreatePayload
import com.nullptr.evernotes.data.sync.MemoUpdatePayload
import com.nullptr.evernotes.data.sync.OutboxStore
import com.nullptr.evernotes.data.sync.PendingResourceStore
import com.nullptr.evernotes.data.sync.SyncCoordinator
import com.nullptr.evernotes.data.sync.createPayload
import com.nullptr.evernotes.data.sync.toDetail
import com.nullptr.evernotes.data.sync.toNotebook
import com.nullptr.evernotes.data.sync.updatePayload
import com.nullptr.evernotes.editor.PreparedUploadFile
import com.nullptr.evernotes.editor.ResourceCache
import com.nullptr.evernotes.editor.ResourceDocumentCodec
import com.nullptr.evernotes.editor.ResourceTarget
import com.nullptr.evernotes.i18n.AppI18n
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonElement
import java.io.IOException
import java.util.UUID

data class NotebookNode(val notebook: Notebook, val depth: Int, val hasChildren: Boolean)

data class TemplateSeed(
    val templateId: String? = null,
    val name: String,
    val description: String = "",
    val title: String = "",
    val contentMarkdown: String = "",
    val tags: List<String> = emptyList(),
)

data class InsertedResource(
    val url: String,
    val filename: String,
    val mimeType: String,
    val byteSize: Long,
    val isOfflineStaged: Boolean,
    val resolvedMemoId: String,
)

data class BatchOpResult(
    val succeeded: Int,
    val failed: Int,
    val firstError: String? = null,
)

/** UI-facing note operations. Reads come from the local mirror; writes go local first, then the outbox. */
class NotesRepository(
    private val db: AppDatabase,
    private val local: LocalStore,
    private val outbox: OutboxStore,
    private val pendingResources: PendingResourceStore,
    private val resourceCache: ResourceCache,
    private val sync: SyncCoordinator,
    private val clientFor: (Session) -> ApiClient,
) {
    fun notebooks(scope: String): Flow<List<Notebook>> =
        combine(db.notebooks().observeAll(scope), db.memos().observeCounts(scope)) { rows, counts ->
            val byId = counts.associate { it.notebookId to it.count }
            rows.map { it.toNotebook().copy(memoCount = byId[it.id] ?: 0) }
        }

    fun memos(
        scope: String,
        notebookIds: List<String>?,
        query: String,
        tag: String? = null,
        limit: Int = 500,
    ): Flow<List<MemoListRow>> {
        val pattern = query.trim().takeIf { it.isNotEmpty() }?.let { "%${escapeLike(it)}%" } ?: ""
        val cleanTag = tag?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanTag == null) {
            return if (notebookIds == null) db.memos().observeAll(scope, pattern, limit)
            else db.memos().observeInNotebooks(scope, notebookIds, pattern, limit)
        }
        val candidates = if (notebookIds == null) {
            db.memos().observeAllTaggedCandidates(scope, pattern)
        } else {
            db.memos().observeInNotebooksTaggedCandidates(scope, notebookIds, pattern)
        }
        return candidates.map { rows ->
            rows.asSequence()
                .filter { MemoTags.hasExactTag(MemoTags.extractTagsFromMemoJson(it.dataJson), cleanTag) }
                .take(limit)
                .map { it.toListRow() }
                .toList()
        }
    }

    fun deletedMemos(scope: String, query: String, limit: Int = 500): Flow<List<MemoListRow>> {
        val pattern = query.trim().takeIf { it.isNotEmpty() }?.let { "%${escapeLike(it)}%" } ?: ""
        return db.memos().observeDeleted(scope, pattern, limit)
    }

    fun deletedCount(scope: String): Flow<Int> = db.memos().observeDeletedCount(scope)

    fun tags(scope: String): Flow<List<TagSummary>> =
        db.memos().observeTagRows(scope).map { rows ->
            MemoTags.aggregateTags(
                rows.map { it.updatedAt to MemoTags.extractTagsFromMemoJson(it.dataJson) },
            )
        }

    fun memo(scope: String, id: String): Flow<MemoDetail?> = db.memos().observe(scope, id).map { it?.toDetail() }

    suspend fun resolveMemo(scope: String, id: String): MemoDetail? = local.resolveMemo(scope, id)

    fun pendingResourceCount(scope: String): Flow<Int> = pendingResources.observePendingCount(scope)

    suspend fun ensureLocalInbox(): Notebook = local.ensureLocalInbox(Session.LOCAL_SCOPE)

    /** Creates an empty or prefilled note locally; it reaches the server on the next sync. */
    suspend fun createLocalMemo(
        scope: String,
        notebookId: String,
        title: String = "",
        contentMarkdown: String = "",
        tags: List<String> = emptyList(),
    ): MemoDetail {
        val now = EdgeTime.now()
        val id = "local:${UUID.randomUUID()}"
        val trimmedTitle = title.trim().take(MAX_TITLE)
        val normalizedTags = MemoTags.normalize(tags)
        val text = plainText(contentMarkdown)
        val memo = MemoDetail(
            id = id,
            notebookId = notebookId,
            title = trimmedTitle,
            excerpt = text.take(160),
            tags = normalizedTags,
            createdAt = now,
            updatedAt = now,
            contentMarkdown = contentMarkdown,
            contentText = text,
            contentHash = "local:$id",
        )
        local.upsertMemo(scope, memo)
        if (Session.isLocalScope(scope)) return memo
        outbox.enqueueCreate(
            scope,
            MemoCreatePayload(
                memoId = id,
                title = trimmedTitle,
                contentMarkdown = contentMarkdown,
                contentJson = null,
                notebookId = notebookId,
                tags = normalizedTags,
                createdAt = now,
            ),
        )
        if (trimmedTitle.isNotEmpty() || contentMarkdown.isNotBlank() || normalizedTags.isNotEmpty()) {
            sync.requestSync()
        }
        return memo
    }

    /** Saves an edit to the mirror and queues it for upload (cloud mode only). */
    suspend fun saveLocal(scope: String, memoId: String, title: String, markdown: String, contentJson: String?) {
        val current = local.resolveMemo(scope, memoId) ?: return
        val isLocal = Session.isLocalScope(scope)
        val uploadedMap = if (isLocal) emptyMap() else pendingResources.uploadedMap(scope)
        val effectiveMarkdown = if (uploadedMap.isEmpty()) markdown else PendingResourceStore.rewriteUrls(markdown, uploadedMap)
        val rawJson = contentJson
            ?: if (effectiveMarkdown == current.contentMarkdown && effectiveMarkdown.isNotBlank()) {
                EdgeJson.encodeToString(JsonElement.serializer(), current.contentJson)
            } else {
                null
            }
        val payloadJson = if (uploadedMap.isEmpty()) rawJson else rawJson?.let { PendingResourceStore.rewriteUrls(it, uploadedMap) }

        val trimmedTitle = title.trim().take(MAX_TITLE)
        val json = payloadJson?.let { runCatching { EdgeJson.parseToJsonElement(it) }.getOrNull() }
        val nextContentJson = when {
            json != null -> json
            effectiveMarkdown == current.contentMarkdown -> current.contentJson
            else -> MemoDetail.EMPTY_DOC
        }
        val text = plainText(effectiveMarkdown)
        val updated = current.copy(
            title = trimmedTitle,
            contentMarkdown = effectiveMarkdown,
            contentJson = nextContentJson,
            contentText = text,
            excerpt = text.take(160),
            updatedAt = EdgeTime.now(),
        )
        local.upsertMemo(scope, updated)
        if (isLocal) return
        outbox.enqueueUpdate(
            scope,
            MemoUpdatePayload(
                memoId = updated.id,
                expectedRevision = current.revision,
                expectedContentHash = current.contentHash,
                title = trimmedTitle,
                contentMarkdown = effectiveMarkdown,
                contentJson = payloadJson,
                notebookId = updated.notebookId,
                tags = updated.tags,
            ),
        )
        sync.requestSync()
    }

    /**
     * Uploads a prepared image or attachment immediately via chunked upload when online,
     * or stages it durably in [PendingResourceStore] when offline / unreachable.
     */
    suspend fun uploadOrStageResource(
        session: Session,
        memoId: String,
        prepared: PreparedUploadFile,
        isOnline: Boolean,
        onProgress: (uploadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): InsertedResource {
        val kind = if (prepared.isImage) PendingResourceEntity.KIND_IMAGE else PendingResourceEntity.KIND_ATTACHMENT
        if (!session.isLocal && isOnline) {
            try {
                val serverMemoId = sync.materializeMemo(memoId)
                val client = clientFor(session)
                val resource = client.uploadMemoResource(
                    memoId = serverMemoId,
                    file = prepared.file,
                    filename = prepared.filename,
                    mimeType = prepared.mimeType,
                    onProgress = onProgress,
                )
                val url = resource.url.takeIf { it.contains("/api/v1/resources/") }
                    ?: "/api/v1/resources/${resource.id}/blob"
                resourceCache.putCachedFromFile(client, url, prepared.file, prepared.mimeType)
                prepared.file.delete()
                return InsertedResource(
                    url = url,
                    filename = resource.filename?.takeIf { it.isNotBlank() } ?: prepared.filename,
                    mimeType = resource.mimeType?.takeIf { it.isNotBlank() } ?: prepared.mimeType,
                    byteSize = resource.byteSize.takeIf { it > 0L } ?: prepared.byteSize,
                    isOfflineStaged = false,
                    resolvedMemoId = serverMemoId,
                )
            } catch (e: CancellationException) {
                prepared.file.delete()
                throw e
            } catch (e: ApiException) {
                val transient = e.status == 408 || e.status == 429 || e.status >= 500
                if (!transient) {
                    prepared.file.delete()
                    throw e
                }
            } catch (_: IOException) {
                // Network unreachable or dropped mid-upload: fall through to durable offline staging.
            }
        }

        val currentId = local.resolveMemo(session.scope, memoId)?.id ?: memoId
        val staged = pendingResources.stageFile(
            scope = session.scope,
            memoId = currentId,
            sourceFile = prepared.file,
            filename = prepared.filename,
            mimeType = prepared.mimeType,
            kind = kind,
        )
        return InsertedResource(
            url = staged.placeholderUrl,
            filename = staged.filename,
            mimeType = staged.mimeType,
            byteSize = staged.byteSize,
            isOfflineStaged = !session.isLocal,
            resolvedMemoId = currentId,
        )
    }

    suspend fun renameResource(
        session: Session,
        memoId: String,
        target: ResourceTarget,
        newFilename: String,
        currentSnapshot: Pair<String, String>?,
    ): MemoDetail? {
        val scope = session.scope
        val cleanName = ResourceDocumentCodec.sanitizeFilename(newFilename).trim()
        require(cleanName.isNotEmpty()) { AppI18n.t("文件名不能为空", "File name cannot be empty") }
        val current = local.resolveMemo(scope, memoId) ?: return null
        if (PendingResourceStore.isLocalResourceId(target.resourceId)) {
            pendingResources.updateFilename(scope, target.resourceId, cleanName)
        } else if (!session.isLocal) {
            clientFor(session).renameResource(target.resourceId, cleanName)
        }
        val baseJson = currentSnapshot?.second?.takeIf { it.isNotBlank() }
            ?: EdgeJson.encodeToString(JsonElement.serializer(), current.contentJson)
        val baseMd = currentSnapshot?.first ?: current.contentMarkdown
        val (nextJson, nextMd) = ResourceDocumentCodec.renameResourceInDoc(baseJson, baseMd, target, cleanName)
        saveLocal(scope, current.id, current.title.orEmpty(), nextMd, nextJson)
        return local.resolveMemo(scope, current.id)
    }

    suspend fun deleteResource(
        session: Session,
        memoId: String,
        target: ResourceTarget,
        currentSnapshot: Pair<String, String>?,
    ): MemoDetail? {
        val scope = session.scope
        val current = local.resolveMemo(scope, memoId) ?: return null
        if (PendingResourceStore.isLocalResourceId(target.resourceId)) {
            pendingResources.delete(scope, target.resourceId)
        } else if (!session.isLocal) {
            clientFor(session).deleteResource(target.resourceId)
        }
        val baseJson = currentSnapshot?.second?.takeIf { it.isNotBlank() }
            ?: EdgeJson.encodeToString(JsonElement.serializer(), current.contentJson)
        val baseMd = currentSnapshot?.first ?: current.contentMarkdown
        val (nextJson, nextMd) = ResourceDocumentCodec.deleteResourceFromDoc(baseJson, baseMd, target)
        saveLocal(scope, current.id, current.title.orEmpty(), nextMd, nextJson)
        return local.resolveMemo(scope, current.id)
    }

    /** Removes a note that was never uploaded (e.g. a new note left empty). */
    suspend fun discardLocal(scope: String, memoId: String) {
        if (!Session.isLocalScope(scope)) outbox.cancelMemo(scope, memoId)
        pendingResources.deleteForMemo(scope, memoId)
        local.deleteMemo(scope, memoId)
    }

    /** Moves a note to trash. In cloud mode, never-synced local drafts are dropped locally. */
    suspend fun deleteMemo(session: Session, memoId: String) {
        val scope = session.scope
        val memo = local.resolveMemo(scope, memoId) ?: return
        if (session.isLocal) {
            val now = EdgeTime.now()
            local.upsertMemo(
                scope,
                memo.copy(
                    isDeleted = true,
                    deletedAt = now,
                    updatedAt = now,
                ),
            )
            return
        }
        if (memo.id.startsWith("local:") || memo.contentHash.startsWith("local:")) {
            discardLocal(scope, memo.id)
            return
        }
        clientFor(session).deleteMemo(memo.id)
        outbox.cancelMemo(scope, memo.id)
        pendingResources.deleteForMemo(scope, memo.id)
        local.upsertMemo(scope, memo.copy(isDeleted = true, deletedAt = EdgeTime.now()))
        sync.requestSync(0)
    }

    suspend fun createNotebook(session: Session, name: String, parentId: String?): Notebook {
        val clean = name.trim()
        require(clean.isNotEmpty()) { AppI18n.t("笔记本名称不能为空", "Notebook name cannot be empty") }
        if (session.isLocal) {
            val now = EdgeTime.now()
            val notebook = Notebook(
                id = "local_nb:${UUID.randomUUID()}",
                parentId = parentId,
                name = clean,
                sortOrder = System.currentTimeMillis(),
                createdAt = now,
                updatedAt = now,
            )
            local.upsertNotebook(session.scope, notebook)
            return notebook
        }
        val notebook = clientFor(session).createNotebook(clean, parentId)
        local.upsertNotebook(session.scope, notebook)
        return notebook
    }

    suspend fun renameNotebook(session: Session, notebookId: String, newName: String): Notebook {
        val clean = newName.trim()
        require(clean.isNotEmpty()) { AppI18n.t("笔记本名称不能为空", "Notebook name cannot be empty") }
        if (session.isLocal) {
            val scope = session.scope
            val existing = local.getNotebooks(scope).firstOrNull { it.id == notebookId }
                ?: throw IllegalArgumentException(AppI18n.t("笔记本不存在", "Notebook not found"))
            val updated = existing.copy(name = clean, updatedAt = EdgeTime.now())
            local.upsertNotebook(scope, updated)
            return updated
        }
        val notebook = clientFor(session).updateNotebook(notebookId, UpdateNotebookBody(name = clean))
        local.upsertNotebook(session.scope, notebook)
        sync.requestSync(0)
        return notebook
    }

    suspend fun deleteNotebook(session: Session, notebookId: String) {
        val scope = session.scope
        val allNotebooks = local.getNotebooks(scope)
        val subtree = subtreeIds(allNotebooks, notebookId).ifEmpty { listOf(notebookId) }
        val targetSet = subtree.toSet()
        if (allNotebooks.any { it.id in targetSet && it.isInbox() }) {
            throw IllegalArgumentException(AppI18n.t("等待分类不能删除", "Uncategorized cannot be deleted"))
        }
        if (session.isLocal) {
            local.markNotebookTreeTrashed(scope, subtree, EdgeTime.now(), softDeleteLocalMemos = true)
            return
        }
        val client = clientFor(session)
        try {
            client.trashNotebook(notebookId)
        } catch (e: ApiException) {
            if (e.status == 404 && e.code == null) {
                try {
                    client.deleteNotebook(notebookId)
                } catch (delErr: ApiException) {
                    if (delErr.code == "notebook_not_empty" || delErr.status == 409) {
                        throw ApiException(
                            status = delErr.status,
                            code = delErr.code,
                            message = AppI18n.t(
                                "该笔记本或其子笔记本下仍有笔记，请先移动或删除笔记后再试",
                                "This notebook or its sub-notebooks still contain notes. Move or delete them first.",
                            ),
                        )
                    }
                    throw delErr
                }
            } else {
                throw e
            }
        }
        val affected = local.markNotebookTreeTrashed(scope, subtree, EdgeTime.now())
        for (memoId in affected) {
            pendingResources.deleteForMemo(scope, memoId)
        }
        sync.requestSync(0)
    }

    suspend fun togglePin(session: Session, memoId: String): MemoDetail? {
        val scope = session.scope
        val current = local.resolveMemo(scope, memoId) ?: return null
        if (current.isDeleted) return null
        if (session.isLocal) {
            val updated = current.copy(isPinned = !current.isPinned, updatedAt = EdgeTime.now())
            local.upsertMemo(scope, updated)
            return updated
        }
        val targetId = if (current.id.startsWith("local:") || current.contentHash.startsWith("local:")) {
            sync.materializeMemo(current.id)
        } else {
            current.id
        }
        val refreshed = local.resolveMemo(scope, targetId) ?: current
        val updated = clientFor(session).updateMemo(targetId, UpdateMemoBody(isPinned = !refreshed.isPinned))
        val nextLocal = if (outbox.hasPending(scope, updated.id)) {
            refreshed.copy(isPinned = updated.isPinned, updatedAt = updated.updatedAt)
        } else {
            updated
        }
        local.upsertMemo(scope, nextLocal)
        sync.requestSync(0)
        return nextLocal
    }

    suspend fun moveMemo(session: Session, memoId: String, targetNotebookId: String): MemoDetail? {
        val scope = session.scope
        val current = local.resolveMemo(scope, memoId) ?: return null
        if (current.isDeleted || current.notebookId == targetNotebookId || targetNotebookId.isBlank()) {
            return current
        }
        if (session.isLocal) {
            val updated = current.copy(notebookId = targetNotebookId, updatedAt = EdgeTime.now())
            local.upsertMemo(scope, updated)
            return updated
        }
        if (!current.id.startsWith("local:") && !outbox.hasPending(scope, current.id)) {
            try {
                val updated = clientFor(session).updateMemo(current.id, UpdateMemoBody(notebookId = targetNotebookId))
                local.upsertMemo(scope, updated)
                sync.requestSync(0)
                return updated
            } catch (_: IOException) {
                // Offline: fall through to local-first outbox queue.
            }
        }
        val updated = current.copy(notebookId = targetNotebookId, updatedAt = EdgeTime.now())
        saveMetadataOffline(scope, updated, current.revision, current.contentHash)
        return updated
    }

    suspend fun updateMemoTags(session: Session, memoId: String, rawTags: List<String>): MemoDetail? {
        val scope = session.scope
        val current = local.resolveMemo(scope, memoId) ?: return null
        if (current.isDeleted) return current
        val normalized = MemoTags.normalize(rawTags)
        if (normalized == current.tags) return current
        if (session.isLocal) {
            val updated = current.copy(tags = normalized, updatedAt = EdgeTime.now())
            local.upsertMemo(scope, updated)
            return updated
        }
        if (!current.id.startsWith("local:") && !outbox.hasPending(scope, current.id)) {
            try {
                val updated = clientFor(session).updateMemo(current.id, UpdateMemoBody(tags = normalized))
                local.upsertMemo(scope, updated)
                sync.requestSync(0)
                return updated
            } catch (_: IOException) {
                // Offline: fall through to local-first outbox queue.
            }
        }
        val updated = current.copy(tags = normalized, updatedAt = EdgeTime.now())
        saveMetadataOffline(scope, updated, current.revision, current.contentHash)
        return updated
    }

    private suspend fun saveMetadataOffline(
        scope: String,
        updated: MemoDetail,
        expectedRevision: Int,
        expectedHash: String,
    ) {
        local.upsertMemo(scope, updated)
        val jsonStr = EdgeJson.encodeToString(JsonElement.serializer(), updated.contentJson)
        outbox.enqueueUpdate(
            scope,
            MemoUpdatePayload(
                memoId = updated.id,
                expectedRevision = expectedRevision,
                expectedContentHash = expectedHash,
                title = updated.title.orEmpty(),
                contentMarkdown = updated.contentMarkdown,
                contentJson = jsonStr,
                notebookId = updated.notebookId,
                tags = updated.tags,
            ),
        )
        sync.requestSync()
    }

    suspend fun restoreMemo(session: Session, memoId: String): MemoDetail {
        if (session.isLocal) {
            val scope = session.scope
            val memo = local.resolveMemo(scope, memoId) ?: throw IllegalStateException(AppI18n.t("笔记不存在", "Note not found"))
            val inbox = local.ensureLocalInbox(scope)
            val existingIds = local.getNotebooks(scope).map { it.id }.toSet()
            val targetNb = LocalWorkspaceRules.resolveRestoreNotebookId(
                originalNotebookId = memo.notebookId,
                existingNotebookIds = existingIds,
                fallbackInboxId = inbox.id,
            )
            val restored = memo.copy(
                notebookId = targetNb,
                isDeleted = false,
                deletedAt = null,
                updatedAt = EdgeTime.now(),
            )
            local.upsertMemo(scope, restored)
            return restored
        }
        val restored = clientFor(session).restoreMemo(memoId)
        local.upsertMemo(session.scope, restored)
        sync.requestSync(0)
        return restored
    }

    suspend fun permanentDeleteMemo(session: Session, memoId: String) {
        val scope = session.scope
        val memo = local.resolveMemo(scope, memoId)
        val id = memo?.id ?: memoId
        if (session.isLocal) {
            pendingResources.deleteForMemo(scope, id)
            local.deleteMemo(scope, id)
            return
        }
        if (id.startsWith("local:") || memo?.contentHash?.startsWith("local:") == true) {
            discardLocal(scope, id)
            return
        }
        clientFor(session).deleteMemo(id, permanent = true)
        outbox.cancelMemo(scope, id)
        pendingResources.deleteForMemo(scope, id)
        local.deleteMemo(scope, id)
        sync.requestSync(0)
    }

    suspend fun emptyTrash(session: Session): Int {
        if (session.isLocal) {
            val scope = session.scope
            val deletedIds = local.getDeletedMemoIds(scope)
            for (id in deletedIds) {
                pendingResources.deleteForMemo(scope, id)
            }
            local.deleteAllDeletedMemos(scope)
            return deletedIds.size
        }
        val deleted = clientFor(session).emptyTrash()
        local.deleteAllDeletedMemos(session.scope)
        sync.requestSync(0)
        return deleted
    }

    suspend fun renameTag(session: Session, oldTag: String, newName: String) {
        val clean = newName.trim().trimStart('#').trim()
        require(clean.isNotEmpty()) { AppI18n.t("标签名称不能为空", "Tag name cannot be empty") }
        if (session.isLocal) {
            val scope = session.scope
            val now = EdgeTime.now()
            val updated = local.getActiveTaggedMemos(scope).mapNotNull { memo ->
                val nextTags = LocalWorkspaceRules.renameTagInList(memo.tags, oldTag, clean)
                    ?: return@mapNotNull null
                if (nextTags == memo.tags) return@mapNotNull null
                memo.copy(tags = nextTags, updatedAt = now)
            }
            if (updated.isNotEmpty()) {
                local.upsertMemos(scope, updated)
            }
            return
        }
        clientFor(session).renameTag(oldTag, clean)
        sync.syncNow(force = true)
    }

    suspend fun deleteTag(session: Session, tag: String) {
        if (session.isLocal) {
            val scope = session.scope
            val now = EdgeTime.now()
            val updated = local.getActiveTaggedMemos(scope).mapNotNull { memo ->
                val nextTags = LocalWorkspaceRules.removeTagFromList(memo.tags, tag)
                    ?: return@mapNotNull null
                memo.copy(tags = nextTags, updatedAt = now)
            }
            if (updated.isNotEmpty()) {
                local.upsertMemos(scope, updated)
            }
            return
        }
        clientFor(session).deleteTag(tag)
        sync.syncNow(force = true)
    }

    suspend fun listRevisions(session: Session, memoId: String): List<MemoRevision> {
        val resolved = local.resolveMemo(session.scope, memoId)?.id ?: memoId
        return clientFor(session).listMemoRevisions(resolved)
    }

    suspend fun restoreRevision(session: Session, memoId: String, revisionId: String): MemoDetail {
        val scope = session.scope
        val resolved = local.resolveMemo(scope, memoId)?.id ?: memoId
        val restored = clientFor(session).restoreMemoRevision(resolved, revisionId)
        outbox.cancelMemo(scope, restored.id)
        pendingResources.deleteForMemo(scope, restored.id)
        local.upsertMemo(scope, restored)
        sync.requestSync(0)
        return restored
    }

    suspend fun listTemplates(session: Session): List<MemoTemplate> =
        clientFor(session).listTemplates()

    suspend fun listTemplateGallery(session: Session, locale: String = AppI18n.apiLocale): List<MemoTemplateGalleryEntry> =
        clientFor(session).listTemplateGallery(locale)

    suspend fun createTemplateFromMemo(
        session: Session,
        memoId: String,
        name: String,
        description: String? = null,
    ): MemoTemplate {
        val cleanName = name.trim()
        require(cleanName.isNotEmpty()) { AppI18n.t("模板名称不能为空", "Template name cannot be empty") }
        val resolvedId = local.resolveMemo(session.scope, memoId)?.id ?: memoId
        require(!resolvedId.startsWith("local:")) {
            AppI18n.t(
                "请先等待笔记同步到服务器后再存为模板",
                "Wait until the note syncs to the server before saving as a template",
            )
        }
        return clientFor(session).createTemplate(
            CreateTemplateBody(
                name = cleanName,
                description = description?.trim()?.takeIf { it.isNotEmpty() },
                memoId = resolvedId,
            ),
        )
    }

    suspend fun deleteTemplate(session: Session, templateId: String) {
        clientFor(session).deleteTemplate(templateId)
    }

    suspend fun createMemoFromTemplate(
        session: Session,
        notebookId: String,
        seed: TemplateSeed,
    ): MemoDetail {
        if (!session.isLocal && !seed.templateId.isNullOrBlank()) {
            try {
                val created = clientFor(session).useTemplate(seed.templateId, notebookId, AppI18n.apiLocale)
                local.upsertMemo(session.scope, created)
                sync.requestSync(0)
                return created
            } catch (_: IOException) {
                // Offline: fall back to creating locally from the template payload.
            }
        }
        return createLocalMemo(
            scope = session.scope,
            notebookId = notebookId,
            title = seed.title,
            contentMarkdown = seed.contentMarkdown,
            tags = seed.tags,
        )
    }

    fun outboxItems(scope: String) = outbox.observe(scope)

    fun observeMemoOutbox(scope: String, memoId: String) = outbox.observeForMemo(scope, memoId)

    suspend fun fetchServerMemo(session: Session, memoId: String): MemoDetail =
        clientFor(session).getMemo(memoId, includeDeleted = true)

    suspend fun resolveConflictKeepLocal(session: Session, item: OutboxEntity) {
        val remote = fetchServerMemo(session, item.memoId)
        outbox.rebaseConflictToKeepLocal(session.scope, item, remote)
        sync.syncNow(force = true)
    }

    suspend fun resolveConflictUseServer(session: Session, item: OutboxEntity) {
        discardOutboxItem(session, item)
    }

    private fun conflictCopyTitle(rawTitle: String): String {
        val base = rawTitle.trim().ifEmpty { AppI18n.t("无标题笔记", "Untitled Note") }
        return AppI18n.t("${base}（冲突副本）", "$base (Conflict Copy)").take(MAX_TITLE)
    }

    suspend fun resolveConflictSaveLocalAsCopy(session: Session, item: OutboxEntity): MemoDetail {
        val scope = session.scope
        val created = if (item.kind == OutboxEntity.KIND_CREATE) {
            val payload = item.createPayload()
            createLocalMemo(
                scope = scope,
                notebookId = payload.notebookId,
                title = conflictCopyTitle(payload.title),
                contentMarkdown = payload.contentMarkdown,
                tags = payload.tags,
            )
        } else {
            val payload = item.updatePayload()
            createLocalMemo(
                scope = scope,
                notebookId = payload.notebookId,
                title = conflictCopyTitle(payload.title),
                contentMarkdown = payload.contentMarkdown,
                tags = payload.tags,
            )
        }
        discardOutboxItem(session, item)
        return created
    }

    suspend fun batchMoveMemos(session: Session, memoIds: List<String>, targetNotebookId: String): BatchOpResult =
        runBatch(memoIds) { id -> moveMemo(session, id, targetNotebookId) }

    suspend fun batchAddTagsToMemos(session: Session, memoIds: List<String>, rawTags: List<String>): BatchOpResult {
        val toAdd = MemoTags.normalize(rawTags)
        return runBatch(memoIds) { id ->
            val current = local.resolveMemo(session.scope, id) ?: return@runBatch
            if (current.isDeleted) return@runBatch
            val merged = MemoTags.normalize(current.tags + toAdd)
            if (merged != current.tags) {
                updateMemoTags(session, current.id, merged)
            }
        }
    }

    suspend fun batchDeleteMemos(session: Session, memoIds: List<String>): BatchOpResult =
        runBatch(memoIds) { id -> deleteMemo(session, id) }

    suspend fun batchRestoreMemos(session: Session, memoIds: List<String>): BatchOpResult =
        runBatch(memoIds) { id -> restoreMemo(session, id) }

    suspend fun batchPermanentDeleteMemos(session: Session, memoIds: List<String>): BatchOpResult =
        runBatch(memoIds) { id -> permanentDeleteMemo(session, id) }

    private suspend inline fun runBatch(ids: List<String>, crossinline block: suspend (String) -> Unit): BatchOpResult {
        var succeeded = 0
        var failed = 0
        var firstError: String? = null
        for (id in ids) {
            try {
                block(id)
                succeeded++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed++
                if (firstError == null) firstError = e.message ?: e.javaClass.simpleName
            }
        }
        return BatchOpResult(succeeded, failed, firstError)
    }

    /** Drops a queued change and puts the server version back into the mirror. */
    suspend fun discardOutboxItem(session: Session, item: OutboxEntity) {
        val scope = session.scope
        outbox.discard(scope, item.id)
        pendingResources.deleteForMemo(scope, item.memoId)
        if (item.kind == OutboxEntity.KIND_CREATE) {
            local.deleteMemo(scope, item.memoId)
            return
        }
        try {
            local.upsertMemo(scope, clientFor(session).getMemo(item.memoId, includeDeleted = true))
        } catch (e: ApiException) {
            if (e.status == 404) local.deleteMemo(scope, item.memoId) else throw e
        }
    }
    fun lastSyncedAt(scope: String) = local.observeLastSyncedAt(scope)

    companion object {
        private const val MAX_TITLE = 160

        fun isNetworkLikelyAvailable(context: Context): Boolean {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }

        fun escapeLike(value: String) = value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

        /** Rough Markdown → text for local search and excerpts until the server copy arrives. */
        fun plainText(markdown: String): String = markdown
            .replace(Regex("<!--[\\s\\S]*?-->"), " ")
            .replace(Regex("!\\[[^\\]]*]\\([^)]*\\)"), " ")
            .replace(Regex("\\[([^\\]]*)]\\([^)]*\\)"), "$1")
            .replace(Regex("(?m)^\\s{0,3}(#{1,6}|>|[-*+]\\s+\\[[ xX]]|[-*+]|\\d+\\.)\\s+"), "")
            .replace(Regex("[*_`~|]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()

        /** Flattens the notebook forest into display order with depth for indentation. */
        fun flattenTree(notebooks: List<Notebook>, expanded: Set<String>): List<NotebookNode> {
            val ids = notebooks.map { it.id }.toSet()
            val children = notebooks.groupBy { nb -> nb.parentId?.takeIf { it in ids } }
            val out = mutableListOf<NotebookNode>()
            fun visit(parent: String?, depth: Int) {
                for (nb in children[parent].orEmpty()) {
                    val hasChildren = !children[nb.id].isNullOrEmpty()
                    out += NotebookNode(nb, depth, hasChildren)
                    if (hasChildren && nb.id in expanded) visit(nb.id, depth + 1)
                }
            }
            visit(null, 0)
            return out
        }

        /** The notebook and all of its descendants. */
        fun subtreeIds(notebooks: List<Notebook>, rootId: String): List<String> {
            val children = notebooks.groupBy { it.parentId }
            val out = mutableListOf<String>()
            val stack = ArrayDeque(listOf(rootId))
            while (stack.isNotEmpty()) {
                val id = stack.removeLast()
                if (id in out) continue
                out += id
                children[id].orEmpty().forEach { stack.addLast(it.id) }
            }
            return out
        }
    }
}
