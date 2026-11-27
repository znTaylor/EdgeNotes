package com.nullptr.evernotes.data.sync

import com.nullptr.evernotes.data.api.ApiClient

data class BootstrapProgress(val loaded: Int, val total: Int)

/**
 * Pulls server state into the local mirror.
 * First run (or after the server reset its change log) downloads a full snapshot
 * page by page; later runs only fetch changes after the stored cursor.
 * Port of apps/ios/EdgeEver/Data/Sync/SyncEngine.swift.
 */
class SyncEngine(private val local: LocalStore, private val client: ApiClient) {

    suspend fun pull(scope: String, onProgress: (BootstrapProgress) -> Unit = {}): Long =
        pull(scope, onProgress, depth = 0)

    private suspend fun pull(scope: String, onProgress: (BootstrapProgress) -> Unit, depth: Int): Long {
        var cursor = local.getCursor(scope)
        var identity = local.getIdentity(scope)

        if (cursor == null || identity == null) {
            local.clearRemoteMirrorKeepingLocal(scope)
            var afterId: String? = null
            var loaded = 0
            var snapshotCursor = 0L
            var snapshotIdentity = "legacy"
            var total = 0
            var first = true
            while (true) {
                val page = client.syncBootstrap(afterId, BOOTSTRAP_PAGE_SIZE)
                if (first) {
                    snapshotCursor = page.snapshotCursor
                    snapshotIdentity = page.syncIdentity ?: "legacy"
                    total = page.totalCount ?: 0
                }
                local.applyBootstrapBatch(scope, if (first) page.notebooks else null, page.memos)
                first = false
                loaded += page.memos.size
                onProgress(BootstrapProgress(loaded, maxOf(total, loaded)))
                afterId = page.nextAfterId ?: break
            }
            local.setCursorAndIdentity(scope, snapshotCursor, snapshotIdentity)
            cursor = snapshotCursor
            identity = snapshotIdentity
        }

        var current: Long = cursor
        while (true) {
            val page = client.syncChanges(current, CHANGE_PAGE_SIZE)
            val rewound = page.serverCursor != null && page.serverCursor < current
            val identityChanged = !page.syncIdentity.isNullOrEmpty() && page.syncIdentity != identity
            if (rewound || identityChanged) {
                // The server's change log no longer matches ours (restore, reset): start over.
                check(depth < 1) { "Sync state keeps resetting; try again later." }
                local.clearSyncCursor(scope)
                return pull(scope, onProgress, depth + 1)
            }
            local.applyChanges(scope, page.changes, page.cursor)
            current = page.cursor
            if (!page.hasMore) return current
        }
    }

    private companion object {
        const val BOOTSTRAP_PAGE_SIZE = 200
        const val CHANGE_PAGE_SIZE = 200
    }
}
