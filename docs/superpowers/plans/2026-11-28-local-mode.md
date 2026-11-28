# Local Mode (Sub-project B) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add a first-launch storage mode choice (Local Mode vs Cloudflare EdgeEver) with isolated dual workspaces, complete offline local CRUD (notes, notebooks, tags, trash, local images/attachments, share-in, export), zero-network/sync isolation, seamless mode switching in Settings, and clean hiding of cloud-only UI surfaces.

**Architecture:** Extend `Session` with a backward-compatible `SessionMode` (`Cloud` / `Local`) and dedicated `LOCAL_SCOPE = "local://device|local"` so local mode reuses all existing Room v2 tables and `PendingResourceStore` without DB migration. Enforce fail-fast zero-network guards in `AppContainer` and short-circuit `SyncCoordinator`/`SyncWorker`, branch `NotesRepository` write paths cleanly on `isLocal`, make `ResourceCache` accept a nullable `ApiClient?`, key `AppNav` workspace resets on `session?.scope`, and gate cloud-only UI entries via a unified `isLocal` capability check.

**Tech Stack:** Kotlin 2.4.21, Jetpack Compose (Material 3), Navigation Compose (type-safe routes), Room v2 (KSP), WorkManager, OkHttp, Kotlinx Serialization (`EdgeJson`), JUnit 4 (`./gradlew :app:testDebugUnitTest`).

**Spec:** [docs/superpowers/specs/2026-11-28-local-mode-design.md](../specs/2026-11-28-local-mode-design.md)

## Global Constraints

- Never modify `third_party/edgeever` submodule.
- Do not bump Room `AppDatabase` version (keep v2) and add zero new Gradle dependencies.
- Local Mode (`session.isLocal == true` / `Session.isLocalScope(scope)`) MUST NEVER construct `ApiClient`, enqueue `outbox` rows, trigger `SyncCoordinator`, or schedule `SyncWorker`.
- Existing Cloudflare sessions stored without a `mode` field MUST deserialize cleanly as `SessionMode.Cloud` without prompting or losing cached data.
- Local Mode and Cloudflare workspaces MUST remain strictly isolated by `scope`; switching between them preserves both workspaces intact and never clears `filesDir/pending_resources/`.

## Review Focus

1. Legacy encrypted `Session` JSON lacking a `mode` property must deserialize via `EdgeJson` to `SessionMode.Cloud` with its original `scope` — pinned in Task 1 (`SessionModeTest.legacyJsonWithoutModeDefaultsToCloud`).
2. `Session.LOCAL_SCOPE` must never collide with any `http://` or `https://` cloud session scope, and `resolveInitialLoginStep` must jump directly to `CloudForm` when returning from an expired session or from local Settings — pinned in Task 1 (`SessionModeTest` and `LocalWorkspaceRulesTest`).
3. Restoring a trashed local note whose original notebook was deleted must fall back to `"local_inbox"` (`等待分类`), and local notebook/note deletion to Trash must preserve `pending_resources` until permanent delete or empty trash — pinned in Task 1 (`LocalWorkspaceRulesTest.restoreFallsBackToInboxWhenOriginalNotebookDeleted`) and Task 2 (`NotesRepository` / `LocalStore`).
4. Local tag rename and global delete must match case-insensitively, deduplicate after normalization, and return `null` when a memo does not contain the tag — pinned in Task 1 (`LocalWorkspaceRulesTest.renameAndRemoveTagsAreCaseInsensitiveAndDeduplicated`).
5. Under `Session.local()`, `ResourceCache` and `SyncCoordinator` and `ShareAndExportSheet` must never touch `ApiClient`, and relative `/api/...` paths under `client == null` must fail safely without throwing in WebView — pinned in Task 2 (`LocalModeIsolationTest`) and Task 4 (`LocalModeUiPolicyTest`).

## File Structure

| File | Action | Responsibility |
| --- | --- | --- |
| `app/src/main/java/com/nullptr/evernotes/data/session/SessionStore.kt` | Modify | `SessionMode`, backward-compatible `Session`, `LOCAL_SCOPE`, `Session.local()`, `isLocal`, `isLocalScope` |
| `app/src/main/java/com/nullptr/evernotes/data/LocalWorkspaceRules.kt` | Create | Pure rules: `LoginStep`, `resolveInitialLoginStep`, inbox factory, restore fallback, tag rewrite, `WorkspaceCapabilities` |
| `app/src/main/java/com/nullptr/evernotes/data/db/Daos.kt` | Modify | Add `MemoDao.getDeletedIds(scope)` and `MemoDao.getAllActiveTagged(scope)` (no schema change) |
| `app/src/main/java/com/nullptr/evernotes/data/sync/LocalStore.kt` | Modify | `ensureLocalInbox(scope)`, `getDeletedMemoIds(scope)`, `updateActiveMemoTags(scope, ...)`, `markNotebookTreeTrashed(..., softDeleteLocalMemos)` |
| `app/src/main/java/com/nullptr/evernotes/data/NotesRepository.kt` | Modify | Full local-mode CRUD branches (zero outbox, zero `clientFor`, soft-delete trash, attachment cleanup on permanent delete/empty trash) |
| `app/src/main/java/com/nullptr/evernotes/editor/ResourceCache.kt` | Modify | Nullable `client: ApiClient?` in `loadForWebView` & `resolveToFile` with safe local-first + external URL handling |
| `app/src/main/java/com/nullptr/evernotes/data/sync/SyncCoordinator.kt` | Modify | Short-circuit `requestSync`, `syncNow`, `materializeMemo` when `session.isLocal` |
| `app/src/main/java/com/nullptr/evernotes/data/sync/SyncWorker.kt` | Modify | Short-circuit `doWork()` when `session == null || session.isLocal` |
| `app/src/main/java/com/nullptr/evernotes/data/AuthRepository.kt` | Modify | `enterLocalMode()` and local-safe `logout()` with workspace init & worker cancel hooks |
| `app/src/main/java/com/nullptr/evernotes/AppContainer.kt` | Modify | Fail-fast `clientFor(session)` on `isLocal`, `clientOrNull(session)`, local startup init, wire `AuthRepository` hooks |
| `app/src/main/java/com/nullptr/evernotes/EdgeNotesApp.kt` | Modify | Skip foreground `requestSync` when `session.isLocal` |
| `app/src/main/java/com/nullptr/evernotes/ui/AppNav.kt` | Modify | Scope-keyed back-stack reset (`session?.scope`), `CloudLoginRoute`, `CompanionRoute` local guard |
| `app/src/main/java/com/nullptr/evernotes/ui/login/LoginScreen.kt` | Modify | `ChooseMode` welcome cards + `CloudForm` back navigation + `enterLocalMode()` + `directCloudLogin` |
| `app/src/main/java/com/nullptr/evernotes/ui/settings/SettingsScreen.kt` | Modify | Local mode storage card + "连接 Cloudflare 服务", hide Sync/Outbox/AI/Logout; Cloud mode "切换到本地模式" dialog |
| `app/src/main/java/com/nullptr/evernotes/ui/companion/CompanionViewModel.kt` | Modify | Defensive local-mode short-circuit in `init` / `reload` |
| `app/src/main/java/com/nullptr/evernotes/ui/home/HomeViewModel.kt` | Modify | Expose `isLocalMode` Flow, guard `refresh()` in local mode |
| `app/src/main/java/com/nullptr/evernotes/ui/home/HomeScreen.kt` | Modify | Drawer subtitle, hide AI Companion & Templates, disable pull-to-refresh & `sync.lastError`, local empty-trash copy |
| `app/src/main/java/com/nullptr/evernotes/ui/note/NoteViewModel.kt` | Modify | Local-mode upload/insert progress & toast copy, skip `sync.requestSync` |
| `app/src/main/java/com/nullptr/evernotes/ui/note/NoteScreen.kt` | Modify | Hide cloud/AI/voice/revisions/template UI, disable `FloatingAskAiPill` & `canAskAiSelection`, use `clientOrNull`, local delete copy |
| `app/src/main/java/com/nullptr/evernotes/ui/note/ShareAndExportSheet.kt` | Modify | Use `clientOrNull`, hide Public Link tab in local mode, default directly to Export |
| `app/src/main/java/com/nullptr/evernotes/ui/note/ImagePreviewDialog.kt` | Modify | Pass `container.clientOrNull(session)` and `container.http` to `ResourceCache.resolveToFile` |
| `app/src/main/java/com/nullptr/evernotes/ui/note/ResourceActionSheet.kt` | Modify | Pass `container.clientOrNull(session)` and `container.http` to `ResourceCache.resolveToFile` |
| `app/src/main/java/com/nullptr/evernotes/ui/share/ShareImportDialog.kt` | Modify | Local-mode direct image save copy & skip `sync.requestSync` |
| `app/src/test/java/com/nullptr/evernotes/data/session/SessionModeTest.kt` | Create | `SessionMode` serialization, legacy JSON compat, `LOCAL_SCOPE` uniqueness tests |
| `app/src/test/java/com/nullptr/evernotes/data/LocalWorkspaceRulesTest.kt` | Create | Inbox factory, restore fallback, tag rewrite, login step, capability matrix tests |
| `app/src/test/java/com/nullptr/evernotes/data/LocalModeIsolationTest.kt` | Create | `ResourceCache` / `Session` local-mode URL resolution & isolation unit tests |

