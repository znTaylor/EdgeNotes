# 幕布式大纲编辑器与交互式思维导图设计规范

- **日期**：2026-11-27
- **项目**：EdgeNotes Android 客户端（`com.nullptr.evernotes`）
- **状态**：待评审

---

## 1. 背景与目标

EdgeNotes 现有笔记编辑器基于 WebView 托管的 TipTap 富文本包（`NoteEditorView`），适合长文阅读、图文混排与格式化文档，但在移动端做“想法拆解、树形笔记、快速调序、大脑整理、多层级大纲聚焦”时不如幕布式大纲轻快。

本设计为 EdgeNotes 增加一套**纯原生 Jetpack Compose 幕布式大纲编辑器**与**原生 Compose Canvas 交互式思维导图**，并与现有富文本编辑器无缝协同：

1. **三视图自由切换**：同一篇笔记可在「富文本 / 大纲 / 导图」间随时切换；「设置」新增新建笔记默认模式（富文本 / 幕布大纲）。
2. **标准 Markdown 存储与完全兼容**：底层统一以 CommonMark / GFM 标准 Markdown 读写同步，不改变服务端 API、不改动 `third_party/edgeever` 上游子模块、不升级 Room 数据库 Schema，确保在 EdgeEver 网页端、iOS 端及本地离线 Outbox 同步体系下 100% 互通。
3. **幕布核心体验完整闭环**：回车拆分/新建/空行跳出、退格合并、缩进/反缩进、上移/下移/长按拖拽调序、圆点聚焦子树与面包屑返回、节点折叠/展开、待办完成态、小字备注、加粗/高亮/H1–H3 标题、80 步撤销重做、实时水平双模式思维导图与高清 PNG 导出。

### 约束与边界

- **禁止改动** `third_party/edgeever` 子模块。
- **不升级** Room `AppDatabase` 版本号（保持 v2），也不增加额外第三方 Gradle 依赖。
- **结构化文档保护**：若笔记触发 `EditorContentSource.blocksRichTextEdit(markdown)`（海报、信息图、多维表格、可视化图表）或处于回收站（`isDeleted`），大纲/导图编辑器同样遵守 `readOnlyReason`，不允许改写内容。
- **零无意写库**：仅从富文本切入「大纲」或「导图」进行阅读、缩放、折叠/展开或聚焦浏览时，绝不触发 `saveLocal` 或污染原 `contentJson`。

---

## 2. 模块划分与包结构

所有大纲树模型、Markdown 双向编解码、状态控制器、编辑器 UI 与思维导图组件统一收敛到新包 `com.nullptr.evernotes.outliner` 下，做到状态引擎纯 Kotlin 无 Android UI 依赖（便于完整单元测试），界面层声明式消费状态：

| 文件 | 职责 |
| --- | --- |
| `outliner/OutlineModel.kt` | 不可变树节点 `OutlineNode`、`OutlineDocument`、`OutlineTaskState` 与展平可见行 `VisibleOutlineItem` |
| `outliner/OutlineMarkdownCodec.kt` | 标准 Markdown ↔ `OutlineDocument` 双向解析与序列化器，含复杂块 `rawBlock` 无损保护 |
| `outliner/OutlineController.kt` | 纯 Kotlin 大纲交互状态机（回车、退格、缩进、移动、拖拽重排、折叠、聚焦、搜索、80 步 Undo/Redo） |
| `outliner/OutlineInlineFormatter.kt` | 行内样式渲染器：浏览态隐藏标记的 `AnnotatedString` + 编辑态光标严格对齐的 `VisualTransformation` |
| `outliner/OutlinerEditorView.kt` | Compose 原生大纲视图（面包屑、层级引导线、圆点/复选框、小字备注、拖拽重排、吸附键盘底部工具栏） |
| `outliner/MindMapLayout.kt` | 纯 Kotlin 水平树形布局引擎（向右展开 / 左右双向平衡），零重叠包围盒与三次贝塞尔连线计算 |
| `outliner/MindMapView.kt` | Compose `Canvas` 交互式思维导图画布（双指缩放、平移、节点点击操作条、布局与展开控制胶囊） |
| `outliner/MindMapExporter.kt` | 离屏 Android `Canvas` / `Bitmap` 高清导图渲染与 `FileProvider` 系统分享导出 |

---

## 3. 数据模型与标准 Markdown 双向编解码

