package com.nullptr.evernotes.data.sync

import android.content.Context
import com.nullptr.evernotes.data.db.AppDatabase
import com.nullptr.evernotes.data.db.PendingResourceEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

sealed class LocalWebResource {
    data class FileHit(val file: File, val mimeType: String) : LocalWebResource()
    data class RedirectToRemote(val remoteUrl: String) : LocalWebResource()
}

/**
 * Durable offline staging store for images and attachments inserted while offline.
 * Backing files live in `filesDir/pending_resources/` so the OS never evicts them under cache pressure.
 */
class PendingResourceStore(
    context: Context,
    db: AppDatabase,
) {
    private val dao = db.pendingResources()
    private val pendingDir = File(context.applicationContext.filesDir, "pending_resources").apply { mkdirs() }

    suspend fun stageFile(
        scope: String,
        memoId: String,
        sourceFile: File,
        filename: String,
        mimeType: String,
        kind: String,
    ): PendingResourceEntity = withContext(Dispatchers.IO) {
        pendingDir.mkdirs()
        val id = "$LOCAL_ID_PREFIX${UUID.randomUUID()}"
        val dest = File(pendingDir, id)
        if (!sourceFile.renameTo(dest)) {
            sourceFile.copyTo(dest, overwrite = true)
            sourceFile.delete()
        }
        val now = System.currentTimeMillis()
        val entity = PendingResourceEntity(
            scope = scope,
            id = id,
            memoId = memoId,
            placeholderUrl = placeholderUrl(id),
            localPath = dest.absolutePath,
            filename = filename,
            mimeType = mimeType,
            byteSize = dest.length(),
            kind = kind,
            status = PendingResourceEntity.STATUS_PENDING,
            createdAt = now,
            updatedAt = now,
        )
        dao.upsert(entity)
        entity
    }

    fun fileFor(entity: PendingResourceEntity): File =
        File(entity.localPath).takeIf { it.isFile } ?: File(pendingDir, entity.id)

    fun resolveLocalForWebViewBlocking(scope: String, source: String): LocalWebResource? {
        val localId = extractLocalId(source) ?: return null
        val row = runBlocking(Dispatchers.IO) { dao.get(scope, localId) } ?: return null
        row.remoteUrl?.takeIf { it.isNotBlank() }?.let { return LocalWebResource.RedirectToRemote(it) }
        val file = fileFor(row)
        return if (file.isFile) LocalWebResource.FileHit(file, row.mimeType) else null
    }

    suspend fun get(scope: String, id: String): PendingResourceEntity? = dao.get(scope, id)

    suspend fun getForMemo(scope: String, memoId: String): List<PendingResourceEntity> = dao.getForMemo(scope, memoId)

    suspend fun uploadedMap(scope: String): Map<String, String> =
        dao.getUploaded(scope).mapNotNull { row ->
            val remote = row.remoteUrl?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            row.placeholderUrl to remote
        }.toMap()

    suspend fun reassignMemo(scope: String, oldMemoId: String, newMemoId: String) {
        if (oldMemoId == newMemoId) return
        dao.reassignMemo(scope, oldMemoId, newMemoId, System.currentTimeMillis())
    }

    suspend fun markUploading(scope: String, id: String) =
        dao.markUploading(scope, id, System.currentTimeMillis())

    suspend fun markUploaded(scope: String, id: String, remoteResourceId: String, remoteUrl: String) =
        dao.markUploaded(scope, id, remoteResourceId, remoteUrl, System.currentTimeMillis())

    suspend fun markFailed(scope: String, row: PendingResourceEntity, error: String?, retry: Boolean) {
        val attempts = row.attemptCount + 1
        dao.markFailed(
            scope = scope,
            id = row.id,
            status = PendingResourceEntity.STATUS_ERROR,
            attempts = attempts,
            error = error,
            nextAttemptAt = if (retry) SyncRetry.nextAttemptAt(attempts) else null,
            now = System.currentTimeMillis(),
        )
    }

    suspend fun updateFilename(scope: String, id: String, filename: String) =
        dao.updateFilename(scope, id, filename, System.currentTimeMillis())

    suspend fun armImmediateRetry(scope: String) = dao.armImmediateRetry(scope)

    suspend fun resetStaleUploading() = dao.resetStaleUploading()

    suspend fun delete(scope: String, id: String) {
        val row = dao.get(scope, id)
        dao.delete(scope, id)
        if (row != null) withContext(Dispatchers.IO) { fileFor(row).delete() }
        else withContext(Dispatchers.IO) { File(pendingDir, id).delete() }
    }

    suspend fun deleteForMemo(scope: String, memoId: String) {
        val rows = dao.getForMemo(scope, memoId)
        dao.deleteForMemo(scope, memoId)
        if (rows.isNotEmpty()) {
            withContext(Dispatchers.IO) { rows.forEach { fileFor(it).delete() } }
        }
    }

    suspend fun cleanupAfterMemoSync(
        scope: String,
        memoId: String,
        syncedMarkdown: String,
        syncedJson: String?,
    ) {
        val rows = dao.getForMemo(scope, memoId)
        if (rows.isEmpty()) return
        val json = syncedJson.orEmpty()
        for (row in rows) {
            val stillReferenced = syncedMarkdown.contains(row.placeholderUrl) || json.contains(row.placeholderUrl)
            if (!stillReferenced) {
                delete(scope, row.id)
            }
        }
    }

    fun observePendingCount(scope: String): Flow<Int> = dao.observePendingCount(scope)

    companion object {
        const val LOCAL_ID_PREFIX = "local-"
        private val LOCAL_RESOURCE_REGEX = Regex("""/api/v1/resources/(local-[A-Za-z0-9_-]+)(?:/blob)?""")
        private val LOCAL_PLACEHOLDER_MD_REGEX =
            Regex("""!?\[[^\]]*\]\([^)]*/api/v1/resources/local-[A-Za-z0-9_-]+(?:/blob)?[^)]*\)""")

        fun isLocalResourceId(id: String): Boolean = id.startsWith(LOCAL_ID_PREFIX)

        fun placeholderUrl(localId: String): String = "/api/v1/resources/$localId/blob"

        fun extractLocalId(source: String): String? =
            LOCAL_RESOURCE_REGEX.find(source)?.groupValues?.getOrNull(1)

        fun referencedLocalIds(markdown: String, contentJson: String?): List<String> {
            val seen = LinkedHashSet<String>()
            LOCAL_RESOURCE_REGEX.findAll(markdown).forEach { match ->
                match.groupValues.getOrNull(1)?.let { seen.add(it) }
            }
            contentJson?.let { json ->
                LOCAL_RESOURCE_REGEX.findAll(json).forEach { match ->
                    match.groupValues.getOrNull(1)?.let { seen.add(it) }
                }
            }
            return seen.toList()
        }

        fun rewriteUrls(text: String, replacements: Map<String, String>): String {
            if (replacements.isEmpty() || text.isEmpty()) return text
            var out = text
            for ((placeholder, remote) in replacements) {
                if (out.contains(placeholder)) {
                    out = out.replace(placeholder, remote)
                }
                // Also match a bare `/api/v1/resources/<localId>` without `/blob` if ever normalized.
                val withoutBlob = placeholder.removeSuffix("/blob")
                if (out.contains(withoutBlob)) {
                    out = out.replace(withoutBlob, remote)
                }
            }
            return out
        }

        fun stripLocalPlaceholdersFromMarkdown(markdown: String): String =
            LOCAL_PLACEHOLDER_MD_REGEX.replace(markdown, "")
                .replace(Regex("\n{3,}"), "\n\n")
                .trim()
    }
}