---

### Task 1: Session Mode Model & Pure Local Workspace Rules

**Files:**
- Modify: `app/src/main/java/com/nullptr/evernotes/data/session/SessionStore.kt:20-30`
- Create: `app/src/main/java/com/nullptr/evernotes/data/LocalWorkspaceRules.kt`
- Test (Create): `app/src/test/java/com/nullptr/evernotes/data/session/SessionModeTest.kt`
- Test (Create): `app/src/test/java/com/nullptr/evernotes/data/LocalWorkspaceRulesTest.kt`

**Interfaces:**
- Consumes: `com.nullptr.evernotes.data.api.AuthUser`, `com.nullptr.evernotes.data.api.EdgeJson`, `com.nullptr.evernotes.data.api.Notebook`, `com.nullptr.evernotes.data.api.isInbox`, `com.nullptr.evernotes.data.MemoTags`
- Produces:
  - `@Serializable enum class SessionMode { Cloud, Local }`
  - `Session(baseUrl, token, user, mode: SessionMode = SessionMode.Cloud)` with `val isLocal: Boolean`, `val scope: String`, `Session.LOCAL_BASE_URL`, `Session.LOCAL_USER_ID`, `Session.LOCAL_SCOPE`, `Session.isLocalScope(scope: String): Boolean`, `Session.local(): Session`
  - `enum class LoginStep { ChooseMode, CloudForm }`
  - `data class WorkspaceCapabilities(val sync: Boolean, val aiAssistant: Boolean, val aiCompanion: Boolean, val aiTagSuggestions: Boolean, val voiceTranscription: Boolean, val revisions: Boolean, val cloudTemplates: Boolean, val publicShareLink: Boolean)`
  - `object LocalWorkspaceRules`:
    - `const val LOCAL_INBOX_ID = "local_inbox"`, `const val LOCAL_INBOX_NAME = "等待分类"`, `const val LOCAL_INBOX_SLUG = "inbox"`
    - `fun createInboxNotebook(now: String): Notebook`
    - `fun resolveRestoreNotebookId(originalNotebookId: String, existingNotebookIds: Set<String>, fallbackInboxId: String = LOCAL_INBOX_ID): String`
    - `fun renameTagInList(tags: List<String>, oldTag: String, newTag: String): List<String>?`
    - `fun removeTagFromList(tags: List<String>, targetTag: String): List<String>?`
    - `fun resolveInitialLoginStep(hasSessionEndedReason: Boolean, directCloudLogin: Boolean): LoginStep`
    - `fun capabilitiesFor(session: Session?): WorkspaceCapabilities`

- [ ] **Step 1: Write failing tests in `SessionModeTest.kt` and `LocalWorkspaceRulesTest.kt`**

```kotlin
// app/src/test/java/com/nullptr/evernotes/data/session/SessionModeTest.kt
package com.nullptr.evernotes.data.session

import com.nullptr.evernotes.data.api.AuthUser
import com.nullptr.evernotes.data.api.EdgeJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionModeTest {
    @Test
    fun localSessionFactorySetsExpectedFieldsAndScope() {
        val local = Session.local()
        assertTrue(local.isLocal)
        assertEquals(SessionMode.Local, local.mode)
        assertEquals(Session.LOCAL_SCOPE, local.scope)
        assertEquals("local://device|local", local.scope)
        assertEquals("", local.token)
        assertEquals("本地笔记", local.user.displayName)
        assertTrue(Session.isLocalScope(local.scope))
        assertFalse(Session.isLocalScope("https://notes.example.com|local"))
    }

    @Test
    fun legacyJsonWithoutModeDefaultsToCloud() {
        val legacyJson = """
            {"baseUrl":"https://Notes.Example.com","token":"tok_123","user":{"id":"u1","username":"admin","displayName":"Admin","role":"owner"}}
        """.trimIndent()
        val decoded = EdgeJson.decodeFromString(Session.serializer(), legacyJson)
        assertEquals(SessionMode.Cloud, decoded.mode)
        assertFalse(decoded.isLocal)
        assertEquals("https://notes.example.com|u1", decoded.scope)
        assertNotEquals(Session.LOCAL_SCOPE, decoded.scope)
    }

    @Test
    fun localSessionRoundTripsThroughEdgeJson() {
        val original = Session.local()
        val encoded = EdgeJson.encodeToString(Session.serializer(), original)
        val decoded = EdgeJson.decodeFromString(Session.serializer(), encoded)
        assertEquals(original, decoded)
        assertTrue(decoded.isLocal)
    }
}
```