### 3.1 树节点模型（`OutlineModel.kt`）

```kotlin
enum class OutlineTaskState { None, Unchecked, Checked }

data class OutlineNode(
    val id: String,
    val text: String = "",
    val note: String = "",
    val headingLevel: Int = 0, // 0 = 正文节点, 1..3 = H1..H3
    val taskState: OutlineTaskState = OutlineTaskState.None,
    val collapsed: Boolean = false,
    val rawBlock: String? = null, // 非空时代表保留原始复杂 Markdown 块（代码块/表格/独立图片附件）
    val children: List<OutlineNode> = emptyList(),
)

data class OutlineDocument(
    val roots: List<OutlineNode>,
)

data class VisibleOutlineItem(
    val node: OutlineNode,
    val depth: Int,               // 相对当前聚焦根的显示深度 (0 开始)
    val parentId: String?,        // null 表示当前聚焦根的直接子节点
    val indexInParent: Int,
    val siblingCount: Int,
    val hasChildren: Boolean,
    val matchedSearch: Boolean = false,
)
```

- 每个节点拥有稳定随机 `id`（`UUID.randomUUID().toString()`），保障 Compose `LazyColumn` 的项稳定性、焦点追踪与折叠/聚焦状态不随编辑丢失。
- **空白文档规范**：当笔记正文为空白字符串时，内存中的大纲树自动初始化 1 个空根节点供直接输入（但 `dirty == false`，未输入任何有效操作前不触发数据库写入）。

### 3.2 Markdown 序列化与解析映射（`OutlineMarkdownCodec.kt`）

为保证在多端网页版 TipTap 编辑器与大纲之间任意树结构无损还原，序列化遵循以下标准语法：

