# 本地模式设计规范（首次选择、独立双工作区与全链路离线笔记）

- **日期**：2026-11-28
- **项目**：EdgeNotes Android 客户端（`com.nullptr.evernotes`）
- **范围**：子项目 B（#2 本地模式 — 首次启动选择 Cloudflare 或本地模式、纯本地笔记/笔记本/标签/回收站/附件 CRUD、零网络与同步彻底隔离、设置页无痛切换、云端专属入口隐藏）
- **状态**：待评审

---

## 1. 背景、目标与约束

### 1.1 目标与产品边界

1. **首次启动模式选择**：
   - 新安装无会话（`session == null`）启动时，先展示「选择存储模式」欢迎页，提供清晰二选一：
     - **连接 Cloudflare（EdgeEver 服务）**：进入原有服务器登录与 MFA 两步验证流程（顶栏支持返回模式选择页）。
     - **本地模式（纯本机存储）**：无需账号与服务器，幂等初始化默认「等待分类」笔记本后直接进入首页。
   - **老用户升级无感兼容**：已登录 Cloudflare 的老用户升级后，已有加密会话默认反序列化为云端模式，不重复弹窗打扰；因云端会话失效被退回登录页时，直接展示 Cloudflare 登录表单与失效原因，同时提供「改用本地模式」切换入口。
2. **独立双工作区与随时切换**：
   - 本地模式与 Cloudflare 账户在 Room 数据库中按 `scope` 彻底隔离，互不覆盖、互不混流、不做自动合并迁移。
   - 在设置页可随时由本地模式「连接 Cloudflare 服务」（推入登录页而不提前清除本地会话，反悔返回仍保留在本地设置页；登录成功后自动切换到云端工作区，本地数据原封不动留在本机），也可由 Cloudflare 模式「切换到本地模式」（弹窗说明保留本机云端缓存与未同步修改后，退出云端会话、取消后台同步任务并切入本地工作区）。
3. **本地纯笔记全功能闭环**：
   - 本地模式完整支持：新建/阅读/编辑笔记（富文本、幕布大纲、思维导图三视图、定位编辑、实时字数、页内查找）、多级笔记本树 CRUD、标签编辑与全局重命名/删除、置顶/移动、回收站软删除/恢复/彻底删除/清空、拍照/选图/选文件插入与本地持久化渲染、全屏看图、PDF 预览、附件打开/分享/另存为/重命名/删除、系统分享与网页剪藏导入（`ShareImportDialog`）、长图（PNG/JPEG）与 Markdown 本地导出。
4. **云端专属功能干净隐藏**：
   - 依赖 Cloudflare 服务端的功能在本地模式全部隐藏（绝不触发服务端请求或报错）：同步与下拉刷新同步、AI 助手（含顶栏按钮、选区悬浮「询问 AI」胶囊、WebView 原生 `ActionMode`「询问 AI」）、AI 伴侣、AI 推荐标签、语音速记与音频转写、云端历史版本、云端模板与存为模板、公开分享链接。

### 1.2 工程约束

- **严禁修改** `third_party/edgeever` 上游子模块。
- **不升级** Room `AppDatabase` 版本号（保持 v2），复用现有按 `scope` 分区的 6 张表与 `filesDir/pending_resources/` 持久化目录。
- **不新增** 第三方 Gradle 依赖（单元测试保持纯 JVM JUnit4）。
- **零隐式联网**：本地模式下严禁构造 `ApiClient`、严禁入队 `outbox`、严禁触发 `SyncCoordinator` 或 `SyncWorker`。

---

## 2. 会话模型、路由与工作区隔离

### 2.1 `SessionMode` 与向后兼容序列化（`data/session/SessionStore.kt`）