```kotlin
// app/src/test/java/com/nullptr/evernotes/data/LocalWorkspaceRulesTest.kt
package com.nullptr.evernotes.data

import com.nullptr.evernotes.data.api.AuthUser
import com.nullptr.evernotes.data.api.isInbox
import com.nullptr.evernotes.data.session.Session
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalWorkspaceRulesTest {
    @Test
    fun createInboxNotebookSatisfiesIsInbox() {
        val inbox = LocalWorkspaceRules.createInboxNotebook("2026-11-28T00:00:00.000Z")
        assertEquals(LocalWorkspaceRules.LOCAL_INBOX_ID, inbox.id)
        assertEquals("等待分类", inbox.name)
        assertEquals("inbox", inbox.slug)
        assertTrue(inbox.isInbox())
    }

    @Test
    fun restoreFallsBackToInboxWhenOriginalNotebookDeleted() {
        val existing = setOf("local_inbox", "nb_1")
        assertEquals("nb_1", LocalWorkspaceRules.resolveRestoreNotebookId("nb_1", existing))
        assertEquals("local_inbox", LocalWorkspaceRules.resolveRestoreNotebookId("nb_deleted", existing))
        assertEquals("local_inbox", LocalWorkspaceRules.resolveRestoreNotebookId("", existing))
    }

    @Test
    fun renameAndRemoveTagsAreCaseInsensitiveAndDeduplicated() {
        assertEquals(
            listOf("project", "daily"),
            LocalWorkspaceRules.renameTagInList(listOf("work", "Project", "daily"), "Work", "project"),
        )
        assertNull(LocalWorkspaceRules.renameTagInList(listOf("daily"), "Work", "project"))

        assertEquals(
            listOf("daily"),
            LocalWorkspaceRules.removeTagFromList(listOf("Work", "daily"), "work"),
        )
        assertNull(LocalWorkspaceRules.removeTagFromList(listOf("daily"), "work"))
    }

    @Test
    fun resolveInitialLoginStepRoutesLaunchAndReconnectCorrectly() {
        assertEquals(LoginStep.ChooseMode, LocalWorkspaceRules.resolveInitialLoginStep(hasSessionEndedReason = false, directCloudLogin = false))
        assertEquals(LoginStep.CloudForm, LocalWorkspaceRules.resolveInitialLoginStep(hasSessionEndedReason = true, directCloudLogin = false))
        assertEquals(LoginStep.CloudForm, LocalWorkspaceRules.resolveInitialLoginStep(hasSessionEndedReason = false, directCloudLogin = true))
    }

    @Test
    fun capabilitiesDisableCloudFeaturesInLocalModeOnly() {
        val localCaps = LocalWorkspaceRules.capabilitiesFor(Session.local())
        assertFalse(localCaps.sync)
        assertFalse(localCaps.aiAssistant)
        assertFalse(localCaps.aiCompanion)
        assertFalse(localCaps.aiTagSuggestions)
        assertFalse(localCaps.voiceTranscription)
        assertFalse(localCaps.revisions)
        assertFalse(localCaps.cloudTemplates)
        assertFalse(localCaps.publicShareLink)

        val cloud = Session("https://notes.example.com", "tok", AuthUser("u1", "admin"))
        val cloudCaps = LocalWorkspaceRules.capabilitiesFor(cloud)
        assertTrue(cloudCaps.sync)
        assertTrue(cloudCaps.aiAssistant)
        assertTrue(cloudCaps.aiCompanion)
        assertTrue(cloudCaps.aiTagSuggestions)
        assertTrue(cloudCaps.voiceTranscription)
        assertTrue(cloudCaps.revisions)
        assertTrue(cloudCaps.cloudTemplates)
        assertTrue(cloudCaps.publicShareLink)
    }
}
```

- [ ] **Step 2: Run unit tests to verify compilation failure**

Run: `./gradlew :app:testDebugUnitTest --tests "com.nullptr.evernotes.data.session.SessionModeTest" --tests "com.nullptr.evernotes.data.LocalWorkspaceRulesTest"`
Expected: FAIL (`Unresolved reference: SessionMode` / `LocalWorkspaceRules`).

- [ ] **Step 3: Update `SessionStore.kt` and create `LocalWorkspaceRules.kt`**

In `app/src/main/java/com/nullptr/evernotes/data/session/SessionStore.kt`:
- Add `@Serializable enum class SessionMode { Cloud, Local }` and `val mode: SessionMode = SessionMode.Cloud` to `Session`, plus `val isLocal`, `val scope`, and `companion object` (`LOCAL_BASE_URL`, `LOCAL_USER_ID`, `LOCAL_SCOPE`, `isLocalScope`, `local()`). Keep `SessionStore` encryption/persistence unchanged.

In `app/src/main/java/com/nullptr/evernotes/data/LocalWorkspaceRules.kt`:
- Implement `LoginStep`, `WorkspaceCapabilities`, and `object LocalWorkspaceRules` matching the exact signatures above. For `renameTagInList`, preserve replacement order cleanly: map matching tags (`MemoTags.hasExactTag(listOf(t), oldTag)`) to `newTag`, then call `MemoTags.normalize(...)` so duplicates like `["project", "Project"]` collapse to `"project"`; return `null` if no element matched `oldTag`. For `removeTagFromList`, filter out elements matching `targetTag` via `MemoTags.hasExactTag`, returning `null` if size is unchanged.

- [ ] **Step 4: Run tests to verify pass**