| 幕布节点属性 | 序列化格式（2 空格一级） | 解析兼容规则 |
| --- | --- | --- |
| 普通节点 | `- 文本内容` | 支持 `- ` / `* ` / `+ ` 与有序列表 `1. `，自动按实际缩进宽度（2 或 4 空格/Tab）推算深度 |
| 未完成/已完成待办 | `- [ ] 任务` / `- [x] 任务` | 兼容 `[x]` / `[X]`；同时保留紧随其后的行内样式与备注 |
| H1–H3 标题节点 | `- # 标题` / `- ## 标题` / `- ### 标题` | 既支持列表嵌套 `- # 标题`，也兼容富文本顶层 `# ` / `## ` / `### ` 标题，自动将后续同级以下内容收拢为其子节点 |
| 节点小字备注 | 紧随列表项之后、`indent + 2` 空格前缀的引用行：<br>`  > 备注第一行`<br>`  > 备注第二行` | 多个连续 `>` 行合并为 `note`（以 `\n` 分隔），在网页端渲染为缩进引用灰字，标准 CommonMark 兼容 |
| 行内格式 | `**加粗**`、`==高亮==`、`~~删除线~~`、`` `代码` `` | 原生内联解析与渲染，不额外转义正常标点 |
| 复杂块保护 (`rawBlock`) | 原样独立块保留输出（前后端空行隔离） | 解析遇到围栏代码块（```` ``` ```` / `~~~`）、Markdown 表格（连续 `\|...\|` 行）、数学块（`$$...$$`）或独立图片/附件链接行（`![alt](url)`、`[📎 name](url)`）时，封装为 `rawBlock != null` 的只读节点，在当前层级下以卡片展示，切回富文本保留原样 |

### 3.3 文档保护与兼容策略

- **解析已有富文本**：若笔记是普通段落混排文字（无列表、无标题），每个非空段落自动按顶层大纲节点展示，方便立即开始缩进或转为思维导图。
- **仅看勿写原则**：切入大纲或导图但未触发任何内容变更时，`OutlineController.dirty` 保持 `false`；仅有 `collapsed`（本地 UI 折叠状态）切换且未修改文本/结构时，**不触发** `saveLocal`。

---

## 4. 幕布式交互、手势与状态控制器

### 4.1 状态机与核心操作（`OutlineController.kt`）

状态对象为不可变快照，方便任意操作原子更新与回退：

- **内部状态**：`doc: OutlineDocument`、`focusedNodeId: String?`、`focusedSelection: TextRange`、`zoomedRootId: String?`、`undoStack`、`redoStack`（最大保留 **80** 步）、`dirty: Boolean`。
- **撤销/重做分层入栈**：
  - 结构性操作（回车建行、退格合并、缩进/反缩进、上移/下移、拖拽落位、待办切换、标题切换、删除、加粗/高亮包裹）：立即把操作前的 `(doc, focusedNodeId, zoomedRootId)` 压入 `undoStack` 并清空 `redoStack`。
  - 连续打字/改备注：按 **600ms** 停顿合并为单次编辑快照，避免撤销时逐字回退。

- **键盘与大纲手势规则**：
  1. **回车 `enterAt(nodeId, cursor)`**（拦截软键盘 Done/Next 或换行符输入 `\n` 触发）：
     - 若处于已缩进的**空叶子节点**（`text.isEmpty()` 且有父节点且 `children.isEmpty()`）：执行 `outdent(nodeId)`，方便连续两次回车快速退回上一级；
     - 若光标在行尾（`cursor == text.length`）且当前节点**已展开并拥有子节点**：在其 `children` 头部插入新的第 1 个子节点并聚焦；
     - 其余情况（行中拆分或叶子/折叠节点行尾）：拆出光标后半部分文字生成下一个同级兄弟节点并聚焦新节点开头（若原节点是待办，新建兄弟自动继承 `Unchecked` 状态，方便连续录入待办）。
  2. **行首退格 `backspaceAtStart(nodeId)`**（删除空节点或合并行触发）：
     - 若当前节点 `text.isEmpty()`：有缩进先反缩进；若已在顶层且不是唯一根节点、且无子节点，则删除自身并聚焦前一个可见节点末尾；若为全篇唯一节点则保持不动（确保始终保留至少 1 个节点）；
     - 若当前节点非空且存在前一个可编辑可见节点（非 `rawBlock`）：将当前节点 `text` 拼接到前一个节点末尾，并将当前节点的 `children` 安全提升并接入前一个节点的后续同级位置（若前一个节点已展开且有子节点则接入其子节点末尾），绝不丢失子节点内容。
  3. **缩进 / 反缩进 (`indent` / `outdent`)**：
     - `indent(nodeId)`：仅当节点在同级中不是第 0 项、且前一个兄弟非 `rawBlock` 时可用；将其追加到前一个兄弟的 `children` 末尾，并自动展开该兄弟（`collapsed = false`）。
     - `outdent(nodeId)`：将有父节点的当前节点（含其全部子树）移动到父节点在祖父节点列表中的下一位，并保持后面的原同级兄弟继续留在父节点下。
  4. **上下移动与拖拽重排 (`moveUp` / `moveDown` / `dragMove`)**：
     - `moveUp` / `moveDown`：在当前同级列表中与前/后兄弟互换位置（携带完整子树）；
     - 长按列表项左侧「拖拽手柄」进入拖动模式，竖直拖动决定目标插入行、水平向右/向左偏移决定相对上一个可见节点的目标深度，界面绘制主题色横线 + 左侧目标深度圆点预演插入位，松手调用 `dragMove` 原子提交并入撤销栈（禁止拖入自身子树）。

### 4.2 原生编辑器 UI（`OutlinerEditorView.kt` & `OutlineInlineFormatter.kt`）

1. **面包屑聚焦栏（Zoom in）**：
   - 点击任意非 `rawBlock` 节点的圆点，即设置 `zoomedRootId = node.id`；
   - 顶部横向可滚动胶囊栏展示路径（`整篇 > 祖先1 > … > 当前聚焦节点`），点击任意祖先跳回对应层级；系统返回键优先逐级 `zoomOut`，在 `整篇` 时才退出编辑。
2. **单行节点结构**：
   - 根据 `depth` 绘制左侧 `20.dp * depth` 缩进与 `1.dp` 垂直引导细线（主题色系低透明描边 `outlineVariant.copy(alpha = 0.45f)`）。
   - 左侧前缀区：有子节点时显示可点击的折叠小三角（`▾` / `▸`）+ 带柔光外环的大纲圆点（点击圆点聚焦子树）；叶子节点显示简洁实心圆点（点击也可聚焦创建子树）；待办节点显示 `18.dp` 圆角复选框。
   - 正文输入：使用 `BasicTextField` 配合 `LocalNoteFontFamily.current`（完整支持霞鹜文楷/系统字体），根据 `headingLevel` 动态设置 `20.sp / 18.sp / 16.5.sp` 加粗或正文 `15.5.sp`；`Checked` 状态渲染半透明灰字+删除线。
   - **行内格式即时高亮不跳光标**：非聚焦节点使用隐藏语法符号的富文本 `AnnotatedString`；聚焦节点使用自定义 1:1 `OffsetMapping` 的 `VisualTransformation`，在输入中文拼音组合态（Composition）时**完全不增删字符位置**，仅将 `**` / `==` / `~~` / `` ` `` 标记渲染为半透明小字并同步对内部文案应用粗体与柔光高亮底色。
   - 小字备注区：位于主文本正下方，灰字 `12.5.sp`；已有备注直接展示并可点击编辑；无备注默认隐藏，通过底部工具栏「备注」按钮展开聚焦，内容清空且失焦后自动折叠隐藏。
   - 保留块卡片（`rawBlock`）：用柔和描边圆角卡展示标记摘要（如「代码块 / 表格 / 图片附件（在富文本模式下编辑）」），支持折叠、移动与删除，不可直接拆分。
