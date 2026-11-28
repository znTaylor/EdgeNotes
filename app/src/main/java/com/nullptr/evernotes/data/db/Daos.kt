package com.nullptr.evernotes.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

private const val LIST_COLUMNS = """
    m.id, m.notebook_id, m.title, m.excerpt, m.tags_text, m.is_pinned, m.is_deleted, m.updated_at, m.deleted_at,
    EXISTS(SELECT 1 FROM outbox o WHERE o.scope = m.scope AND o.memo_id = m.id) AS has_pending
"""

private const val SEARCH_FILTER = """
    (:pattern = '' OR m.title LIKE :pattern ESCAPE '\' OR m.content_text LIKE :pattern ESCAPE '\'
     OR m.tags_text LIKE :pattern ESCAPE '\')
"""

private const val LIST_ORDER = "ORDER BY m.is_pinned DESC, m.updated_at DESC, m.id DESC"

@Dao
interface MemoDao {
    @Query("SELECT $LIST_COLUMNS FROM memos m WHERE m.scope = :scope AND m.is_deleted = 0 AND $SEARCH_FILTER $LIST_ORDER LIMIT :limit")
    fun observeAll(scope: String, pattern: String, limit: Int): Flow<List<MemoListRow>>

    @Query(
        "SELECT $LIST_COLUMNS FROM memos m WHERE m.scope = :scope AND m.is_deleted = 0 " +
            "AND m.notebook_id IN (:notebookIds) AND $SEARCH_FILTER $LIST_ORDER LIMIT :limit",
    )
    fun observeInNotebooks(scope: String, notebookIds: List<String>, pattern: String, limit: Int): Flow<List<MemoListRow>>

    @Query(
        "SELECT $LIST_COLUMNS, m.data_json FROM memos m WHERE m.scope = :scope AND m.is_deleted = 0 " +
            "AND m.tags_text <> '' AND $SEARCH_FILTER $LIST_ORDER",
    )
    fun observeAllTaggedCandidates(scope: String, pattern: String): Flow<List<MemoListWithJsonRow>>

    @Query(
        "SELECT $LIST_COLUMNS, m.data_json FROM memos m WHERE m.scope = :scope AND m.is_deleted = 0 " +
            "AND m.tags_text <> '' AND m.notebook_id IN (:notebookIds) AND $SEARCH_FILTER $LIST_ORDER",
    )
    fun observeInNotebooksTaggedCandidates(scope: String, notebookIds: List<String>, pattern: String): Flow<List<MemoListWithJsonRow>>

    @Query(
        "SELECT $LIST_COLUMNS FROM memos m WHERE m.scope = :scope AND m.is_deleted = 1 AND $SEARCH_FILTER " +
            "ORDER BY m.deleted_at DESC, m.updated_at DESC, m.id DESC LIMIT :limit",
    )
    fun observeDeleted(scope: String, pattern: String, limit: Int): Flow<List<MemoListRow>>

    @Query("SELECT COUNT(*) FROM memos WHERE scope = :scope AND is_deleted = 1")
    fun observeDeletedCount(scope: String): Flow<Int>

    @Query("SELECT updated_at, data_json FROM memos WHERE scope = :scope AND is_deleted = 0 AND tags_text <> ''")
    fun observeTagRows(scope: String): Flow<List<MemoTagRow>>

    @Query("SELECT * FROM memos WHERE scope = :scope AND is_deleted = 0 AND notebook_id IN (:notebookIds)")
    suspend fun getActiveInNotebooks(scope: String, notebookIds: List<String>): List<MemoEntity>

    @Query("SELECT id FROM memos WHERE scope = :scope AND is_deleted = 1")
    suspend fun getDeletedIds(scope: String): List<String>

    @Query("SELECT * FROM memos WHERE scope = :scope AND is_deleted = 0 AND tags_text <> ''")
    suspend fun getAllActiveTagged(scope: String): List<MemoEntity>

    @Query("SELECT notebook_id, COUNT(*) AS count FROM memos WHERE scope = :scope AND is_deleted = 0 GROUP BY notebook_id")
    fun observeCounts(scope: String): Flow<List<NotebookCount>>

    @Query("SELECT * FROM memos WHERE scope = :scope AND id = :id")
    fun observe(scope: String, id: String): Flow<MemoEntity?>