Run: `./gradlew :app:testDebugUnitTest --tests "com.nullptr.evernotes.data.session.SessionModeTest" --tests "com.nullptr.evernotes.data.LocalWorkspaceRulesTest"`
Expected: PASS (all tests green).

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/nullptr/evernotes/data/session/SessionStore.kt app/src/main/java/com/nullptr/evernotes/data/LocalWorkspaceRules.kt app/src/test/java/com/nullptr/evernotes/data/session/SessionModeTest.kt app/src/test/java/com/nullptr/evernotes/data/LocalWorkspaceRulesTest.kt
git commit -m "feat(session): add SessionMode and pure LocalWorkspaceRules"
```

---

### Task 2: Local-Mode Storage CRUD, ResourceCache Local-First & Sync/Network Isolation

**Files:**
- Modify: `app/src/main/java/com/nullptr/evernotes/data/db/Daos.kt:50-87`
- Modify: `app/src/main/java/com/nullptr/evernotes/data/sync/LocalStore.kt:105-154`
- Modify: `app/src/main/java/com/nullptr/evernotes/data/NotesRepository.kt:135-610`
- Modify: `app/src/main/java/com/nullptr/evernotes/editor/ResourceCache.kt:35-170,225-240`
- Modify: `app/src/main/java/com/nullptr/evernotes/data/sync/SyncCoordinator.kt:60-145`
- Modify: `app/src/main/java/com/nullptr/evernotes/data/sync/SyncWorker.kt:16-24`
- Modify: `app/src/main/java/com/nullptr/evernotes/data/AuthRepository.kt:17-78`
- Modify: `app/src/main/java/com/nullptr/evernotes/AppContainer.kt:85-122`
- Modify: `app/src/main/java/com/nullptr/evernotes/EdgeNotesApp.kt:13-24`
- Test (Create): `app/src/test/java/com/nullptr/evernotes/data/LocalModeIsolationTest.kt`

**Interfaces:**
- Consumes: Task 1 (`Session.isLocal`, `Session.LOCAL_SCOPE`, `Session.isLocalScope`, `Session.local()`, `LocalWorkspaceRules`)
- Produces:
  - `MemoDao.getDeletedIds(scope: String): List<String>`
  - `MemoDao.getAllActiveTagged(scope: String): List<MemoEntity>`
  - `LocalStore.ensureLocalInbox(scope: String = Session.LOCAL_SCOPE): Notebook`
  - `LocalStore.getDeletedMemoIds(scope: String): List<String>`
  - `LocalStore.getActiveTaggedMemos(scope: String): List<MemoDetail>`
  - `LocalStore.upsertMemos(scope: String, items: List<MemoDetail>)`
  - `LocalStore.markNotebookTreeTrashed(scope: String, notebookIds: List<String>, now: String, softDeleteLocalMemos: Boolean = false): List<String>`
  - `NotesRepository.ensureLocalInbox(): Notebook` and complete `isLocal` handling across `createLocalMemo`, `saveLocal`, `uploadOrStageResource`, `renameResource`, `deleteResource`, `deleteMemo`, `restoreMemo`, `permanentDeleteMemo`, `emptyTrash`, `createNotebook`, `renameNotebook`, `deleteNotebook`, `togglePin`, `moveMemo`, `updateMemoTags`, `renameTag`, `deleteTag`, `createMemoFromTemplate`
  - `ResourceCache.loadForWebView(client: ApiClient?, http: OkHttpClient, pendingResources: PendingResourceStore, scope: String, source: String): WebResourceResponse?`
  - `ResourceCache.resolveToFile(client: ApiClient?, pendingResources: PendingResourceStore, scope: String, source: String, onProgress: (Long, Long) -> Unit = { _, _ -> }, http: OkHttpClient? = null): Pair<File, String>`
  - `ResourceCache.resolveUrlOrNull(client: ApiClient?, source: String): HttpUrl?` (internal/public pure helper tested directly)
  - `AppContainer.clientOrNull(session: Session): ApiClient?` (plus fail-fast `clientFor(session)` throwing `IllegalStateException` if `session.isLocal`)
  - `AuthRepository.enterLocalMode(): Session`

- [ ] **Step 1: Write failing isolation tests in `LocalModeIsolationTest.kt`**

```kotlin
// app/src/test/java/com/nullptr/evernotes/data/LocalModeIsolationTest.kt
package com.nullptr.evernotes.data

