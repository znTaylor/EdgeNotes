# 编辑器体验升级设计规范（定位编辑、实时字数、选区询问 AI）

- **日期**：2026-11-28
- **项目**：EdgeNotes Android 客户端（`com.nullptr.evernotes`）
- **范围**：子项目 A（#1 点击编辑留在原位与精准落点、#3 实时字数统计、#4 选区弹出「询问 AI」局部润色与替换；#2 本地模式作为独立子项目 B 后续推进）
- **状态**：待评审

---

## 1. 背景、目标与约束

### 1.1 问题与目标

基于真机使用反馈，笔记详情页及编辑器当前存在三项核心体验问题（本规范覆盖子项目 A）：

1. **点击编辑跳转到文末（#1）**：
   - 在富文本阅读态滚动浏览长文或双击正文某段进入编辑时，[NoteScreen.kt](../../../app/src/main/java/com/nullptr/evernotes/ui/note/NoteScreen.kt) 无条件执行 `view.focusEnd()`，且上游 TipTap 的 `configure()` 在切换模式后会在 `requestAnimationFrame` 中触发 `editor.commands.focus("end")`，把页面与光标强行拽到文章末尾。
   - 在大纲阅读态浏览长树时，点击顶部「编辑」或双击正文都会通过 `focusFirstEditableOutlineNode()` 落到当前树的第一行，无法停留在双击的节点或当前屏幕位置。
   - **目标**：点击/双击编辑后保持原有阅读滚动位置，并把光标精确落到双击/点击处的文字上；若直接点击顶栏「编辑」，则停留在当前可视区域正文首行；仅空笔记首次新建时定位开头并唤起输入法。
2. **缺少字数统计显示（#3）**：
   - 目前详情页仅展示更新时间与只读原因，缺少正文字数统计。
   - **目标**：在笔记详情页常驻显示正文实时字数（中文等 CJK 按单字计、英文/数字按单词计，自动剔除 Markdown 语法符号），阅读态与编辑态零额外高度损耗且不卡顿。
3. **选中部分文本后缺少直接唤起 AI 局部润色的入口（#4）**：
   - 虽然 [NoteEditorView.kt](../../../app/src/main/java/com/nullptr/evernotes/editor/NoteEditorView.kt) 和 [AiAssistantSheet.kt](../../../app/src/main/java/com/nullptr/evernotes/ui/note/AiAssistantSheet.kt) 底层已有 `captureSelection` 与 `applySelectionDraft` 通道，但缺少选中文字后的可视化触发入口，且富文本阅读态与大纲模式尚未接通选区捕获与原地局部替换。
   - **目标**：选中非空文本时，提供「页内悬浮胶囊按钮 + Android 系统选区菜单（ActionMode）」双入口唤起「询问 AI」，默认仅将选中片段发送给 AI 处理并支持安全原地替换选中文本与一键撤销，严禁在选区失效时误覆盖整篇正文。

### 1.2 约束与边界

- **严禁修改** `third_party/edgeever` 上游子模块（通过 [NoteEditorView.kt](../../../app/src/main/java/com/nullptr/evernotes/editor/NoteEditorView.kt) `<head>` 运行时桥接扩展能力）。
- **不升级** Room `AppDatabase` 版本号（保持 v2），不新增第三方 Gradle 依赖。
- **遵循只读保护**：触发 `readOnlyReason`（回收站或结构化不可编辑文档）时不触发写库，也不展示会触发改写的编辑态操作。
- **零无意写库**：仅切入编辑态、保持滚动位置或查看字数统计时，若正文未产生实质改动，不产生多余的 `saveLocal` 或 Outbox 同步任务。

---

## 2. 模块 1：点击编辑保持原位与精准落点（#1）

### 2.1 富文本模式（`NoteEditorView.kt` + `NoteScreen.kt`）

1. **移除无条件跳文末**：
   - 移除 [NoteScreen.kt](../../../app/src/main/java/com/nullptr/evernotes/ui/note/NoteScreen.kt) 中进入编辑态后无条件调用的 `view.focusEnd()`。