3. **键盘上方固定快捷工具栏**：
   - 使用横向可滚动行（`Row` 搭配 `horizontalScroll(rememberScrollState())`）紧贴底部（随 `Column` 的 `imePadding()` 自然浮在软键盘上方），按顺序列出：
     `反缩进`、`缩进`、`上移`、`下移`、`待办`、`备注`、`标题 (正文/H1/H2/H3)`、`加粗`、`高亮`、`聚焦`、`撤销`、`重做`、`收起键盘`。
   - 不可用状态（如首项无法缩进、无可撤销步骤）自动灰化提示。

---

## 5. 交互式思维导图（`MindMapLayout.kt` / `MindMapView.kt` / `MindMapExporter.kt`）

### 5.1 自动布局引擎（`MindMapLayout.kt`）

将当前 `OutlineDocument`（若当前已进入某聚焦子树 `zoomedRootId`，则以该聚焦节点为导图中心根；否则以笔记标题为中心根、顶层节点为一级分支）转换为布局结果 `MindMapScene`：

```kotlin
enum class MindMapDirection { RightOnly, BalancedBothSides }

data class MindMapNodeBox(
    val nodeId: String,
    val title: String,
    val notePreview: String,
    val headingLevel: Int,
    val taskState: OutlineTaskState,
    val isRoot: Boolean,
    val side: Int,            // -1 左侧, 0 中心, 1 右侧
    val branchColorIndex: Int,
    val hasChildren: Boolean,
    val collapsed: Boolean,
    val hiddenDescendantCount: Int,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
)

data class MindMapEdge(
    val fromId: String,
    val toId: String,
    val branchColorIndex: Int,
    val side: Int,
)

data class MindMapScene(
    val rootBox: MindMapNodeBox,
    val nodes: List<MindMapNodeBox>,
    val edges: List<MindMapEdge>,
    val boundsWidth: Float,
    val boundsHeight: Float,
)
```

- **自底向上子树高度布局**：
  - 文本测量通过回调传入（布局测试用纯 Kotlin 估算，UI/导出用 `TextMeasurer` 或 Android `StaticLayout` 真实测宽高），单节点最大宽度限制在 `220.dp` 自动换行。
  - 每个叶子节点占用 `nodeHeight + verticalGap`；父节点总子树高度取 `max(nodeHeight, sum(childSubtreeHeight))`，父节点垂直居中对齐全部子节点，保证任何分支无论多层深均**严格零重叠**。
  - **`BalancedBothSides`（双侧平衡）模式**：将中心根的一级子节点按估算子树总高度贪心分配到右侧和左侧两组，各自沿右侧（`+X`）和左侧（`-X`）递归布局，最终平移全图坐标使中心根落在画布合理正中。
  - 折叠分支在节点卡片尾端显示 `+N` 折叠角标胶囊（统计被折叠的所有后代节点数量）。
- **分支色板**：基于当前 `MaterialTheme.colorScheme` 派生 6 组在浅色和深色主题下都清晰高对比的枝干色（如主题 `primary`、青碧、琥珀、靛紫、珊瑚、苔绿），同一一级子树共享主枝色调，连线使用横向平滑三次贝塞尔曲线（`cubicTo`）。

### 5.2 画布交互与高清 PNG 导出（`MindMapView.kt` & `MindMapExporter.kt`）