- 新增 `@Serializable enum class SessionMode { Cloud, Local }`。
- 扩展 `Session`：
  ```kotlin
  @Serializable
  data class Session(
      val baseUrl: String,
      val token: String,
      val user: AuthUser,
      val mode: SessionMode = SessionMode.Cloud,
  ) {
      val isLocal: Boolean get() = mode == SessionMode.Local
      val scope: String get() = if (isLocal) LOCAL_SCOPE else "${baseUrl.lowercase()}|${user.id}"

      companion object {
          const val LOCAL_BASE_URL = "local://device"
          const val LOCAL_USER_ID = "local"
          const val LOCAL_SCOPE = "$LOCAL_BASE_URL|$LOCAL_USER_ID"

          fun isLocalScope(scope: String): Boolean = scope == LOCAL_SCOPE

          fun local(): Session = Session(
              baseUrl = LOCAL_BASE_URL,
              token = "",
              user = AuthUser(
                  id = LOCAL_USER_ID,
                  username = LOCAL_USER_ID,
                  displayName = "本地笔记",
                  role = "owner",
              ),
              mode = SessionMode.Local,
          )
      }
  }
  ```
- 因为 `EdgeJson` 配置了 `ignoreUnknownKeys = true` 与 `encodeDefaults = true`，老版本保存的不含 `mode` 字段的加密 JSON 反序列化后自动获得 `SessionMode.Cloud`，与旧逻辑 100% 兼容。
- `LOCAL_SCOPE = "local://device|local"` 永远不会与合法 `http://` / `https://` 实例的 `scope` 碰撞，因此在仅传入 `scope: String` 的仓库底层方法中也可通过 `Session.isLocalScope(scope)` 稳定识别本地模式。

### 2.2 零网络与同步彻底隔离（`AppContainer.kt` / `SyncCoordinator.kt` / `SyncWorker.kt` / `EdgeNotesApp.kt` / `AuthRepository.kt`）

1. **硬防线（`AppContainer.kt`）**：
   - `clientFor(session: Session): ApiClient`：若 `session.isLocal`，立即抛出 `IllegalStateException("本地模式不连接远程服务器")`，作为 fail-fast 守卫防止任何遗漏路径偷偷联网。
   - 新增 `clientOrNull(session: Session): ApiClient? = if (session.isLocal) null else clientFor(session)`，供兼容本地与云端的组件（`ResourceCache`、`ShareAndExportSheet`）调用。
   - `onStartup()`：若当前已保存的 `sessions.session.value?.isLocal == true`，取消任何遗留的 `SyncWorker` 并幂等调用 `notes.ensureLocalInbox()`，确保本地默认收件箱始终存在。
2. **同步短路径（`SyncCoordinator.kt` / `SyncWorker.kt` / `EdgeNotesApp.kt`）**：
   - `SyncCoordinator.requestSync()`：若当前 `sessions.session.value?.isLocal != false`，取消防抖任务并直接返回（不启动协程）。
   - `SyncCoordinator.syncNow()`：若 `session == null || session.isLocal`，立即返回 `false` 且不修改 `lastError`、不调度 `SyncWorker`。
   - `SyncCoordinator.materializeMemo()`：若 `session.isLocal`，直接返回原 `memoId`（或拒绝调用云端建稿）。
   - `SyncWorker.doWork()`：若 `session == null || session.isLocal`，直接返回 `Result.success()`。
   - `EdgeNotesApp` 前台生命周期回调：仅当 `session != null && !session.isLocal` 时调用 `sync.requestSync(300)`。
3. **模式切换入口（`AuthRepository.kt`）**：
   - 注入 `ensureLocalWorkspace: suspend () -> Unit` 与 `cancelBackgroundSync: () -> Unit` 回调。
   - 新增 `suspend fun enterLocalMode(): Session`：
     - 若当前处于云端会话，先 best-effort 调用 `runCatching { clientFor(current).logout() }` 并清理 `resourceCache`（仅清理 `cacheDir` 远程缓存，绝不触碰 `filesDir/pending_resources/`）；
     - 调用 `cancelBackgroundSync()` 取消后台同步；
     - 调用 `ensureLocalWorkspace()` 幂等创建「等待分类」收件箱；
     - 保存 `Session.local()` 并返回。
   - `logout()`：仅对非本地会话调用远端 logout，随后 `sessions.clear()` 并调用 `cancelBackgroundSync()`。

### 2.3 导航与工作区切换（`ui/AppNav.kt`）

