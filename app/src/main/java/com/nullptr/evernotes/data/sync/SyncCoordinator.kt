package com.nullptr.evernotes.data.sync

import android.util.Log
import com.nullptr.evernotes.data.api.ApiClient
import com.nullptr.evernotes.data.api.ApiException
import com.nullptr.evernotes.data.api.CreateMemoBody
import com.nullptr.evernotes.data.session.Session
import com.nullptr.evernotes.data.session.SessionStore
import com.nullptr.evernotes.editor.ResourceCache
import com.nullptr.evernotes.i18n.AppI18n
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

data class SyncState(
    val running: Boolean = false,
    val progress: BootstrapProgress? = null,
    val lastError: String? = null,
)

data class ResourceRewriteEvent(
    val scope: String,
    val memoId: String,
    val replacements: Map<String, String>,
)

/**
 * Runs push (outbox) then pull (changes) for the signed-in account, one run at a time.
 * UI code calls [requestSync] after local edits and [syncNow] for pull-to-refresh.
 */
class SyncCoordinator(
    private val sessions: SessionStore,
    private val local: LocalStore,
    private val outbox: OutboxStore,
    private val pendingResources: PendingResourceStore,
    private val resourceCache: ResourceCache,
    private val clientFor: (Session) -> ApiClient,
    private val appScope: CoroutineScope,
    private val scheduleBackgroundRetry: () -> Unit,
) {
    private val mutex = Mutex()
    private val _state = MutableStateFlow(SyncState())
    val state: StateFlow<SyncState> = _state.asStateFlow()

    private val _resourceRewrites = MutableSharedFlow<ResourceRewriteEvent>(extraBufferCapacity = 16)
    val resourceRewrites: SharedFlow<ResourceRewriteEvent> = _resourceRewrites.asSharedFlow()

    private var debounced: Job? = null

    /** Coalesces bursts of edits into one sync shortly after the last one. */
    fun requestSync(delayMs: Long = 1500) {
        if (shouldSkipSync(sessions.session.value)) {
            debounced?.cancel()
            return
        }
        debounced?.cancel()
        debounced = appScope.launch {
            delay(delayMs)
            syncNow()
        }
    }

    /**
     * Ensures a `local:` memo has a real server memo id before uploading an image/attachment online.
     * Serialized with [mutex] so it can never race [OutboxFlusher] into creating duplicate memos.
     */
    suspend fun materializeMemo(memoId: String): String = mutex.withLock {
        if (!memoId.startsWith("local:")) return@withLock memoId
        val session = sessions.session.value ?: throw IOException(AppI18n.t("未登录", "Not signed in"))
        if (session.isLocal) return@withLock memoId
        val scope = session.scope
        local.remoteIdFor(scope, memoId)?.let { return@withLock it }

        val memo = local.getMemo(scope, memoId) ?: throw IllegalStateException(AppI18n.t("本地笔记不存在", "Local note does not exist"))
        val cleanMd = PendingResourceStore.stripLocalPlaceholdersFromMarkdown(memo.contentMarkdown)
        val created = clientFor(session).createMemo(
            CreateMemoBody(
                notebookId = memo.notebookId,
                title = memo.title,
                contentMarkdown = cleanMd,
                contentJson = null,
                tags = memo.tags,
                createdAt = memo.createdAt,
            ),
        )
        val merged = memo.copy(
            id = created.id,
            revision = created.revision,
            contentHash = created.contentHash,
            createdAt = created.createdAt,
        )
        local.replaceLocalMemoId(scope, memoId, merged)
        pendingResources.reassignMemo(scope, memoId, created.id)
        outbox.convertCreateAfterExternalMaterialize(scope, memoId, created)
        created.id
    }

    /** Returns true when both push and pull completed without errors. */
    suspend fun syncNow(force: Boolean = false): Boolean = mutex.withLock {
        val session = sessions.session.value
        if (session == null || session.isLocal) return@withLock false
        val scope = session.scope
        val client = clientFor(session)
        _state.update { it.copy(running = true, lastError = null) }
        try {
            val flusher = OutboxFlusher(
                outbox = outbox,
                local = local,
                client = client,
                pendingResources = pendingResources,
                resourceCache = resourceCache,
                onResourcesRewritten = { memoId, replacements ->
                    _resourceRewrites.tryEmit(ResourceRewriteEvent(scope, memoId, replacements))
                },
            )
            val pushed = flusher.flush(scope, force)
            SyncEngine(local, client).pull(scope) { progress ->
                _state.update { it.copy(progress = progress) }
            }
            // Edits made while syncing, or creates promoted to updates, go out in the same run.
            val again = flusher.flush(scope, force = false)
            local.setLastSyncedAt(scope, EdgeTime.now())
            val failed = pushed.failed + pushed.conflicted + again.failed + again.conflicted
            if (failed > 0) {
                _state.update {
                    it.copy(
                        lastError = AppI18n.t(
                            "有 $failed 条修改未能同步，可在设置中查看",
                            "$failed change(s) failed to sync. Check Settings for details.",
                        ),
                    )
                }
                if (shouldScheduleBackgroundRetry(sessions.session.value)) {
                    scheduleBackgroundRetry()
                }
            }
            failed == 0
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "sync failed", e)
            _state.update { it.copy(lastError = describe(e)) }
            if (shouldScheduleBackgroundRetry(sessions.session.value, e)) {
                scheduleBackgroundRetry()
            }
            false
        } finally {
            _state.update { it.copy(running = false, progress = null) }
        }
    }

    internal companion object {
        private const val TAG = "SyncCoordinator"
        fun shouldSkipSync(session: Session?): Boolean = session == null || session.isLocal
        fun shouldScheduleBackgroundRetry(session: Session?, error: Throwable? = null): Boolean {
            if (shouldSkipSync(session)) return false
            return error == null || (error is IOException && error !is ApiException)
        }
    }
}

fun describe(e: Throwable): String = when {
    e is ApiException && e.isUnauthorized -> AppI18n.t("登录已失效，请重新登录", "Session expired. Please sign in again.")
    e is ApiException -> e.message
    e is IOException -> AppI18n.t(
        "无法连接服务器，请检查网络（${e.message ?: e.javaClass.simpleName}）",
        "Cannot reach server. Check your network (${e.message ?: e.javaClass.simpleName}).",
    )
    else -> e.message ?: e.javaClass.simpleName
}