    @Query("SELECT * FROM memos WHERE scope = :scope AND id = :id")
    suspend fun get(scope: String, id: String): MemoEntity?

    @Upsert
    suspend fun upsert(memo: MemoEntity)

    @Upsert
    suspend fun upsertAll(memos: List<MemoEntity>)

    @Query("DELETE FROM memos WHERE scope = :scope AND id = :id")
    suspend fun delete(scope: String, id: String)

    @Query("DELETE FROM memos WHERE scope = :scope AND is_deleted = 1")
    suspend fun deleteAllDeleted(scope: String)

    /** Clears the server copy before a full re-bootstrap but keeps rows with unsynced local edits. */
    @Query(
        "DELETE FROM memos WHERE scope = :scope AND id NOT LIKE 'local:%' " +
            "AND id NOT IN (SELECT memo_id FROM outbox WHERE scope = :scope)",
    )
    suspend fun deleteRemoteKeepingPending(scope: String)
}

@Dao
interface NotebookDao {
    @Query("SELECT * FROM notebooks WHERE scope = :scope ORDER BY sort_order ASC, name COLLATE NOCASE ASC")
    fun observeAll(scope: String): Flow<List<NotebookEntity>>

    @Query("SELECT * FROM notebooks WHERE scope = :scope ORDER BY sort_order ASC, name COLLATE NOCASE ASC")
    suspend fun getAll(scope: String): List<NotebookEntity>

    @Upsert
    suspend fun upsertAll(notebooks: List<NotebookEntity>)

    @Query("DELETE FROM notebooks WHERE scope = :scope AND id = :id")
    suspend fun delete(scope: String, id: String)

    @Query("DELETE FROM notebooks WHERE scope = :scope AND id IN (:ids)")
    suspend fun deleteByIds(scope: String, ids: List<String>)

    @Query("DELETE FROM notebooks WHERE scope = :scope")
    suspend fun deleteAll(scope: String)
}

@Dao
interface SyncMetaDao {
    @Query("SELECT value FROM sync_meta WHERE scope = :scope AND `key` = :key")
    suspend fun get(scope: String, key: String): String?

    @Upsert
    suspend fun set(entity: SyncMetaEntity)

    @Query("DELETE FROM sync_meta WHERE scope = :scope AND `key` IN (:keys)")
    suspend fun delete(scope: String, keys: List<String>)

    @Query("SELECT value FROM sync_meta WHERE scope = :scope AND `key` = :key")
    fun observe(scope: String, key: String): Flow<String?>
}

@Dao
interface IdMappingDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(mapping: IdMappingEntity)

    @Query("SELECT remote_id FROM id_mappings WHERE scope = :scope AND temporary_id = :temporaryId")
    suspend fun remoteId(scope: String, temporaryId: String): String?
}

@Dao
interface OutboxDao {
    @Query("SELECT * FROM outbox WHERE scope = :scope AND id = :id")
    suspend fun get(scope: String, id: String): OutboxEntity?

    @Upsert
    suspend fun upsert(item: OutboxEntity)

    @Query(
        "SELECT * FROM outbox WHERE scope = :scope " +
            "AND status IN ('pending', 'error', 'syncing', 'conflict') " +
            "AND (next_attempt_at IS NULL OR next_attempt_at <= :now) ORDER BY created_at ASC",
    )
    suspend fun flushable(scope: String, now: Long): List<OutboxEntity>

    @Query("UPDATE outbox SET status = 'syncing', updated_at = :now WHERE scope = :scope AND id = :id AND version = :version")
    suspend fun markSyncing(scope: String, id: String, version: Int, now: Long): Int

    @Query("DELETE FROM outbox WHERE scope = :scope AND id = :id AND version = :version")
    suspend fun deleteIfVersion(scope: String, id: String, version: Int): Int

    @Query("DELETE FROM outbox WHERE scope = :scope AND id = :id")
    suspend fun delete(scope: String, id: String)

    @Query("DELETE FROM outbox WHERE scope = :scope AND memo_id = :memoId")
    suspend fun deleteForMemo(scope: String, memoId: String)

    @Query(
        "UPDATE outbox SET status = :status, attempt_count = :attempts, last_error = :error, " +
            "next_attempt_at = :nextAttemptAt, updated_at = :now WHERE scope = :scope AND id = :id AND version = :version",
    )
    suspend fun updateStatus(
        scope: String,
        id: String,
        version: Int,
        status: String,
        attempts: Int,
        error: String?,
        nextAttemptAt: Long?,
        now: Long,
    )