- 将 `AppNav` 监听重置导航栈的键由 `signedIn: Boolean` 升级为 `val activeScope = session?.scope`：
  - 当 `activeScope` 从 `null` 变为任意非空 `scope`（首次选本地或登录 Cloudflare），或从 `LOCAL_SCOPE` 切换到云端 `scope`（在设置中连接 Cloudflare 成功），或从云端 `scope` 切换到 `LOCAL_SCOPE`（在设置中切换到本地模式）时，统一重置导航栈到 `HomeRoute`，确保 `HomeViewModel` 与全部 Flow 按新 `scope` 重新挂载。
  - 当 `activeScope` 变为 `null`（云端退出或掉线）时，重置导航栈到 `LoginRoute`。
- 新增路由 `@Serializable object CloudLoginRoute`（或 `LoginRoute(val initialStep: String = "choose", val allowBackToLocal: Boolean = false)`）：
  - `session == null` 时入口为 `LoginRoute`（无返回栈）；
  - 本地模式设置页点击「连接 Cloudflare 服务」时导航到 `CloudLoginRoute`（保留设置页在返回栈中且不清空当前本地会话）：
    - 用户点击返回键 -> 顺利退回本地模式设置页；
    - 用户输入账号密码登录成功 -> `sessions.save(cloudSession)` 改变 `activeScope` -> `AppNav` 自动清栈进入云端 `HomeRoute`，本地模式数据原封不动保存在 `LOCAL_SCOPE`。
- `CompanionRoute` 入口虽在本地模式隐藏，仍在 `AppNav` / `CompanionViewModel` 增加守卫：遇到 `session?.isLocal == true` 时不发起任何网络请求并安全返回。

---

## 3. 全链路本地 CRUD 与资源持久化

### 3.1 默认笔记本与纯逻辑规则（新增 `data/LocalWorkspaceRules.kt`）

抽出无 Android/Room 依赖的纯 Kotlin 规则对象 `LocalWorkspaceRules`，便于完备单元测试：

- **默认收件箱常量与工厂**：
  - `LOCAL_INBOX_ID = "local_inbox"`，`LOCAL_INBOX_NAME = "等待分类"`，`LOCAL_INBOX_SLUG = "inbox"`；
  - `createInboxNotebook(now: String): Notebook`：生成 `id = LOCAL_INBOX_ID, slug = "inbox", name = "等待分类", sortOrder = 0L`（匹配 `Notebook.isInbox()` 判定）。
- **恢复笔记时的目标笔记本校验**：
  - `resolveRestoreNotebookId(originalNotebookId: String, existingNotebookIds: Set<String>, fallbackInboxId: String): String`：若原笔记本仍在集合中则保留，否则回落到 `fallbackInboxId`（防止笔记本被删后从回收站恢复的笔记变成不可见孤儿）。
- **本地标签批量改写纯函数**：
  - `renameTagInList(tags: List<String>, oldTag: String, newTag: String): List<String>?`：忽略大小写精确匹配 `oldTag`（复用 `MemoTags.hasExactTag`），若命中则替换为 `newTag` 并经 `MemoTags.normalize` 去重规范化，未命中返回 `null`。
  - `removeTagFromList(tags: List<String>, targetTag: String): List<String>?`：移除精确匹配项，未命中返回 `null`。
- **本地模式首次启动步骤判定**：
  - `resolveInitialLoginStep(hasSessionEndedReason: Boolean, directCloudLogin: Boolean): LoginStep`：若 `directCloudLogin` 或 `hasSessionEndedReason` 为真则直接进入 `CloudForm`，否则进入 `ChooseMode`。

### 3.2 `LocalStore` 与 `MemoDao` 补充查询（`data/db/Daos.kt` / `data/sync/LocalStore.kt`）

在不改表结构、不升级 Room v2 的前提下，为 `MemoDao` 增补只读查询：

- `suspend fun getDeletedIds(scope: String): List<String>`：清空回收站前获取全部已删笔记 ID，便于同步清理本地附件文件。
- `suspend fun getAllActiveTagged(scope: String): List<MemoEntity>`：查询同 `scope` 下 `is_deleted = 0 AND tags_text <> ''` 的笔记，供本地标签重命名/删除事务使用。
- `LocalStore.markNotebookTreeTrashed(scope, notebookIds, now, softDeleteLocalMemos: Boolean = false)`：
  - 云端模式保持原行为（`softDeleteLocalMemos = false`：`local:` 未同步草稿直接删除，云端笔记软删）；
  - 本地模式传入 `softDeleteLocalMemos = true`：所有本地笔记统一软删进入回收站（`isDeleted = true, deletedAt = now`），并删除对应笔记本行，**不删除关联附件文件**以便后续恢复。