2. **运行时记录点击坐标与滚动锚点（`SHIM`）**：
   - 在 [NoteEditorView.kt](../../../app/src/main/java/com/nullptr/evernotes/editor/NoteEditorView.kt) 注入的 `<head>` `SHIM` 中，对 `document` 添加 capture 阶段 `pointerup` 与 `dblclick` 监听：
     - 目标位于 `#editor` 内，且排除交互元素（`a, button, img, input, textarea, select, .edgeever-image-node, #toolbar`）。
     - 记录 `window.__edgenotesAnchor = { x: event.clientX, y: event.clientY, scrollTop: editorEl.scrollTop, ts: Date.now() }`。
3. **原子切入编辑态并精确恢复滚动与光标**：
   - 新增组合调用 `enterEditorPreservingPosition(decision, dark, placeholder, isNewEmptyNote)`（或将 `configure` + `setContent` + 位置恢复封进单一 JS 事务）：
     1. 在调用 `EdgeEverEditor.configure(...)` 与 `setContent(...)` **之前**，读取并锁存 `prevScrollTop = editorEl.scrollTop`。
     2. 执行 `configure({ mode: "editor", ... })` 与 `setMarkdown` / `setDocumentFromJSON`。
     3. 若为全新空白笔记（`isNewEmptyNote == true`），不恢复历史滚动，直接将光标置于文档开头（offset 0）并执行 `proseMirrorEl.focus({ preventScroll: true })` 唤起键盘。
     4. 若为已有内容进入编辑态，**连续套用两帧 `requestAnimationFrame`**（确保在 TipTap `configure()` 自身发出的单帧 `requestAnimationFrame(() => editor.commands.focus("end"))` **之后**执行）：
        - 第一步恢复滚动偏移：`editorEl.scrollTop = prevScrollTop`。
        - 第二步计算落点坐标：若存在新鲜的点击锚点（`Date.now() - anchor.ts <= 5000` 且 `Math.abs(anchor.scrollTop - prevScrollTop) < 80`），优先使用 `(anchor.x, anchor.y)`；否则（例如滚动后直接点顶栏「编辑」），从 `#editor` 当前视口矩形左上区域开始，沿 `x = rect.left + 24`、纵坐标序列 `[rect.top + 36, rect.top + 72, rect.top + 120, rect.top + rect.height * 0.35]` 探测当前可视区内的有效正文文本节点。
        - 第三步通过 `document.caretRangeFromPoint(tx, ty)` 生成 `Range`，仅当落在 `.ProseMirror` 文本/块内部时，清空并应用 `window.getSelection()`，再调用 `proseMirrorEl.focus({ preventScroll: true })`，并再次校准 `editorEl.scrollTop = prevScrollTop`，彻底阻止浏览器自动把页面滚回文末。
        - 使用后清空消费过的点击锚点，避免后续刷新误复用。

### 2.2 大纲模式（`OutlinerEditorView.kt` + `NoteViewModel.kt` + `NoteScreen.kt`）

1. **双击具体行 / 钻取页标题直达编辑**：
   - 为 [OutlinerEditorView.kt](../../../app/src/main/java/com/nullptr/evernotes/outliner/OutlinerEditorView.kt) 增加回调 `onDoubleTapNode: (String) -> Unit`（在 `readOnly == true` 时挂在 `OutlineRow` 与 `ZoomedRootHeader` 上）。
   - 双击某一行（或当前钻取页大标题）时，调用 `vm.startEditing(preferredOutlineNodeId = node.id)`，直接聚焦该节点并打开软键盘；若点击在树列表外部空白处，则走统一视口兜底。
2. **顶栏「编辑」按钮保持当前可视位置**：
   - 在 `OutlinerEditorView` 内通过 `snapshotFlow { listState.firstVisibleItemIndex }` 持续计算当前视口首个可见且非 `rawBlock` 的节点 ID，并通过 `onFirstVisibleEditableNodeChanged: (String?) -> Unit` 同步给页面。
   - 点击顶栏「编辑」时，[NoteViewModel.kt](../../../app/src/main/java/com/nullptr/evernotes/ui/note/NoteViewModel.kt) 的 `startEditing(preferredOutlineNodeId: String? = null)` 与 `focusFirstEditableOutlineNode(preferredNodeId)` 优先级如下：
     1. 传入且在当前可见范围内可编辑的 `preferredNodeId`（双击指定行 / 当前视口首行）；
     2. 已有且仍在可见范围或处于当前 `zoomedRootId` 的焦点节点；
     3. 兜底取 `visibleItems.firstOrNull { it.node.rawBlock == null }` 或空叶子钻取状态下的 `zoomedRootNode`。
   - 切回编辑态触发聚焦后，优先保持当前视口滚动位置不跳回文档顶端。

