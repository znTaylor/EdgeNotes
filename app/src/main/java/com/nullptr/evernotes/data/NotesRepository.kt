package com.nullptr.evernotes.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.nullptr.evernotes.data.api.ApiClient
import com.nullptr.evernotes.data.api.ApiException
import com.nullptr.evernotes.data.api.EdgeJson
import com.nullptr.evernotes.data.api.MemoDetail
import com.nullptr.evernotes.data.api.Notebook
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
import com.nullptr.evernotes.data.sync.toDetail
import com.nullptr.evernotes.data.sync.toNotebook
import com.nullptr.evernotes.editor.PreparedUploadFile
import com.nullptr.evernotes.editor.ResourceCache
import com.nullptr.evernotes.editor.ResourceDocumentCodec
import com.nullptr.evernotes.editor.ResourceTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonElement
import java.io.IOException
import java.util.UUID

data class NotebookNode(val notebook: Notebook, val depth: Int, val hasChildren: Boolean)

data class InsertedResource(
    val url: String,
    val filename: String,
    val mimeType: String,
    val byteSize: Long,
    val isOfflineStaged: Boolean,
    val resolvedMemoId: String,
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

    fun memos(scope: String, notebookIds: List<String>?, query: String, limit: Int = 500): Flow<List<MemoListRow>> {
        val pattern = query.trim().takeIf { it.isNotEmpty() }?.let { "%${escapeLike(it)}%" } ?: ""
        return if (notebookIds == null) db.memos().observeAll(scope, pattern, limit)
        else db.memos().observeInNotebooks(scope, notebookIds, pattern, limit)
    }

    fun memo(scope: String, id: String): Flow<MemoDetail?> = db.memos().observe(scope, id).map { it?.toDetail() }

    suspend fun resolveMemo(scope: String, id: String): MemoDetail? = local.resolveMemo(scope, id)

    fun pendingResourceCount(scope: String): Flow<Int> = pendingResources.observePendingCount(scope)

    /** Creates an empty note locally; it reaches the server on the next sync. */
    suspend fun createLocalMemo(scope: String, notebookId: String): MemoDetail {
        val now = EdgeTime.now()
        val id = "local:${UUID.randomUUID()}"
        val memo = MemoDetail(
            id = id, notebookId = notebookId, title = "", createdAt = now, updatedAt = now,
            contentHash = "local:$id",
        )
        local.upsertMemo(scope, memo)
        outbox.enqueueCreate(
            scope,
            MemoCreatePayload(
                memoId = id, title = "", contentMarkdown = "", contentJson = null,
                notebookId = notebookId, tags = emptyList(), createdAt = now,
            ),
        )
        return memo
    }

    /** Saves an edit to the mirror and queues it for upload. */
    suspend fun saveLocal(scope: String, memoId: String, title: String, markdown: String, contentJson: String?) {
        val current = local.resolveMemo(scope, memoId) ?: return
        val uploadedMap = pendingResources.uploadedMap(scope)
        val effectiveMarkdown = PendingResourceStore.rewriteUrls(markdown, uploadedMap)
        val rawJson = contentJson
            ?: if (effectiveMarkdown == current.contentMarkdown && effectiveMarkdown.isNotBlank()) {
                EdgeJson.encodeToString(JsonElement.serializer(), current.contentJson)
            } else {
                null
            }
        val payloadJson = rawJson?.let { PendingResourceStore.rewriteUrls(it, uploadedMap) }

        val trimmedTitle = title.trim().take(MAX_TITLE)
        val json = payloadJson?.let { runCatching { EdgeJson.parseToJsonElement(it) }.getOrNull() }
        val text = plainText(effectiveMarkdown)
        val updated = current.copy(
            title = trimmedTitle,
            contentMarkdown = effectiveMarkdown,
            contentJson = json ?: current.contentJson,
            contentText = text,
            excerpt = text.take(160),
            updatedAt = EdgeTime.now(),
        )
        local.upsertMemo(scope, updated)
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
        if (isOnline) {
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
            isOfflineStaged = true,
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
        require(cleanName.isNotEmpty()) { "文件名不能为空" }
        val current = local.resolveMemo(scope, memoId) ?: return null
        if (PendingResourceStore.isLocalResourceId(target.resourceId)) {
            pendingResources.updateFilename(scope, target.resourceId, cleanName)
        } else {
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
        } else {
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
        outbox.cancelMemo(scope, memoId)
        pendingResources.deleteForMemo(scope, memoId)
        local.deleteMemo(scope, memoId)
    }

    /** Moves a note to the server trash. Notes that never reached the server are dropped locally. */
    suspend fun deleteMemo(session: Session, memoId: String) {
        val scope = session.scope
        val memo = local.resolveMemo(scope, memoId) ?: return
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
        val notebook = clientFor(session).createNotebook(name.trim(), parentId)
        local.upsertNotebook(session.scope, notebook)
        return notebook
    }

    fun outboxItems(scope: String) = outbox.observe(scope)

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
            local.upsertMemo(scope, clientFor(session).getMemo(item.memoId))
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