    /** Clears backoff so failed items retry now (manual sync). */
    @Query("UPDATE outbox SET status = 'pending', next_attempt_at = NULL WHERE scope = :scope")
    suspend fun armImmediateRetry(scope: String)

    /** A `syncing` row left behind by a killed process must be retried. */
    @Query("UPDATE outbox SET status = 'pending' WHERE status = 'syncing'")
    suspend fun resetStaleSyncing()

    @Query("SELECT COUNT(*) FROM outbox WHERE scope = :scope")
    suspend fun count(scope: String): Int

    @Query("SELECT * FROM outbox WHERE scope = :scope ORDER BY updated_at DESC")
    fun observeAll(scope: String): Flow<List<OutboxEntity>>

    @Query("SELECT * FROM outbox WHERE scope = :scope AND memo_id = :memoId ORDER BY updated_at DESC LIMIT 1")
    fun observeForMemo(scope: String, memoId: String): Flow<OutboxEntity?>

    @Query("SELECT EXISTS(SELECT 1 FROM outbox WHERE scope = :scope AND memo_id = :memoId)")
    suspend fun hasPending(scope: String, memoId: String): Boolean
}

@Dao
interface PendingResourceDao {
    @Query("SELECT * FROM pending_resources WHERE scope = :scope AND id = :id")
    suspend fun get(scope: String, id: String): PendingResourceEntity?

    @Query("SELECT * FROM pending_resources WHERE scope = :scope AND memo_id = :memoId ORDER BY created_at ASC")
    suspend fun getForMemo(scope: String, memoId: String): List<PendingResourceEntity>

    @Query("SELECT * FROM pending_resources WHERE scope = :scope AND status = 'uploaded' AND remote_url IS NOT NULL")
    suspend fun getUploaded(scope: String): List<PendingResourceEntity>

    @Upsert
    suspend fun upsert(entity: PendingResourceEntity)

    @Query("UPDATE pending_resources SET memo_id = :newMemoId, updated_at = :now WHERE scope = :scope AND memo_id = :oldMemoId")
    suspend fun reassignMemo(scope: String, oldMemoId: String, newMemoId: String, now: Long)

    @Query("UPDATE pending_resources SET status = 'uploading', updated_at = :now WHERE scope = :scope AND id = :id")
    suspend fun markUploading(scope: String, id: String, now: Long)

    @Query(
        "UPDATE pending_resources SET status = 'uploaded', remote_resource_id = :remoteResourceId, " +
            "remote_url = :remoteUrl, last_error = NULL, next_attempt_at = NULL, updated_at = :now " +
            "WHERE scope = :scope AND id = :id",
    )
    suspend fun markUploaded(
        scope: String,
        id: String,
        remoteResourceId: String,
        remoteUrl: String,
        now: Long,
    )

    @Query(
        "UPDATE pending_resources SET status = :status, attempt_count = :attempts, last_error = :error, " +
            "next_attempt_at = :nextAttemptAt, updated_at = :now WHERE scope = :scope AND id = :id",
    )
    suspend fun markFailed(
        scope: String,
        id: String,
        status: String,
        attempts: Int,
        error: String?,
        nextAttemptAt: Long?,
        now: Long,
    )

    @Query("UPDATE pending_resources SET filename = :filename, updated_at = :now WHERE scope = :scope AND id = :id")
    suspend fun updateFilename(scope: String, id: String, filename: String, now: Long)

    @Query("UPDATE pending_resources SET status = 'pending', next_attempt_at = NULL WHERE scope = :scope AND status = 'error'")
    suspend fun armImmediateRetry(scope: String)

    @Query("UPDATE pending_resources SET status = 'pending' WHERE status = 'uploading'")
    suspend fun resetStaleUploading()

    @Query("DELETE FROM pending_resources WHERE scope = :scope AND id = :id")
    suspend fun delete(scope: String, id: String)

    @Query("DELETE FROM pending_resources WHERE scope = :scope AND memo_id = :memoId")
    suspend fun deleteForMemo(scope: String, memoId: String)

    @Query("SELECT COUNT(*) FROM pending_resources WHERE scope = :scope AND status != 'uploaded'")
    fun observePendingCount(scope: String): Flow<Int>
}