import com.nullptr.evernotes.editor.ResourceCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocalModeIsolationTest {
    @Test
    fun resolveUrlOrNullAllowsExternalHttpWithoutClientAndRejectsRelativeApiPaths() {
        assertEquals(
            "https://cdn.example.com/pic.png",
            ResourceCache.resolveUrlOrNull(null, "https://cdn.example.com/pic.png")?.toString(),
        )
        assertNull(ResourceCache.resolveUrlOrNull(null, "/api/v1/resources/abc/blob"))
        assertNull(ResourceCache.resolveUrlOrNull(null, "not-a-url"))
    }
}
```

- [ ] **Step 2: Run test to verify compilation failure**

Run: `./gradlew :app:testDebugUnitTest --tests "com.nullptr.evernotes.data.LocalModeIsolationTest"`
Expected: FAIL (`Unresolved reference: resolveUrlOrNull`).

- [ ] **Step 3: Update `Daos.kt`, `LocalStore.kt`, `NotesRepository.kt`, and `ResourceCache.kt`**

1. **`Daos.kt`**: Add to `MemoDao`:
   - `@Query("SELECT id FROM memos WHERE scope = :scope AND is_deleted = 1") suspend fun getDeletedIds(scope: String): List<String>`
   - `@Query("SELECT * FROM memos WHERE scope = :scope AND is_deleted = 0 AND tags_text <> ''") suspend fun getAllActiveTagged(scope: String): List<MemoEntity>`
   (Zero schema/entity/version changes — Room stays at `version = 2`.)
2. **`LocalStore.kt`**:
   - Add `suspend fun ensureLocalInbox(scope: String = Session.LOCAL_SCOPE): Notebook` inside `db.withTransaction`: check `notebooks.getAll(scope).firstOrNull { it.isInbox() }?.toNotebook()`; if absent, insert `LocalWorkspaceRules.createInboxNotebook(EdgeTime.now())` and return it.
   - Add `suspend fun getDeletedMemoIds(scope: String): List<String> = memos.getDeletedIds(scope)`, `suspend fun getActiveTaggedMemos(scope: String): List<MemoDetail> = memos.getAllActiveTagged(scope).map { it.toDetail() }`, and `suspend fun upsertMemos(scope: String, items: List<MemoDetail>)` (`db.withTransaction { memos.upsertAll(items.map { it.toEntity(scope) }) }`).
   - Add `softDeleteLocalMemos: Boolean = false` parameter to `markNotebookTreeTrashed`: when `softDeleteLocalMemos` is `true`, always soft-delete into `trashedEntities` (`isDeleted = true, deletedAt = now, updatedAt = now`) even if `detail.id.startsWith("local:")`.
3. **`NotesRepository.kt`**:
   - Add `suspend fun ensureLocalInbox(): Notebook = local.ensureLocalInbox(Session.LOCAL_SCOPE)`.
   - Branch every write method on `Session.isLocalScope(scope)` or `session.isLocal`:
     - `createLocalMemo`: when `Session.isLocalScope(scope)`, call `local.upsertMemo(scope, memo)` and return immediately (no `outbox.enqueueCreate`, no `sync.requestSync()`).
     - `saveLocal`: when `Session.isLocalScope(scope)`, skip `uploadedMap` lookup, write updated `MemoDetail` via `local.upsertMemo(scope, updated)` and return (no `outbox.enqueueUpdate`, no `sync.requestSync()`).
     - `uploadOrStageResource`: when `session.isLocal`, skip online upload completely, stage via `pendingResources.stageFile(...)`, and return `InsertedResource(..., isOfflineStaged = false, resolvedMemoId = currentId)`.
     - `renameResource` / `deleteResource`: when `session.isLocal`, only mutate `pendingResources` if `PendingResourceStore.isLocalResourceId(target.resourceId)` (never call `clientFor(session)`), rewrite doc via `ResourceDocumentCodec`, and `saveLocal`.
     - `deleteMemo`: when `session.isLocal`, soft-delete via `local.upsertMemo(scope, memo.copy(isDeleted = true, deletedAt = now, updatedAt = now))` (do NOT drop `pendingResources` so restore keeps images/attachments intact!).
     - `restoreMemo`: when `session.isLocal`, resolve memo, check existing notebooks (`local.getNotebooks(scope)`), ensure inbox if needed, compute `targetNb = LocalWorkspaceRules.resolveRestoreNotebookId(memo.notebookId, existingIds, inboxId)`, upsert `memo.copy(notebookId = targetNb, isDeleted = false, deletedAt = null, updatedAt = EdgeTime.now())` and return it.
     - `permanentDeleteMemo`: when `session.isLocal`, call `pendingResources.deleteForMemo(scope, id)` and `local.deleteMemo(scope, id)`.
     - `emptyTrash`: when `session.isLocal`, fetch `deletedIds = local.getDeletedMemoIds(scope)`, call `pendingResources.deleteForMemo(scope, id)` for each id, call `local.deleteAllDeletedMemos(scope)`, and return `deletedIds.size`.
     - `createNotebook`: when `session.isLocal`, validate non-blank name, construct `Notebook(id = "local_nb:${UUID.randomUUID()}", parentId = parentId, name = name.trim(), sortOrder = System.currentTimeMillis(), createdAt = now, updatedAt = now)`, `local.upsertNotebook(scope, nb)`, return `nb`.
     - `renameNotebook`: when `session.isLocal`, validate non-blank clean name, find existing notebook in `local.getNotebooks(scope)` (throw `IllegalArgumentException("笔记本不存在")` if missing), upsert updated `name` + `updatedAt`, return it.
     - `deleteNotebook`: when `session.isLocal`, keep `isInbox()` protection (`throw IllegalArgumentException("等待分类不能删除")`), call `local.markNotebookTreeTrashed(scope, subtree, EdgeTime.now(), softDeleteLocalMemos = true)` and do NOT delete `pendingResources` (notes are in Trash and restorable!).
     - `togglePin`: when `session.isLocal`, upsert `current.copy(isPinned = !current.isPinned, updatedAt = EdgeTime.now())` and return it.
     - `moveMemo`: when `session.isLocal`, upsert `current.copy(notebookId = targetNotebookId, updatedAt = EdgeTime.now())` and return it (no outbox).
     - `updateMemoTags`: when `session.isLocal`, upsert `current.copy(tags = normalized, updatedAt = EdgeTime.now())` and return it (no outbox).
     - `renameTag`: when `session.isLocal`, validate `clean`, iterate `local.getActiveTaggedMemos(scope)`, transform with `LocalWorkspaceRules.renameTagInList(memo.tags, oldTag, clean)`, batch-save changed memos with `updatedAt = now` via `local.upsertMemos(scope, updated)`.
     - `deleteTag`: when `session.isLocal`, iterate `local.getActiveTaggedMemos(scope)`, transform with `LocalWorkspaceRules.removeTagFromList(memo.tags, tag)`, batch-save changed memos with `updatedAt = now` via `local.upsertMemos(scope, updated)`.
     - `createMemoFromTemplate`: when `session.isLocal`, skip server call and create locally directly.
4. **`ResourceCache.kt`**:
   - Extract `companion object { fun resolveUrlOrNull(client: ApiClient?, source: String): HttpUrl? }` handling `http://`/`https://` directly and resolving `/` only when `client != null`.
   - Change `loadForWebView` and `load` to accept `client: ApiClient?`: when `client == null`, build an anonymous `Request.Builder().url(url).get().build()` for external `http(s)` URLs (never caching under `sameOrigin`), and return `null` for relative `/api/...` paths.
   - Change `resolveToFile` to accept `client: ApiClient?` and trailing default `http: OkHttpClient? = null`: handle `data:` and `PendingResourceStore.extractLocalId` first (zero network); if `client == null`, resolve `http(s)` URL via `resolveUrlOrNull(null, trimmed)` — if null throw `IOException("本地模式无法访问云端资源")`, otherwise download via `http` to `sharedDir` (or throw `IOException("无法加载远程资源")` if `http == null`).

- [ ] **Step 4: Wire Sync & Auth Isolation in `SyncCoordinator.kt`, `SyncWorker.kt`, `AuthRepository.kt`, `AppContainer.kt`, `EdgeNotesApp.kt`**

1. **`SyncCoordinator.kt`**:
   - `requestSync`: if `sessions.session.value.let { it == null || it.isLocal }` -> `debounced?.cancel(); return`.
   - `materializeMemo`: if `session.isLocal` -> `return@withLock memoId`.
   - `syncNow`: if `session == null || session.isLocal` -> `return@withLock false`.
2. **`SyncWorker.kt`**: `val session = container.sessions.session.value; if (session == null || session.isLocal) return Result.success()`.
3. **`EdgeNotesApp.kt`**: in `onStart`, only call `container.sync.requestSync(delayMs = 300)` when `container.sessions.session.value?.isLocal == false`.
4. **`AuthRepository.kt`**:
   - Add constructor callbacks `private val ensureLocalWorkspace: suspend () -> Unit = {}`, `private val cancelBackgroundSync: () -> Unit = {}`, `private val clearRemoteCache: () -> Unit = {}`.
   - Add `suspend fun enterLocalMode(): Session`: if current session is cloud (`!current.isLocal`), `runCatching { clientFor(current).logout() }` + `clearRemoteCache()`; call `cancelBackgroundSync()`; call `ensureLocalWorkspace()`; create & save `Session.local()`, return it.
   - Update `logout()`: only call `clientFor(session).logout()` when `!session.isLocal`, then `sessions.clear()` and `cancelBackgroundSync()`.