- **手势浏览**：基于 `pointerInput { detectTransformGestures }` 支持双指平滑缩放（`0.35f..2.5f`）与单指拖拽平移，支持双击或点击节点命中检测（将屏幕坐标逆变换回画布逻辑坐标判断落在哪个 `MindMapNodeBox` 内）。
- **底部悬浮控制胶囊**：
  - 「适配居中」（重置缩放并居中显示全图）
  - 「向右 / 双侧」布局一键切换
  - 「展开 / 收起至一级」快速总览开关
  - 「导出 PNG」按钮
- **点选节点轻操作浮条**：轻点导图中任意非中心节点后高亮其边框，底部弹出紧凑浮条支持：
  1. 「编辑节点」：弹出 `ModernTextField` 对话框修改该节点文案、备注或待办状态（实时重排刷新导图并触发保存）；
  2. 「加子节点」：直接为当前节点新增子节点并打开快捷输入；
  3. 「折叠 / 展开」：切换该分支收起或展开状态；
  4. 「跳到大纲」：切回 `Outliner` 模式并自动聚焦滚到该节点。
- **高清 PNG 导出（`MindMapExporter.kt`）**：
  - 根据 `MindMapScene` 真实包围盒尺寸按高分辨率（如 2x 倍率，超大导图按长边上限 `4096px` 自动等比缩放以防止 OOM）创建离屏 `Bitmap` 与 Android `Canvas`，绘制当前主题背景色、全部三次贝塞尔连线与节点圆角卡片；
  - 写入应用缓存目录后，通过 `FileProvider`（`${applicationId}.fileprovider`）配合 `Intent.ACTION_SEND` 唤起系统分享面板，完整输出屏幕之外的全量节点。

---

## 6. 与现有工程组件的集成

### 6.1 `UiPreferences.kt` 与 `SettingsScreen.kt`

- 在 `UiPreferences` 中新增：
  ```kotlin
  enum class DefaultEditorMode(val id: String, val label: String) {
      RichText("richtext", "富文本"),
      Outliner("outliner", "幕布大纲"),
      ;
      companion object {
          fun fromId(id: String?): DefaultEditorMode =
              entries.firstOrNull { it.id == id } ?: RichText
      }
  }
  ```
  提供 `defaultEditorMode: StateFlow<DefaultEditorMode>` 与 `setDefaultEditorMode(mode: DefaultEditorMode)`，持久化键名 `"default_editor_mode"`。
- 在 `SettingsScreen` 的外观与图片设置之间新增「编辑器」`ModernGroupedSection`，包含「新建笔记默认模式」的 `SingleChoiceSegmentedButtonRow`（「富文本」/「幕布大纲」）及简要说明。

### 6.2 `NoteViewModel.kt`

新增三态视图模式：
```kotlin
enum class NoteViewMode(val label: String) {
    RichText("富文本"),
    Outliner("大纲"),
    MindMap("导图"),
}
```
- **初始化规则**：
  - 在 `onMemoLoaded(first = true)` 时，仅当 `wantsEditing == true`（即新建笔记进入编辑，或从 `NoteRoute(edit = true)` 打开）且 `readOnlyReason == null` 且 `container.uiPreferences.defaultEditorMode.value == DefaultEditorMode.Outliner` 时，自动进入 `NoteViewMode.Outliner` 并开启编辑态（`editing = true`）；其余打开已存笔记保持 `NoteViewMode.RichText` 查看态，直到用户手动点击模式切换胶囊。
  - 若笔记触发 `readOnlyReason`（回收站或 `EditorContentSource.blocksRichTextEdit` 标记文档），切入大纲/导图仅允许只读预览与折叠/缩放浏览，完全禁止编辑与落盘。
- **切换状态流转（`switchViewMode(target, richSnapshot)`）**：
  - `RichText -> Outliner / MindMap`：若当前正在编辑富文本，先取 `richSnapshot()`，若有实质改动先落盘同步 `savedMarkdown` / `savedJson`，再取当前有效 Markdown 调用 `OutlineMarkdownCodec.parse(...)` 初始化/刷新 `OutlineController`；若仅做浏览/导图展示，不设 `bodyDirty`，也不重推 WebView；在大纲模式下如 `editing == true` 且非只读则直接进入可编辑状态。
  - `Outliner / MindMap -> RichText`：先检查 `outlineController.dirty`；若有改动，序列化最新 Markdown，更新 `savedMarkdown`、`pendingMarkdown` 并调用 `saveLocal(..., contentJson = null)`（以更新正文覆盖旧 TipTap JSON，确保富文本视图立刻呈现最新大纲），随后调用 `pushViewer` 或 `startEditing` 重新载入 WebView；若无改动，直接切回，零多余写盘与零 WebView 重刷。