- `LocalStore.ensureLocalInbox(scope: String)`: 在事务中检查 `notebooks.getAll(scope)` 是否存在 `it.isInbox()`，若不存在则插入 `LocalWorkspaceRules.createInboxNotebook(EdgeTime.now())`。

### 3.3 `NotesRepository` 本地模式分流（`data/NotesRepository.kt`）

所有方法按 `session.isLocal` / `Session.isLocalScope(scope)` 明确分流，确保本地模式零 `outbox`、零 `clientFor`、零 `sync.requestSync`：

| 操作 | 云端模式行为（保持不变） | 本地模式行为（`isLocal == true`） |
| :--- | :--- | :--- |
| `ensureLocalInbox()` | 不适用 | 幂等确保 `LOCAL_SCOPE` 存在「等待分类」 |
| `createLocalMemo(scope, ...)` | 写 Room + `outbox.enqueueCreate` + 触发同步 | 仅写 Room，**不写 outbox、不触发同步** |
| `saveLocal(scope, ...)` | 写 Room + `outbox.enqueueUpdate` + 触发同步 | 仅写 Room（跳过 `uploadedMap` 重写与 `outbox`、不触发同步） |
| `uploadOrStageResource(session, ...)` | 在线直传或离线暂存 | 直接落盘 `pendingResources.stageFile(...)`，返回 `isOfflineStaged = false`（作为正式本地附件） |
| `renameResource / deleteResource` | 本地 id 改表，远端 id 调 API | 仅改/删 `pendingResources` 并保存文档，绝不调 API |
| `deleteMemo(session, memoId)` | `local:` 直接丢弃，远端调 API 软删 | 本地软删：`upsertMemo(isDeleted = true, deletedAt = now)`，**保留本地附件** |
| `restoreMemo(session, memoId)` | 调 API 恢复并刷新 | 本地恢复：`isDeleted = false, deletedAt = null`，若原笔记本已删自动归入「等待分类」 |
| `permanentDeleteMemo(session, memoId)` | 调 API 永久删除 | 删除 `pendingResources.deleteForMemo` + `local.deleteMemo` |
| `emptyTrash(session)` | 调 API 清空并删表 | 先查 `getDeletedIds(scope)` 逐一删除 `pendingResources`，再删表并返回删除条数 |
| `createNotebook(session, name, parentId)` | 调 API 创建 | 本地生成 `local_nb:${UUID.randomUUID()}`、`sortOrder = System.currentTimeMillis()` 并写入 Room |
| `renameNotebook(session, id, newName)` | 调 API 更新 | 本地读取并更新名称与 `updatedAt` 写入 Room |
| `deleteNotebook(session, id)` | 保护收件箱后调 API | 保护 `isInbox()` 不可删；调用 `markNotebookTreeTrashed(..., softDeleteLocalMemos = true)` 保留附件并将下属笔记移入回收站 |
| `togglePin(session, memoId)` | 具象化并调 API | 本地翻转 `isPinned` 与 `updatedAt` 写入 Room |
| `moveMemo(session, memoId, targetId)` | 调 API 或离线入 outbox | 直接更新 `notebookId` 与 `updatedAt` 写入 Room（不写 outbox） |
| `updateMemoTags(session, memoId, rawTags)` | 调 API 或离线入 outbox | 直接更新规范化 `tags` 与 `updatedAt` 写入 Room（不写 outbox） |
| `renameTag(session, oldTag, newName)` | 调 API 后强同步 | 在 Room 事务中批量更新所有匹配该标签的活跃笔记 |
| `deleteTag(session, tag)` | 调 API 后强同步 | 在 Room 事务中批量移除所有活跃笔记中的该标签 |

### 3.4 本地图片与附件渲染/预览（`editor/ResourceCache.kt`）