5. **`AppContainer.kt`**:
   - `clientFor(session: Session): ApiClient`: `check(!session.isLocal) { "本地模式不连接远程服务器" }` before constructing `ApiClient`.
   - Add `fun clientOrNull(session: Session): ApiClient? = if (session.isLocal) null else clientFor(session)`.
   - Wire `AuthRepository` with `ensureLocalWorkspace = { notes.ensureLocalInbox() }`, `cancelBackgroundSync = { SyncWorker.cancel(appContext) }`, `clearRemoteCache = { resourceCache.clear() }`.
   - In `onStartup()`: if `sessions.session.value?.isLocal == true`, call `SyncWorker.cancel(appContext)` and `notes.ensureLocalInbox()`.

- [ ] **Step 5: Run tests and debug compilation**

Run: `./gradlew :app:testDebugUnitTest :app:compileDebugKotlin`
Expected: PASS (all unit tests green, Kotlin compiles cleanly with zero errors).

- [ ] **Step 6: Commit**

```bash
git add app/src/main/java/com/nullptr/evernotes/data/db/Daos.kt app/src/main/java/com/nullptr/evernotes/data/sync/LocalStore.kt app/src/main/java/com/nullptr/evernotes/data/NotesRepository.kt app/src/main/java/com/nullptr/evernotes/editor/ResourceCache.kt app/src/main/java/com/nullptr/evernotes/data/sync/SyncCoordinator.kt app/src/main/java/com/nullptr/evernotes/data/sync/SyncWorker.kt app/src/main/java/com/nullptr/evernotes/data/AuthRepository.kt app/src/main/java/com/nullptr/evernotes/AppContainer.kt app/src/main/java/com/nullptr/evernotes/EdgeNotesApp.kt app/src/test/java/com/nullptr/evernotes/data/LocalModeIsolationTest.kt
git commit -m "feat(local): implement local CRUD, local-first ResourceCache, and sync isolation"
```

---

### Task 3: First-Launch Mode Choice, Scope-Keyed Navigation & Settings Switching

**Files:**
- Modify: `app/src/main/java/com/nullptr/evernotes/ui/AppNav.kt:30-111`
- Modify: `app/src/main/java/com/nullptr/evernotes/ui/login/LoginScreen.kt:63-299`
- Modify: `app/src/main/java/com/nullptr/evernotes/ui/settings/SettingsScreen.kt:86-410`
- Modify: `app/src/main/java/com/nullptr/evernotes/ui/companion/CompanionViewModel.kt:132-185`

**Interfaces:**
- Consumes: Task 1 (`Session.isLocal`, `Session.scope`, `LoginStep`, `LocalWorkspaceRules.resolveInitialLoginStep`), Task 2 (`AuthRepository.enterLocalMode`, `SyncCoordinator`)
- Produces:
  - `@Serializable object CloudLoginRoute` in `AppNav.kt`
  - `LoginViewModel(container: AppContainer, directCloudLogin: Boolean = false)` with `step: LoginStep`, `selectCloudMode()`, `backToModeChoice()`, `enterLocalMode()`
  - `LoginScreen(vm: LoginViewModel, onNavigateBack: (() -> Unit)? = null)`
  - `SettingsViewModel.switchToLocalMode()`
  - `SettingsScreen(vm: SettingsViewModel, onBack: () -> Unit, onConnectCloud: () -> Unit)`

- [ ] **Step 1: Update `AppNav.kt` for scope-keyed workspace switching & `CloudLoginRoute`**

In `app/src/main/java/com/nullptr/evernotes/ui/AppNav.kt`:
- Add `@Serializable object CloudLoginRoute`.
- Track `val activeScope = session?.scope` instead of `signedIn: Boolean`:
  ```kotlin
  var shownScope by remember { mutableStateOf(activeScope) }
  LaunchedEffect(activeScope) {
      if (activeScope == shownScope) return@LaunchedEffect
      shownScope = activeScope
      val target: Any = if (activeScope != null) HomeRoute else LoginRoute
      nav.navigate(target) { popUpTo(nav.graph.id) { inclusive = true } }
  }
  ```
- Add `composable<CloudLoginRoute>` hosting `LoginScreen(vm = viewModel { LoginViewModel(container, directCloudLogin = true) }, onNavigateBack = { nav.popBackStack() })`.
- Update `SettingsRoute` to pass `onConnectCloud = { nav.navigate(CloudLoginRoute) }`.
- In `CompanionRoute`, if `container.sessions.session.value?.isLocal == true`, invoke `LaunchedEffect(Unit) { nav.popBackStack() }` without creating/reloading `CompanionViewModel`.

- [ ] **Step 2: Implement first-launch mode choice & CloudForm navigation in `LoginScreen.kt`**

In `app/src/main/java/com/nullptr/evernotes/ui/login/LoginScreen.kt`:
- Add `directCloudLogin: Boolean = false` parameter to `LoginViewModel`.
- Initialize `var step by mutableStateOf(LocalWorkspaceRules.resolveInitialLoginStep(hasSessionEndedReason = container.sessionEndedReason.value != null, directCloudLogin = directCloudLogin))`.
- Add `fun selectCloudMode()` (`step = LoginStep.CloudForm; error = null`), `fun backToModeChoice()` (`mfa = null; code = ""; error = null; step = LoginStep.ChooseMode`), and `fun enterLocalMode()` (sets `busy = true`, launches `container.auth.enterLocalMode()`, surfaces error via `describe(e)` on failure).
- In `LoginScreen(vm: LoginViewModel, onNavigateBack: (() -> Unit)? = null)`:
  - When `vm.step == LoginStep.ChooseMode`: render the existing brand icon + `EdgeNotes` title + subtitle `"选择你的笔记存储方式"` + two polished Material 3 cards matching the existing rounded `Surface` aesthetic:
    1. **本地模式（纯本机存储）** (`Icons.Default.Smartphone`): `"无需服务器和账号，笔记与图片仅保存在本机，随时可在设置中切换"` -> calls `vm.enterLocalMode()` (shows inline spinner when `vm.busy`).
    2. **连接 Cloudflare（EdgeEver 服务）** (`Icons.Default.Cloud`): `"连接自建 EdgeEver 实例，支持多设备同步、AI 助手、语音速记与公开分享"` -> calls `vm.selectCloudMode()`.
    Show `vm.error` banner if local init ever fails.
  - When `vm.step == LoginStep.CloudForm`: add a clean top back row (`IconButton` with `Icons.AutoMirrored.Filled.ArrowBack` + label `"返回选择模式"` or `"返回设置"` when `onNavigateBack != null && vm.directCloudLogin`); preserve the exact existing server/username/password/MFA card; below the bottom hint, if `!vm.directCloudLogin`, show a `TextButton("或先使用本地模式")` calling `vm.enterLocalMode()`.