- **自动保存与生命周期**：
  - 每次 `OutlineController` 触发内容变更（`dirty == true`）时递增状态版本号并启动防抖 `scheduleSave()`（800ms）；
  - `save()` / `onLeave()` / `saveInBackground()` 在 `viewMode != RichText` 时直接从 `outlineController` 取序列化 Markdown 落盘（无需等待 WebView `snapshot`）；
  - AI 助手草稿应用（追加 / 替换 / 撤销）与语音速记写入正文完成后，若当前处于 `Outliner` 或 `MindMap`，`applyExternalDocMutation` 会重新解析最新 Markdown 刷新 `OutlineController`；在非 `RichText` 模式调用 `currentMarkdownForAi()` 时，若 `outlineController.dirty == true` 返回实时序列化的大纲 Markdown，否则直接返回原始正文以避免格式微调。

### 6.3 `NoteScreen.kt`

- **模式切换胶囊**：在笔记标题栏与正文之间（非 `missing` 且 `memo != null` 时）放置紧凑胶囊 `SingleChoiceSegmentedButtonRow`：**富文本 | 大纲 | 导图**。避免挤占 `TopAppBar` 窄屏操作图标空间。
- **TopAppBar 动态按钮适配**：
  - 处于 `Outliner` 且 `editing == true` 时：展示页内查找、AI 助手、语音速记/插入提示、完成按钮；查看态显示查找、分享与导出、AI 助手与编辑按钮。
  - 处于 `MindMap` 时：隐藏仅面向输入编辑的附件/编辑按钮，保留页内查找（点击自动切到 `Outliner` 并开启搜索栏）、分享与导出、AI 助手与更多菜单。
- **返回键分层**：`BackHandler` 优先级依次为：附件上传阻塞 → 顶部查找框开启 → 大纲处于 `zoomedRootId != null`（先退回上一聚焦层）→ `viewMode != RichText` 或 `editing`（保存后按需求退回或离开）→ 离开笔记页。
- **页内搜索复用**：当 `viewMode == Outliner` 时，顶部 `ModernSearchField` 直接过滤匹配项索引列表，`↑ / ↓` 跳到下一个匹配节点，自动展开其祖先折叠状态并将 `LazyColumn` 滚动居中展示命中行。

---

## 7. 测试与验证计划

1. **JVM 单元测试**（新增 3 组核心测试 + 偏好配置测试）：
   - `OutlineMarkdownCodecTest`：多级嵌套互转、待办 `[ ]`/`[x]`、标题 `H1..H3`、多行节点备注 `  > ...`、`rawBlock`（代码块/表格/图片）无损往返、富文本长文自动归树。
   - `OutlineControllerTest`：行中/行尾/空子行回车行为、行首退格合并与子树提升、缩进与反缩进边界条件、上下移动与 `dragMove` 防环检查、折叠/聚焦路径、连续打字防抖与结构修改 80 步 Undo/Redo 一致性。
   - `MindMapLayoutTest`：`RightOnly` 与 `BalancedBothSides` 全节点包围盒严格零重叠校验、折叠分支裁剪与 `+N` 后代计数正确性、聚焦子树根切换。
   - `DefaultEditorModeTest`（可归入偏好相关单测）：`UiPreferences.defaultEditorMode` 默认值及读写持久化校验。
2. **完整构建校验**：运行 `./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease`，确保全部单元测试通过、无新警告或编译错误、`third_party/edgeever` 完全干净。
3. **真机端到端验收**：安装 Release APK 到连接真机验证：
   - 设置中切换新建默认模式并新建大纲笔记；
   - 回车拆行、缩进/反缩进、上移/下移/长按拖拽、待办勾选、备注编辑、加粗/高亮输入中文不停顿跳光标、圆点聚焦与面包屑返回、Undo/Redo；
   - 一键切入思维导图，双指缩放与单指平移、点击节点编辑、切换向右/双侧、导出高清 PNG；
   - 在「富文本 ↔ 大纲 ↔ 导图」之间往返切换、搭配页内查找与 AI 助手修改正文、验证本地与远端同步无异常。