- 将 `loadForWebView` 与 `resolveToFile` 的 `client` 参数改为可空：`client: ApiClient?`。
- `loadForWebView(client: ApiClient?, http, pendingResources, scope, source)`：
  1. 优先查 `pendingResources.resolveLocalForWebViewBlocking(scope, source)`，命中 `FileHit` 直接返回本地文件流；
  2. 若未命中本地资源且 `client != null`，保持原有云端加载与磁盘缓存逻辑；
  3. 若 `client == null`：对于完整 `http://` / `https://` 外链图片（如网页剪藏保留的外图）允许直接用匿名 `http` 加载；对于相对路径 `/api/...` 直接返回 `null` 不抛异常。
- `resolveToFile(client: ApiClient?, http, pendingResources, scope, source, onProgress)`：
  1. `data:` URI 与 `PendingResourceStore` 本地附件直接解析返回本地 `File`，全程零网络、零 `client` 依赖；
  2. 若 `client == null` 且遇到 `http://`/`https://` 外链则支持直接下载到 `sharedDir`；遇到云端相对路径 `/api/...` 则抛出明确 `IOException("本地模式无法访问云端资源")`。
- 所有调用点（`NoteScreen.kt`、`ImagePreviewDialog.kt`、`ResourceActionSheet.kt`）统一传入 `container.clientOrNull(session)`。

---

## 4. UI 流程与云端入口降级

### 4.1 首次启动模式选择页与云端登录页（`ui/login/LoginScreen.kt`）

- `LoginViewModel` 增加：
  - `enum class LoginStep { ChooseMode, CloudForm }`；
  - 构造参数 `directCloudLogin: Boolean = false`（从本地设置页「连接 Cloudflare」进入时为 `true`，直接展示登录表单；新装启动时按 `LocalWorkspaceRules.resolveInitialLoginStep` 决定默认步骤）；
  - `fun selectCloudMode()` / `fun backToModeChoice()`；
  - `fun enterLocalMode()`：置 `busy = true`，协程调用 `container.auth.enterLocalMode()`，失败时通过 `error` 反馈。
- **选择模式页 UI（`LoginStep.ChooseMode`）**：
  - 保留居中品牌图标 + `EdgeNotes` 标题 + 副标题「选择你的笔记存储方式」；
  - 两张圆角卡片（风格与现有登录卡片一致）：
    1. **本地模式（纯本机存储）**：图标 `Icons.Default.PhoneAndroid`（或 `Smartphone`），副标题「无需服务器和账号，笔记与图片仅保存在本机，随时可在设置中连接云端」，点击直接进入本地模式（带加载态）；
    2. **连接 Cloudflare（EdgeEver 服务）**：图标 `Icons.Default.Cloud`，副标题「连接自建 EdgeEver 实例，支持多设备同步、AI 助手、语音速记与公开分享」，点击切入 `CloudForm`。
- **云端登录表单 UI（`LoginStep.CloudForm`）**：
  - 顶部增加导航返回按钮：若 `directCloudLogin == true` 点击触发 `onNavigateBack()` 返回本地设置页；否则点击 `vm.backToModeChoice()` 回到模式选择页。
  - 底部文案下方保留轻量文本按钮「或先使用本地模式」（非 `directCloudLogin` 时展示），方便掉线重登用户也可一键切本地。

### 4.2 设置页模式展示与无痛切换（`ui/settings/SettingsScreen.kt`）

- **本地模式（`session?.isLocal == true`）**：
  - 顶部卡片标题为「存储模式」：
    - `Line("当前模式", "本地模式")`
    - `Line("数据位置", "仅保存在本机")`
    - 简短提示：「你的笔记、笔记本和附件均保存在本机；随时可以连接 Cloudflare 服务切换到云端工作区，本机数据不会丢失。」
    - 主按钮「连接 Cloudflare 服务」-> 调用 `onConnectCloud()` 推入 `CloudLoginRoute`。
  - 隐藏「同步」、「未同步的修改」、「AI 助手」区块与底部「退出登录」按钮。
  - 完整保留「外观与主题」、「编辑器（新建默认模式）」、「图片与附件（插入前压缩图片，文案在本地模式下微调为『插入前压缩图片』）」、「笔记字体」、「关于」。
- **Cloudflare 模式（`session?.isLocal == false`）**：
  - 保留全部现有区块；在「账户」卡片内增加次要 `OutlinedButton("切换到本地模式")` -> 弹出确认对话框，说明「将退出当前云端会话并切换到纯本地工作区。云端本机缓存与未同步修改会保留，重新登录同一账号后继续同步」，确认后调用 `vm.switchToLocalMode()`。