- [ ] **Step 3: Update `SettingsScreen.kt` and guard `CompanionViewModel.kt`**

In `app/src/main/java/com/nullptr/evernotes/ui/settings/SettingsScreen.kt`:
- Add `fun switchToLocalMode()` in `SettingsViewModel` calling `container.auth.enterLocalMode()` inside `viewModelScope.launch`.
- In `SettingsScreen(vm: SettingsViewModel, onBack: () -> Unit, onConnectCloud: () -> Unit)`:
  - Compute `val isLocal = session?.isLocal == true`.
  - First `item`:
    - If `isLocal`: `Section("存储模式")` with `Line("当前模式", "本地模式")`, `Line("数据位置", "仅保存在本机")`, helper text `"你的笔记、笔记本和附件均保存在本机；随时可以连接 Cloudflare 服务切换到云端工作区，本机数据不会丢失。"`, and primary `Button(onClick = onConnectCloud)` labeled `"连接 Cloudflare 服务"`.
    - Else: existing `Section("账户")` plus `OutlinedButton(onClick = { confirmSwitchLocal = true })` labeled `"切换到本地模式"` (confirm dialog explains `"将退出当前云端会话并切换到纯本地工作区。云端本机缓存与未同步修改会保留，重新登录同一账号后继续同步。"` -> calls `vm.switchToLocalMode()`).
  - Wrap `Section("同步")`, `outbox` list, `Section("AI 助手")`, and `"退出登录"` button with `if (!isLocal)`.
  - In `Section("图片与附件")`: display `"插入前压缩图片"` when `isLocal` (vs `"上传前压缩图片"` in cloud mode).

In `app/src/main/java/com/nullptr/evernotes/ui/companion/CompanionViewModel.kt`:
- Guard `init` and `reload`: if `session == null || session?.isLocal == true`, set `loading = false` and return immediately without calling `container.companion`.

- [ ] **Step 4: Run unit tests & debug compile**

Run: `./gradlew :app:testDebugUnitTest :app:compileDebugKotlin`
Expected: PASS (zero compile errors, all tests pass).

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/nullptr/evernotes/ui/AppNav.kt app/src/main/java/com/nullptr/evernotes/ui/login/LoginScreen.kt app/src/main/java/com/nullptr/evernotes/ui/settings/SettingsScreen.kt app/src/main/java/com/nullptr/evernotes/ui/companion/CompanionViewModel.kt
git commit -m "feat(ui): add first-launch mode selector, scope-keyed nav, and settings mode switching"
```

---

### Task 4: Home, Note, Share/Export & Share-In Local Mode UI Adaptation + Full Verification

**Files:**
- Modify: `app/src/main/java/com/nullptr/evernotes/ui/home/HomeViewModel.kt:45-175`
- Modify: `app/src/main/java/com/nullptr/evernotes/ui/home/HomeScreen.kt:130-315,430-450,575-615,912-1000`
- Modify: `app/src/main/java/com/nullptr/evernotes/ui/note/NoteViewModel.kt:705-850,1420-1445`
- Modify: `app/src/main/java/com/nullptr/evernotes/ui/note/NoteScreen.kt:470-730,985-1020,1135-1270,1320-1375,1510-1565`
- Modify: `app/src/main/java/com/nullptr/evernotes/ui/note/ShareAndExportSheet.kt:133-170,283-335`
- Modify: `app/src/main/java/com/nullptr/evernotes/ui/note/ImagePreviewDialog.kt:112-121`
- Modify: `app/src/main/java/com/nullptr/evernotes/ui/note/ResourceActionSheet.kt:85-95`
- Modify: `app/src/main/java/com/nullptr/evernotes/ui/share/ShareImportDialog.kt:210-280`
- Test (Create): `app/src/test/java/com/nullptr/evernotes/ui/LocalModeUiPolicyTest.kt`

**Interfaces:**
- Consumes: Task 1 (`LocalWorkspaceRules.capabilitiesFor`), Task 2 (`AppContainer.clientOrNull`, `ResourceCache` nullable `client` + `http` param, `NotesRepository` local CRUD), Task 3 (Navigation/Settings)
- Produces: Complete local-mode UI compliance across every screen in Spec Section 4.3, verified by full unit suite + Debug/Release APK builds.

- [ ] **Step 1: Write `LocalModeUiPolicyTest.kt` verifying UI capability decisions**

```kotlin
// app/src/test/java/com/nullptr/evernotes/ui/LocalModeUiPolicyTest.kt
package com.nullptr.evernotes.ui

