package com.nullptr.evernotes.data

import com.nullptr.evernotes.data.api.ApiClient
import com.nullptr.evernotes.data.api.ApiException
import com.nullptr.evernotes.data.api.EdgeJson
import com.nullptr.evernotes.data.api.MemoDetail
import com.nullptr.evernotes.data.api.Notebook
import com.nullptr.evernotes.data.db.AppDatabase
import com.nullptr.evernotes.data.db.MemoListRow
import com.nullptr.evernotes.data.db.OutboxEntity
import com.nullptr.evernotes.data.session.Session
import com.nullptr.evernotes.data.sync.EdgeTime
import com.nullptr.evernotes.data.sync.LocalStore
import com.nullptr.evernotes.data.sync.MemoCreatePayload
import com.nullptr.evernotes.data.sync.MemoUpdatePayload
import com.nullptr.evernotes.data.sync.OutboxStore
import com.nullptr.evernotes.data.sync.SyncCoordinator
import com.nullptr.evernotes.data.sync.toDetail
import com.nullptr.evernotes.data.sync.toNotebook
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonElement
import java.util.UUID

data class NotebookNode(val notebook: Notebook, val depth: Int, val hasChildren: Boolean)

/** UI-facing note operations. Reads come from the local mirror; writes go local first, then the outbox. */
class NotesRepository(
    private val db: AppDatabase,
    private val local: LocalStore,
    private val outbox: OutboxStore,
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
        val trimmedTitle = title.trim().take(MAX_TITLE)
        val json = contentJson?.let { runCatching { EdgeJson.parseToJsonElement(it) }.getOrNull() }
        // A title-only edit still sends the stored document, so the server does not
        // rebuild it from Markdown (which would drop attributes such as image widths).
        val payloadJson = contentJson
            ?: if (markdown == current.contentMarkdown && markdown.isNotBlank()) {
                EdgeJson.encodeToString(JsonElement.serializer(), current.contentJson)
            } else {
                null
            }
        val text = plainText(markdown)
        val updated = current.copy(
            title = trimmedTitle,
            contentMarkdown = markdown,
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
                contentMarkdown = markdown,
                contentJson = payloadJson,
                notebookId = updated.notebookId,
                tags = updated.tags,
            ),
        )
        sync.requestSync()
    }

    /** Removes a note that was never uploaded (e.g. a new note left empty). */
    suspend fun discardLocal(scope: String, memoId: String) {
        outbox.cancelMemo(scope, memoId)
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