### 4.3 全 App 云端专属入口隐藏矩阵

| 页面 | 隐藏或调整项（仅 `isLocal == true` 生效） | 保持完整可用 |
| :--- | :--- | :--- |
| **主页（`HomeScreen.kt` / `HomeViewModel.kt`）** | 抽屉副标题显示「仅保存在本机」；隐藏顶栏与抽屉的「AI 伴侣」「从模板新建」及空态模板按钮；禁用下拉同步刷新（不渲染 `PullToRefreshBox` 的刷新触发）且不弹出 `sync.lastError`；`MemoRow` 永无 `hasPending` 角标 | 全部笔记、搜索、多级笔记本 CRUD、标签筛选/重命名/删除、回收站与清空、多选批量操作、深浅色切换、设置 |
| **笔记详情页（`NoteScreen.kt` / `NoteViewModel.kt`）** | 隐藏顶栏 3 处「AI 助手」图标；隐藏选区悬浮「询问 AI」胶囊；`view.canAskAiSelection` 返回 `false`（不注入系统选区菜单「询问 AI」）；隐藏 3 处「语音速记」入口；隐藏「历史版本」（正常与回收站 2 处）；隐藏「存为模板」；`TagPickerSheet` 的 `onSuggestTags = null`；`ResourceActionSheet` 的 `onTranscribeAudio = null`；插入图片/附件提示改为「已插入图片/附件」 | 富文本/大纲/导图三视图、定位编辑、实时字数、页内查找、置顶、移动笔记本、编辑标签、拍照/选图/选文件插入与本地渲染、图片全屏预览、PDF 预览、附件重命名/删除/打开/另存为、移入/恢复/彻底删除回收站 |
| **分享与导出（`ShareAndExportSheet.kt`）** | 使用 `clientOrNull(session)`；隐藏「公开链接 / 导出」Tab 切换栏，直接展示「导出」面板 | 长图导出（PNG/JPEG 分享与保存）、Markdown 文件导出与分享 |
| **系统分享导入（`ShareImportDialog.kt`）** | 不调用 `sync.requestSync`；保存图片时跳过网络判断直接本地保存，进度提示改为「正在保存第 i/n 张图片…」 | 文字导入、网页剪藏（HTTP + 微信 WebView 渲染）、多图导入、选笔记本、选标签 |

---

## 5. 测试与验证计划

1. **纯 Kotlin 单元测试（零新增依赖）**：
   - 新增 `app/src/test/java/com/nullptr/evernotes/data/session/SessionModeTest.kt`：
     - 验证 `Session.local()` 的字段、`isLocal == true`、`scope == Session.LOCAL_SCOPE` 与 `Session.isLocalScope(...)`；
     - 验证老版本不含 `mode` 字段的 `Session` JSON 通过 `EdgeJson` 反序列化默认得到 `SessionMode.Cloud` 且 `isLocal == false`；
     - 验证含 `mode = Local` 的 JSON 往返序列化一致性；
     - 验证 `LocalWorkspaceRules.resolveInitialLoginStep(...)` 在新装、掉线重登、从设置连接云端三种场景下的初始步骤。
   - 新增 `app/src/test/java/com/nullptr/evernotes/data/LocalWorkspaceRulesTest.kt`：
     - 验证 `createInboxNotebook` 满足 `Notebook.isInbox() == true`；
     - 验证 `resolveRestoreNotebookId` 在原笔记本存在时保留、原笔记本已删除时回落至 `local_inbox`；
     - 验证 `renameTagInList` 与 `removeTagFromList` 的大小写无关精确匹配、去重规范化及未命中返回 `null`；
     - 验证本地 `scope` 永不与任意 `http://` / `https://` 云端 `scope` 碰撞。
2. **全量构建与静态约束验证**：
   - 运行 `./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease`，确认全部单测 0 失败、Debug 与 Release APK 均构建成功；
   - 核对 `git status --short third_party/edgeever` 为空；
   - 核对 `AppDatabase` 版本仍为 `2`、`app/build.gradle.kts` 无新增依赖。