import com.nullptr.evernotes.data.LocalWorkspaceRules
import com.nullptr.evernotes.data.api.AuthUser
import com.nullptr.evernotes.data.session.Session
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalModeUiPolicyTest {
    @Test
    fun localSessionHidesAllCloudOnlyNoteAndHomeEntryPoints() {
        val caps = LocalWorkspaceRules.capabilitiesFor(Session.local())
        assertFalse(caps.aiAssistant)
        assertFalse(caps.aiCompanion)
        assertFalse(caps.aiTagSuggestions)
        assertFalse(caps.voiceTranscription)
        assertFalse(caps.revisions)
        assertFalse(caps.cloudTemplates)
        assertFalse(caps.publicShareLink)
        assertFalse(caps.sync)
    }

    @Test
    fun nullSessionDisablesAllCloudCapabilitiesSafely() {
        val caps = LocalWorkspaceRules.capabilitiesFor(null)
        assertFalse(caps.aiAssistant)
        assertFalse(caps.sync)
    }

    @Test
    fun cloudSessionEnablesAllCloudEntryPoints() {
        val caps = LocalWorkspaceRules.capabilitiesFor(
            Session("https://notes.example.com", "tok", AuthUser("u1", "admin")),
        )
        assertTrue(caps.aiAssistant)
        assertTrue(caps.aiCompanion)
        assertTrue(caps.publicShareLink)
        assertTrue(caps.sync)
    }
}
```

- [ ] **Step 2: Adapt `HomeViewModel.kt` and `HomeScreen.kt`**

1. **`HomeViewModel.kt`**:
   - Add `val isLocalMode: StateFlow<Boolean> = sessionState.map { it?.isLocal == true }.stateIn(viewModelScope, SharingStarted.Eagerly, sessionState.value?.isLocal == true)`.
   - Guard `refresh()`: if `sessionState.value?.isLocal == true`, return immediately.
   - Update empty-notebook message in `createNote()` when `s.isLocal`: `"还没有笔记本，请在侧边栏新建一个笔记本。"`.
2. **`HomeScreen.kt`**:
   - Collect `val isLocal by vm.isLocalMode.collectAsState()` and `val caps = remember(session) { LocalWorkspaceRules.capabilitiesFor(session) }`.
   - Drawer header subtitle: pass `subtitle = if (isLocal) "仅保存在本机" else baseUrl.orEmpty().removePrefix("https://")`.
   - Hide `"AI 伴侣"` and `"从模板新建"` in both `TopAppBar` actions and `NotebookDrawer` when `!caps.aiCompanion` / `!caps.cloudTemplates`, and set `showTemplateAction` in `EmptyState` to require `caps.cloudTemplates`.
   - Only launch `LaunchedEffect(sync.lastError)` when `caps.sync`.
   - When `!caps.sync`, render the list/empty state inside a plain `Box(Modifier.fillMaxSize().padding(padding))` instead of `PullToRefreshBox` so pulling down never spins or invokes sync.
   - Empty trash dialog copy: `if (isLocal) "将永久删除回收站中的全部笔记，此操作不可恢复。" else "将永久删除回收站中的全部笔记，此操作不可恢复（需联网）。"`.
   - Also check any batch permanent delete dialog copy in `HomeScreen.kt` and strip `（需联网）` when `isLocal`.

- [ ] **Step 3: Adapt `NoteViewModel.kt`, `NoteScreen.kt`, `ShareAndExportSheet.kt`, `ImagePreviewDialog.kt`, `ResourceActionSheet.kt`, and `ShareImportDialog.kt`**

1. **`NoteViewModel.kt`**:
   - In `insertImages` and `insertAttachment`: compute `val isLocal = session.isLocal` and `val effectiveOnline = !isLocal && NotesRepository.isNetworkLikelyAvailable(appContext)`.
     - Use progress labels `"正在保存图片$suffix…"` / `"正在保存 ${prepared.filename}…"` when `isLocal`.
     - Pass `isOnline = effectiveOnline` to `repo.uploadOrStageResource`.
     - Suppress offline-staged toast in local mode (since `isOfflineStaged` is `false` for local mode).
   - In `onLeave` and `finishEditing`: only call `container.sync.requestSync(300)` when `currentSession?.isLocal != true`.
2. **`NoteScreen.kt`**:
   - Compute `val caps = remember(vm.currentSession) { LocalWorkspaceRules.capabilitiesFor(vm.currentSession) }` and `val isLocalMode = vm.currentSession?.isLocal == true`.
   - Hide all 3 TopAppBar `"AI 助手"` `IconButton`s when `!caps.aiAssistant`.
   - Hide all 3 `"语音速记"` triggers (Outliner editing TopAppBar Mic, More menu, Insert bottom sheet) when `!caps.voiceTranscription`.
   - Hide both `"历史版本"` menu items (normal & trash) when `!caps.revisions`.
   - Hide `"存为模板"` menu item when `!caps.cloudTemplates || isLocalUnsynced`.
   - `view.canAskAiSelection`: require `LocalWorkspaceRules.capabilitiesFor(currentVm.currentSession).aiAssistant`.
   - `showFloatingAskAi`: require `caps.aiAssistant`.
   - `TagPickerSheet.onSuggestTags`: require `caps.aiTagSuggestions`.
   - `ResourceActionSheet.onTranscribeAudio`: require `caps.voiceTranscription`.
   - `NoteEditorView` `resourceLoader`: pass `client = container.clientOrNull(session)`.
   - `confirmPermanentDelete` dialog text: `if (isLocalMode) "彻底删除后无法恢复，确定删除吗？" else "彻底删除后无法恢复（需联网），确定删除吗？"`.
   - Guard `openAiAssistant`: return immediately if `!LocalWorkspaceRules.capabilitiesFor(activeVm.currentSession).aiAssistant`.
3. **`ShareAndExportSheet.kt`**:
   - Compute `val isLocalMode = session.isLocal` and `val api = remember(session) { container.clientOrNull(session) }`.
   - `val isLocalOnly = isLocalMode || memo.id.startsWith("local:") || memo.contentHash.startsWith("local:")`.
   - Only render the `SingleChoiceSegmentedButtonRow` (`公开链接 / 导出`) when `!isLocalMode`; when `isLocalMode`, title says `"导出笔记"` and body always renders the Export tab (`ShareTab.Export`). Guard `patchShare` / `LaunchedEffect` with `val client = api ?: return@launch` / `if (isLocalOnly || api == null)`.
4. **`ImagePreviewDialog.kt` & `ResourceActionSheet.kt`**:
   - Pass `client = container.clientOrNull(session)` and `http = container.http` to `container.resourceCache.resolveToFile(...)`.
5. **`ShareImportDialog.kt`**:
   - Compute `val isLocalMode = session.isLocal` and `val isOnline = !isLocalMode && NotesRepository.isNetworkLikelyAvailable(context)`.
   - When `isLocalMode`, set `saveStatus = "正在保存图片 (${index + 1}/${remainingImages.size})…"` and skip `container.sync.requestSync(200)`.
   - Update empty-notebook error to `"暂无可用笔记本，请先在首页新建笔记本"` when `isLocalMode`.

- [ ] **Step 4: Run full test suite, Debug & Release builds, and static checks**

Run:
```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease && git status --short third_party/edgeever
```
Expected:
- `BUILD SUCCESSFUL` with 0 test failures/errors/skipped across all suites (including `SessionModeTest`, `LocalWorkspaceRulesTest`, `LocalModeIsolationTest`, `LocalModeUiPolicyTest`).
- Debug and Release APKs build cleanly.
- `git status --short third_party/edgeever` prints empty output.
- Verify `AppDatabase.kt` still has `version = 2` and `app/build.gradle.kts` has zero added dependencies.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/nullptr/evernotes/ui/home/HomeViewModel.kt app/src/main/java/com/nullptr/evernotes/ui/home/HomeScreen.kt app/src/main/java/com/nullptr/evernotes/ui/note/NoteViewModel.kt app/src/main/java/com/nullptr/evernotes/ui/note/NoteScreen.kt app/src/main/java/com/nullptr/evernotes/ui/note/ShareAndExportSheet.kt app/src/main/java/com/nullptr/evernotes/ui/note/ImagePreviewDialog.kt app/src/main/java/com/nullptr/evernotes/ui/note/ResourceActionSheet.kt app/src/main/java/com/nullptr/evernotes/ui/share/ShareImportDialog.kt app/src/test/java/com/nullptr/evernotes/ui/LocalModeUiPolicyTest.kt
git commit -m "feat(ui): adapt home, note, export, and share-in screens for local mode"
```