---

## 3. 模块 2：实时字数显示（#3）

### 3.1 纯 Kotlin 字数统计算法（新增 `editor/NoteWordCount.kt`）

新增纯 Kotlin 工具类 `app/src/main/java/com/nullptr/evernotes/editor/NoteWordCount.kt`，零 Android/Compose 依赖，便于完备单测：

1. **`countMarkdown(markdown: String): Int`（仅统计正文，不含笔记标题）**：
   - **去噪预处理**：
     - 剔除 HTML 注释 `<!-- ... -->` 与内联 HTML 标签 `<[^>]+>`；
     - 去掉围栏代码块起止标记行（` ``` ` / `~~~` 及其语言声明），保留代码内容参与统计；
     - 将图片 `![alt](url)` 视为纯占位资源移除；将链接 `[label](url)` 还原为可见的 `label`；
     - 剥离行首块级语法（`#{1,6}` 标题、`>` 引用、`[-*+]` 或 `\d+\.` 列表及 `[ ]`/`[x]` 待办前缀、分隔线 `---`/`***`/`___`）；
     - 剥离行内装饰标记（`*`、`_`、`~`、`` ` ``、`==`）。
   - **统计口径**：
     - 每个 CJK 字符（汉字、日文假名、韩文音节、CJK 扩展区）计为 **1 字**；
     - 每个连续拉丁字母/数字词段（`[A-Za-z0-9]+(?:['’_-][A-Za-z0-9]+)*`，如 `EdgeNotes`、`v2.0`、`it's`、`e-commerce`）计为 **1 词（字）**；
     - 空白符与中英文标点不计入。
2. **`countOutline(doc: OutlineDocument): Int`**：
   - 递归遍历整棵 `OutlineDocument.roots`（包含折叠隐藏的子树，保证折叠/展开不改变全文总字数）；
   - 对每个节点累加 `countMarkdown(node.text)`、`countMarkdown(node.note)`（若有备注）以及 `node.rawBlock?.let(::countMarkdown)`，避免编辑态高频输入时每次重复序列化全篇 Markdown。
3. **`formatWordCount(count: Int): String`**：
   - 使用标准千分位分组格式化输出：`1,234 字`（0 时输出 `0 字`）。

### 3.2 UI 展示与性能控制（`NoteScreen.kt` + `NoteViewModel.kt`）

1. **阅读态展示**：
   - 复用现有标题下方的元信息单行，拼接为 `更新于 3 分钟前 · 1,234 字`（当存在 `readOnlyReason` 时继续以 ` · ` 追加在末尾）。
2. **编辑态展示**：
   - 与 `NoteMetadataChips` 共用同一行：左侧笔记本/标签横向滚动区域使用 `Modifier.weight(1f)`，右侧固定展示紧凑等宽数字样式的 `1,234 字` 标签，**不增加任何垂直高度**。
3. **实时刷新策略**：
   - **大纲 / 导图模式**：由 `outlineState.doc` 派生计算 `countOutline(outlineState.doc)`，输入即时刷新，仅统计树节点文本，零序列化开销。
   - **富文本模式**：在 `NoteViewModel` 维护 `liveWordCount: Int` 状态——笔记首次加载、保存完成或切换模式时直接更新；编辑输入触发 `onEditorChange` 时使用 150ms 轻量防抖在协程内计算更新，输入流畅不掉帧。

---

## 4. 模块 3：选区弹出「询问 AI」与局部润色替换（#4）

### 4.1 双入口交互设计

1. **应用内悬浮胶囊按钮（`✨ 询问 AI · N 字`）**：
   - 当存在非空文本选区、笔记未在回收站且存在有效 `currentSession` 时，在笔记编辑容器内部通过 `AnimatedVisibility` 悬浮展示紧凑胶囊按钮（包含图标 + `询问 AI · N 字`）：
     - **富文本编辑态 / 大纲编辑态**：贴近底部容器上方（位于 `OutlinerToolbar` 或 WebView 工具栏之上 10dp），避免遮挡当前选中文字。
     - **富文本阅读态**：悬浮于底部居中偏下（带安全底部边距），点击一步直达 AI 助手，不依赖系统菜单折叠项。
2. **Android 原生系统选区菜单（ActionMode）**：
   - 在 [NoteEditorView.kt](../../../app/src/main/java/com/nullptr/evernotes/editor/NoteEditorView.kt) 中同时覆写 `startActionMode(callback: ActionMode.Callback)` 与 `startActionMode(callback: ActionMode.Callback, type: Int)`：
     - 使用动态代理或分类型包装器（对 API 23+ 保留 `ActionMode.Callback2` 以完整转发 `onGetContentRect`，防止浮动菜单位置偏移）；
     - 在 `onCreateActionMode` / `onPrepareActionMode` 中于 `Menu.FIRST` 位置注入互斥的「询问 AI」菜单项（ID 固定为 `MENU_ID_ASK_AI`）；
     - 用户点击「询问 AI」后，调用 `onAskAiFromSelection` 回调触发与悬浮胶囊完全一致的选区捕获与 AI 弹窗流程，并调用 `mode.finish()` 收起系统菜单。

### 4.2 选区实时感知与捕获协议

1. **富文本 WebView 选区感知（`NoteEditorView.kt`）**：
   - `SHIM` 中监听 `document` 的 `selectionchange` 事件（80ms 防抖）：读取当前选区落在 `.ProseMirror` 内的纯文本（排除仅空白或非 `.ProseMirror` 区域的选区），向 Native 回传 `{ type: "selectionState", hasSelection: boolean, charCount: number }`；滚动或空选区时通知清除状态。
   - 升级 `NoteEditorView.captureSelection()` 使其**同时兼容编辑态与阅读态**：
     - 首先调用上游 `window.EdgeEverEditor.captureSelection()`（可精确记录 TipTap `{ from, to, isInline, documentFingerprint }`）。
     - 若在**阅读态**下拉动系统选区时上游返回 `null`（例如 DOM 选中跨节点但 PM Selection 未更新），`SHIM` 自动读取位于 `.ProseMirror` 内的 `window.getSelection().toString()` 作为兜底选区对象：`AiEditorSelection(from = -1, to = -1, markdown = domText, text = domText)`。
2. **大纲模式选区感知（`OutlineController.kt` + `OutlinerEditorView.kt`）**：
   - `OutlineController` 新增：
     ```kotlin
     data class OutlineTextSelection(
         val nodeId: String,
         val start: Int,
         val end: Int,
         val text: String,
     )

     fun currentTextSelection(): OutlineTextSelection?
     ```
   - 当 `state.focusedNodeId` 对应节点存在、非 `rawBlock`，且 `minOf(selectionStart, selectionEnd) < maxOf(selectionStart, selectionEnd)`、切片内容 `isNotBlank()` 时，返回非空 `OutlineTextSelection`；否则返回 `null`。
   - 为避免软键盘焦点转移瞬间丢失选中高亮区间，`NoteScreen` 在点击「询问 AI」时优先使用此刻捕获并冻结在状态中的 `OutlineTextSelection`。

### 4.3 `AiAssistantSheet` 默认局部模式与局部替换安全闭环

1. **打开即聚焦选中片段**：
   - 通过悬浮胶囊或 `ActionMode` 打开 [AiAssistantSheet.kt](../../../app/src/main/java/com/nullptr/evernotes/ui/note/AiAssistantSheet.kt) 时，传入非空 `AiEditorSelection`：
     - `useSelection` 默认置为 `true`，顶栏芯片清晰展示「选中 N 字」（用户仍可按需手动切换为「整篇笔记」）；
     - 所有快捷操作（润色、精简、扩写、译为某语、改语气、自定义提问与技能）均仅将选中文本发送给模型，Diff 对比视图也只对比选中片段与 AI 草稿。
2. **四种形态的局部回写路径**：
   - **富文本编辑态（`editing && RichText && from >= 0`）**：沿用并保留现有 `editorView.applySelectionDraft(cleanDraft, append)` -> 获取最新 `snapshot` -> `save()` -> 弹出含「撤销」的 `NoteNotice`。
   - **富文本阅读态 — TipTap 选区有效（`!editing && RichText && from >= 0`）**：
     - 在 `NoteEditorView` 新增 `applySelectionDraftFromViewer(markdown, append, dark)`：
       1. 原地记住当前 `scrollTop`，**不重新调用 `setContent`**（否则会销毁 `pendingAiSelection` 指纹），仅将 TipTap `setEditable(true, false)` 并刷新样式类；
       2. 直接执行 `EdgeEverEditor.applySelectionDraft(markdown, mode)` 替换/追加选中区；
       3. 读取一次最新 `{ md, json }` 快照后立刻恢复阅读态 (`setEditable(false, false)` + `viewer-mode` 类 + `editorEl.scrollTop = prevScrollTop`)，全程保持阅读态且页面不跳动；
       4. 将新 `{ md, json }` 写入 `NoteViewModel` 并记录 `AiUndoSnapshot(prevMd, prevJson)`，支持一键撤销。
   - **富文本阅读态 — 纯 DOM 兜底选区（`RichText && from < 0`）**：
     - 在纯 Kotlin 辅助工具（如 `SelectionMarkdownReplacer`）中实现 `replaceUniqueSelectionInMarkdown(fullMarkdown: String, selectedText: String, replacement: String, append: Boolean): String?`：
       - 仅当 `selectedText` 在 `fullMarkdown` 中**唯一出现且仅匹配 1 次**时，精确替换/追加这一处并返回新 Markdown；
       - 若匹配 `0` 次或 `>= 2` 次（例如选区包含格式边界或正文多处出现相同短语），返回 `null` 并提示“选区包含复杂格式或多处重复文本，请先进入编辑态再选中替换”。
   - **大纲编辑态（`Outliner`）**：
     - 在 `OutlineController` 新增 `replaceSelection(nodeId: String, start: Int, end: Int, replacement: String, append: Boolean): Boolean`：
       - 校验节点存在、`rawBlock == null`、且规范化后的 `[safeStart, safeEnd)` 合法；
       - 将多行 AI 草稿中的换行符 `\r\n` / `\n` 规范折叠为单个空格（保证单节点合法 Markdown 行内语义不被意外拆行），按 `append` 规则生成节点新文本并更新光标至新片段末尾；
       - 推入结构化撤销栈、设置 `dirty = true`，触发 `onOutlinerMutated()` 落库保存；撤销按钮可调用 `outlineController.undo()` 恢复。
3. **最高安全守则（绝不误覆盖全文）**：
   - 在 [NoteViewModel.kt](../../../app/src/main/java/com/nullptr/evernotes/ui/note/NoteViewModel.kt) 的 `applyAiDraft(..., selectionMode = true, ...)` 中建立硬性守卫：只要 `selectionMode == true`，所有分支若无法完成精确局部替换或局部追加，**必须中止并提示错误，绝对不允许降级穿透到整篇 `AiApplyMode.Replace`（覆写整篇 `noteMarkdown`）**。

---

## 5. 测试与验证计划

1. **纯 Kotlin 单元测试**：
   - `NoteWordCountTest`：验证中文/英文/数字混排、Markdown 标题/列表/代码块/加粗/高亮/链接/图片语法剥离、仅统计正文不含标题、大纲折叠节点仍计入全文字数、`formatWordCount` 千分位格式。
   - `OutlineControllerTest`：扩展验证 `currentTextSelection()` 边界、`replaceSelection`（原地替换、选中末尾追加、多行换行折叠、撤销恢复、`rawBlock` 拒绝）、以及 `focusFirstEditableOutlineNode` 视口优先与空钻取叶子兜底逻辑。
   - `SelectionReplaceTest`（或对应 ViewModel/Helper 单测）：验证 `replaceUniqueSelectionInMarkdown` 唯一匹配成功、重复出现拒绝、未命中拒绝，以及 `selectionMode == true` 选区失效时**绝不覆盖全文**的安全守卫。
2. **工程构建与真机闭环验证**：
   - 执行 `./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease` 确保全部单测通过且 Debug/Release 构建零报错；
   - 验证 `git status --short third_party/edgeever` 为空；
   - 安装 `app-release.apk` 到真机 `<device-serial>` 并验证冷启动无崩溃与真实交互（长文居中点击/双击编辑不跳文末、实时字数随输入变化、阅读态与编辑态/大纲选区弹出「询问 AI」并局部润色替换）。
