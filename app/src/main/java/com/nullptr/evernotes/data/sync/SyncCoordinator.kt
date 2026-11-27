package com.nullptr.evernotes.data.sync

import android.util.Log
import com.nullptr.evernotes.data.api.ApiClient
import com.nullptr.evernotes.data.api.ApiException
import com.nullptr.evernotes.data.session.Session
import com.nullptr.evernotes.data.session.SessionStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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

/**
 * Runs push (outbox) then pull (changes) for the signed-in account, one run at a time.
 * UI code calls [requestSync] after local edits and [syncNow] for pull-to-refresh.
 */
class SyncCoordinator(
    private val sessions: SessionStore,
    private val local: LocalStore,
    private val outbox: OutboxStore,
    private val clientFor: (Session) -> ApiClient,
    private val appScope: CoroutineScope,
    private val scheduleBackgroundRetry: () -> Unit,
) {
    private val mutex = Mutex()
    private val _state = MutableStateFlow(SyncState())
    val state: StateFlow<SyncState> = _state.asStateFlow()
    private var debounced: Job? = null

    /** Coalesces bursts of edits into one sync shortly after the last one. */
    fun requestSync(delayMs: Long = 1500) {
        debounced?.cancel()
        debounced = appScope.launch {
            delay(delayMs)
            syncNow()
        }
    }

    /** Returns true when both push and pull completed without errors. */
    suspend fun syncNow(force: Boolean = false): Boolean = mutex.withLock {
        val session = sessions.session.value ?: return@withLock false
        val scope = session.scope
        val client = clientFor(session)
        _state.update { it.copy(running = true, lastError = null) }
        try {
            val flusher = OutboxFlusher(outbox, local, client)
            val pushed = flusher.flush(scope, force)
            SyncEngine(local, client).pull(scope) { progress ->
                _state.update { it.copy(progress = progress) }
            }
            // Edits made while syncing, or creates promoted to updates, go out in the same run.
            val again = flusher.flush(scope, force = false)
            local.setLastSyncedAt(scope, EdgeTime.now())
            val failed = pushed.failed + pushed.conflicted + again.failed + again.conflicted
            if (failed > 0) {
                _state.update { it.copy(lastError = "有 $failed 条修改未能同步，可在设置中查看") }
                scheduleBackgroundRetry()
            }
            failed == 0
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "sync failed", e)
            _state.update { it.copy(lastError = describe(e)) }
            if (e is IOException && e !is ApiException) scheduleBackgroundRetry()
            false
        } finally {
            _state.update { it.copy(running = false, progress = null) }
        }
    }

    private companion object {
        const val TAG = "SyncCoordinator"
    }
}

fun describe(e: Throwable): String = when {
    e is ApiException && e.isUnauthorized -> "登录已失效，请重新登录"
    e is ApiException -> e.message
    e is IOException -> "无法连接服务器，请检查网络（${e.message ?: e.javaClass.simpleName}）"
    else -> e.message ?: e.javaClass.simpleName
}
