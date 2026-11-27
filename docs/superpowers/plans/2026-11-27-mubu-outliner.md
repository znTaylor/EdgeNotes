# Mubu-Style Outliner & Interactive Mind Map Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add a native Jetpack Compose Mubu-style outliner editor and interactive Canvas mind map (with high-res PNG export) switchable alongside the existing TipTap rich-text editor on every EdgeNotes note, backed by standard CommonMark/GFM Markdown.

**Architecture:** Build a pure Kotlin tree model, bidirectional Markdown codec (with lossless `rawBlock` protection), 80-step undo/redo state controller, and collision-free horizontal mind-map layout engine under `com.nullptr.evernotes.outliner`. Render them with declarative Compose views (`OutlinerEditorView`, `MindMapView`) + offscreen PNG export (`MindMapExporter`), and wire them cleanly into `UiPreferences`, `SettingsScreen`, `NoteViewModel`, and `NoteScreen`.

**Tech Stack:** Kotlin 2.4.21, Jetpack Compose (BOM 2026.11.01, Material 3), Android Canvas/Bitmap + `FileProvider`, JUnit 4 (`./gradlew :app:testDebugUnitTest`).

**Spec:** [docs/superpowers/specs/2026-11-27-mubu-outliner-design.md](../specs/2026-11-27-mubu-outliner-design.md)

## Global Constraints

- Never modify `third_party/edgeever` submodule.
- Do not bump Room `AppDatabase` schema version (keep v2) and add zero new Gradle dependencies.
- Honor `readOnlyReason` (`isDeleted` or `EditorContentSource.blocksRichTextEdit(markdown)`) across `RichText`, `Outliner`, and `MindMap` — never write to DB when read-only.
- Zero unintended writes: switching from `RichText` to `Outliner`/`MindMap` to read, zoom, pan, or toggle `collapsed` must keep `dirty == false` and never call `saveLocal` or alter `contentJson`.
- When serializing edited Outliner/MindMap changes to storage, call `repo.saveLocal(..., contentJson = null)` so EdgeEver server/Web/iOS and TipTap re-render from the updated Markdown cleanly.

## Review Focus

1. CRLF (`\r\n`) and mixed 4-space/tab indentation in synced Markdown — parser must strip `\r`, preserve indentation nesting accurately, and never emit stray carriage returns (pinned in Task 1: `parseHandlesCrlfAndMixedIndent`).
2. Drag-dropping a node onto itself or one of its own descendants (`dragMove` cycle) — controller must safely return `false` as a no-op without losing the subtree (pinned in Task 2: `dragMoveRejectsCycleIntoDescendant`).
3. Backspace at start of the sole root node, or merging a node with children into a `rawBlock` previous sibling — controller must preserve at least 1 root node, lift/keep child subtrees safely, and refuse merging into a `rawBlock` (pinned in Task 2: `backspaceGuardsSoleRootAndRawBlock`).
4. Unclosed or partial inline Markdown markers (`**未闭合`, `==`, `~~`, `` ` ``) during live Chinese IME composition — `OutlineInlineFormatter` edit `VisualTransformation` must maintain strict 1:1 `OffsetMapping` for every index `0..text.length` without throwing (pinned in Task 3: `editTransformationPreservesExactOneToOneOffsets`).
5. Empty/single-root or large (>50 nodes) Mind Map trees and PNG export scaling — `MindMapLayout` must guarantee zero overlapping node boxes and positive finite bounds, and `MindMapExporter.computeExportScale` must clamp the longest exported edge to `<= 4096px` (pinned in Task 4: `largeAndEmptyTreesHaveNoOverlapAndClampedExportScale`).

## File Structure

| File | Action | Responsibility |
| --- | --- | --- |
| `app/src/main/java/com/nullptr/evernotes/outliner/OutlineModel.kt` | Create | Immutable `OutlineNode`, `OutlineDocument`, `OutlineTaskState`, `VisibleOutlineItem` |
| `app/src/main/java/com/nullptr/evernotes/outliner/OutlineMarkdownCodec.kt` | Create | Bidirectional Markdown parser/serializer with `rawBlock` protection |
| `app/src/main/java/com/nullptr/evernotes/outliner/OutlineController.kt` | Create | Pure Kotlin editing state machine, 600ms debounced / 80-step Undo/Redo |
| `app/src/main/java/com/nullptr/evernotes/outliner/OutlineInlineFormatter.kt` | Create | Read-only `AnnotatedString` formatter + IME-safe 1:1 `VisualTransformation` |
| `app/src/main/java/com/nullptr/evernotes/outliner/OutlinerEditorView.kt` | Create | Native Compose outliner UI, breadcrumbs, tree guides, drag reorder, IME toolbar |
| `app/src/main/java/com/nullptr/evernotes/outliner/MindMapLayout.kt` | Create | Collision-free horizontal tree layout engine (`RightOnly` / `BalancedBothSides`) |
| `app/src/main/java/com/nullptr/evernotes/outliner/MindMapExporter.kt` | Create | Offscreen Canvas/Bitmap PNG renderer + `FileProvider` share launcher |
| `app/src/main/java/com/nullptr/evernotes/outliner/MindMapView.kt` | Create | Interactive zoom/pan Compose Canvas mind map + node quick actions |
| `app/src/main/java/com/nullptr/evernotes/data/UiPreferences.kt` | Modify | Add `DefaultEditorMode` (`RichText` / `Outliner`) preference |
| `app/src/main/java/com/nullptr/evernotes/ui/settings/SettingsScreen.kt` | Modify | Add「编辑器」grouped section for `defaultEditorMode` |
| `app/src/main/java/com/nullptr/evernotes/ui/note/NoteViewModel.kt` | Modify | Add `NoteViewMode` switching, outliner dirty sync, AI/voice/search integration |
| `app/src/main/java/com/nullptr/evernotes/ui/note/NoteScreen.kt` | Modify | Mode switcher pills, render 3 modes, WebView unmount on switch, layered back |
| `app/src/test/java/com/nullptr/evernotes/outliner/OutlineMarkdownCodecTest.kt` | Create | Codec unit tests (nesting, tasks, notes, headings, `rawBlock`, CRLF) |
| `app/src/test/java/com/nullptr/evernotes/outliner/OutlineControllerTest.kt` | Create | Controller unit tests (enter, backspace, indent/outdent, drag, zoom, undo/redo) |
| `app/src/test/java/com/nullptr/evernotes/outliner/OutlineInlineFormatterTest.kt` | Create | Inline formatter + 1:1 `OffsetMapping` + marker wrapping tests |
| `app/src/test/java/com/nullptr/evernotes/outliner/MindMapLayoutTest.kt` | Create | Mind map zero-overlap, collapse badge, direction & export scale tests |
| `app/src/test/java/com/nullptr/evernotes/data/DefaultEditorModeTest.kt` | Create | `DefaultEditorMode` enum/id resolution tests |

---

### Task 1: Core Outline Model & Bidirectional Markdown Codec

**Files:**
- Create: `app/src/main/java/com/nullptr/evernotes/outliner/OutlineModel.kt`
- Create: `app/src/main/java/com/nullptr/evernotes/outliner/OutlineMarkdownCodec.kt`
- Test: `app/src/test/java/com/nullptr/evernotes/outliner/OutlineMarkdownCodecTest.kt`

**Interfaces:**
- Produces:
  - `OutlineTaskState` (`None`, `Unchecked`, `Checked`)
  - `OutlineNode(id: String, text: String = "", note: String = "", headingLevel: Int = 0, taskState: OutlineTaskState = OutlineTaskState.None, collapsed: Boolean = false, rawBlock: String? = null, children: List<OutlineNode> = emptyList())`
  - `OutlineDocument(roots: List<OutlineNode>)`
  - `VisibleOutlineItem(node: OutlineNode, depth: Int, parentId: String?, indexInParent: Int, siblingCount: Int, hasChildren: Boolean, matchedSearch: Boolean = false)`
  - `OutlineMarkdownCodec.parse(markdown: String, idGenerator: () -> String = { UUID.randomUUID().toString() }): OutlineDocument`
  - `OutlineMarkdownCodec.serialize(doc: OutlineDocument): String`
  - `OutlineMarkdownCodec.plainSummary(rawBlock: String): String`

- [ ] **Step 1: Write failing unit tests in `OutlineMarkdownCodecTest.kt`**

Cover round-trip nested bullets, `- [ ]` / `- [x]` tasks, `- #`..`- ###` headings, multi-line `  > note` blockquotes, top-level `#` headings nesting subsequent paragraphs/lists, `rawBlock` preservation for fenced code / tables / images, blank input yielding 1 empty node, and CRLF + 4-space/tab indentation:

```kotlin
package com.nullptr.evernotes.outliner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OutlineMarkdownCodecTest {
    private var seq = 0
    private fun nextId() = "n${++seq}"

    @Test
    fun parseAndSerializeRoundTripsTasksNotesHeadingsAndNesting() {
        val md = """
            - # 产品规划
              > Q3 重点目标
              > 对齐网页端
              - [ ] 完成大纲引擎
                - [x] 支持**加粗**和==高亮==
        """.trimIndent()
        val doc = OutlineMarkdownCodec.parse(md, ::nextId)
        assertEquals(1, doc.roots.size)
        val root = doc.roots.first()
        assertEquals(1, root.headingLevel)
        assertEquals("产品规划", root.text)
        assertEquals("Q3 重点目标\n对齐网页端", root.note)
        assertEquals(OutlineTaskState.Unchecked, root.children[0].taskState)
        assertEquals(OutlineTaskState.Checked, root.children[0].children[0].taskState)
        assertEquals(md, OutlineMarkdownCodec.serialize(doc))
    }

    @Test
    fun parsePreservesRawBlocksAndNestsTopLevelHeadings() {
        val md = """
            # 第一章

            正文段落

            ```kotlin
            fun hi() = 1
            ```

            | A | B |
            | --- | --- |
            | 1 | 2 |
        """.trimIndent()
        val doc = OutlineMarkdownCodec.parse(md, ::nextId)
        assertEquals(1, doc.roots.size)
        val h1 = doc.roots[0]
        assertEquals(1, h1.headingLevel)
        assertEquals(3, h1.children.size)
        assertEquals("正文段落", h1.children[0].text)
        assertNotNull(h1.children[1].rawBlock)
        assertTrue(h1.children[1].rawBlock!!.contains("fun hi() = 1"))
        assertNotNull(h1.children[2].rawBlock)
        assertTrue(OutlineMarkdownCodec.plainSummary(h1.children[1].rawBlock!!).isNotBlank())
        val out = OutlineMarkdownCodec.serialize(doc)
        assertTrue(out.contains("```kotlin\nfun hi() = 1\n```"))
        assertTrue(out.contains("| A | B |"))
    }

    @Test
    fun blankMarkdownSeedsSingleEmptyNodeAndSerializesToEmptyString() {
        val doc = OutlineMarkdownCodec.parse("   \n  ", ::nextId)
        assertEquals(1, doc.roots.size)
        assertEquals("", doc.roots[0].text)
        assertEquals("", OutlineMarkdownCodec.serialize(doc))
    }

    @Test
    fun parseHandlesCrlfAndMixedIndent() {
        val crlf = "- 顶层\r\n    - 四空格子级\r\n\t\t- Tab孙级\r\n"
        val doc = OutlineMarkdownCodec.parse(crlf, ::nextId)
        assertEquals(1, doc.roots.size)
        val child = doc.roots[0].children[0]
        assertEquals("四空格子级", child.text)
        assertFalse(child.text.contains("\r"))
        assertEquals("Tab孙级", child.children[0].text)
        assertFalse(OutlineMarkdownCodec.serialize(doc).contains("\r"))
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :app:testDebugUnitTest --tests "com.nullptr.evernotes.outliner.OutlineMarkdownCodecTest"`
Expected: FAIL with unresolved reference `OutlineMarkdownCodec` / `OutlineDocument`.

- [ ] **Step 3: Create `OutlineModel.kt` and `OutlineMarkdownCodec.kt`**

In `OutlineModel.kt`, define `OutlineTaskState`, `OutlineNode`, `OutlineDocument`, and `VisibleOutlineItem` matching the Interfaces block.
In `OutlineMarkdownCodec.kt`:
- Normalize `\r\n` / `\r` to `\n` and expand leading `\t` to 4 spaces before computing line indentation.
- Parse fenced blocks (` ``` ` / `~~~`), GFM pipe tables, `$$...$$` math blocks, and standalone `![alt](url)` / `[📎 name](url)` lines as `rawBlock` nodes at the enclosing heading/parent level; compute concise labels in `plainSummary` (`"代码块"`, `"表格"`, `"公式块"`, `"图片/附件"`).
- Parse indented `>` blockquote lines directly following a node (`quoteIndent > itemIndent`) as continuation lines joined into `node.note`; normalize `- #` / `- ##` / `- ###` and `- [ ]` / `- [x]` prefixes; nest top-level `#`/`##`/`###` headings using a heading-depth stack; wrap non-blank plain paragraphs as level-0 text nodes; seed 1 empty node if `roots.isEmpty()`.
- Serialize with 2 spaces per depth level (`"  ".repeat(depth)`): `- ` + optional `[ ] ` / `[x] ` + optional `#..### ` + `text`, followed by `note` lines prefixed with `"  ".repeat(depth + 1) + "> "`; emit `rawBlock` blocks surrounded cleanly by newlines; return `""` if the document contains only a single blank node with no note/task/rawBlock.

- [ ] **Step 4: Run tests to verify pass**

Run: `./gradlew :app:testDebugUnitTest --tests "com.nullptr.evernotes.outliner.OutlineMarkdownCodecTest"`
Expected: PASS (4 tests passed, 0 failed).

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/nullptr/evernotes/outliner/OutlineModel.kt app/src/main/java/com/nullptr/evernotes/outliner/OutlineMarkdownCodec.kt app/src/test/java/com/nullptr/evernotes/outliner/OutlineMarkdownCodecTest.kt
git commit -m "Add outliner tree model and bidirectional Markdown codec"
```

---

### Task 2: Pure Kotlin Outliner State Machine & Undo/Redo Controller

**Files:**
- Create: `app/src/main/java/com/nullptr/evernotes/outliner/OutlineController.kt`
- Test: `app/src/test/java/com/nullptr/evernotes/outliner/OutlineControllerTest.kt`

**Interfaces:**
- Consumes: `OutlineModel.kt`, `OutlineMarkdownCodec.kt`
- Produces:
  - `data class BreadcrumbItem(val nodeId: String?, val label: String)`
  - `data class OutlineSnapshot(val doc: OutlineDocument, val focusedNodeId: String?, val zoomedRootId: String?)`
  - `data class OutlineState(val doc: OutlineDocument, val focusedNodeId: String? = null, val selectionStart: Int = 0, val selectionEnd: Int = 0, val zoomedRootId: String? = null, val canUndo: Boolean = false, val canRedo: Boolean = false, val dirty: Boolean = false, val revision: Int = 0)`
  - `class OutlineController(initialMarkdown: String = "", nowMs: () -> Long = System::currentTimeMillis, idGenerator: () -> String = { UUID.randomUUID().toString() }, maxUndoSteps: Int = 80, typingCoalesceMs: Long = 600L)`:
    - `val state: OutlineState`
    - `var onStateChanged: ((OutlineState) -> Unit)?`
    - `load(markdown: String, markClean: Boolean = true): OutlineState`
    - `focusNode(nodeId: String?, selectionStart: Int = 0, selectionEnd: Int = selectionStart)`
    - `updateText(nodeId: String, newText: String, selectionStart: Int = newText.length, selectionEnd: Int = selectionStart)`
    - `updateNote(nodeId: String, newNote: String)`
    - `enterAt(nodeId: String, cursorOffset: Int)`
    - `backspaceAtStart(nodeId: String)`
    - `indent(nodeId: String): Boolean` / `outdent(nodeId: String): Boolean`
    - `moveUp(nodeId: String): Boolean` / `moveDown(nodeId: String): Boolean`
    - `dragMove(sourceId: String, targetVisibleIndex: Int, targetDepth: Int): Boolean`
    - `toggleCollapse(nodeId: String)` / `expandAll()` / `collapseToLevel1()`
    - `toggleTask(nodeId: String)` / `cycleHeading(nodeId: String)`
    - `wrapSelection(nodeId: String, marker: String): Pair<Int, Int>?`
    - `zoomTo(nodeId: String?)` / `zoomOut(): Boolean` / `breadcrumbs(): List<BreadcrumbItem>`
    - `addChild(parentId: String?): String` / `deleteNode(nodeId: String): Boolean`
    - `undo(): Boolean` / `redo(): Boolean`
    - `canIndent(nodeId: String): Boolean` / `canOutdent(nodeId: String): Boolean` / `canMoveUp(nodeId: String): Boolean` / `canMoveDown(nodeId: String): Boolean`
    - `visibleItems(searchQuery: String = ""): List<VisibleOutlineItem>`
    - `matchingNodeIds(searchQuery: String): List<String>`
    - `ensureVisible(nodeId: String)`
    - `markSaved()` / `serializeMarkdown(): String`

- [ ] **Step 1: Write failing unit tests in `OutlineControllerTest.kt`**

Test every keyboard, tree, zoom, drag, undo/redo, and Review Focus edge case using a deterministic synthetic clock `fakeNowMs`:

```kotlin
package com.nullptr.evernotes.outliner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OutlineControllerTest {
    private var fakeNow = 1_000L
    private var seq = 0
    private fun controller(md: String) = OutlineController(
        initialMarkdown = md,
        nowMs = { fakeNow },
        idGenerator = { "id${++seq}" },
    )

    @Test
    fun enterSplitsMidLineInsertsFirstChildWhenExpandedAndOutdentsEmptyChild() {
        val c = controller("- 父节点\n  - 子A\n- 兄弟")
        val rootId = c.state.doc.roots[0].id
        // End of expanded parent inserts first child
        c.enterAt(rootId, cursorOffset = 3)
        assertEquals(2, c.state.doc.roots[0].children.size)
        val insertedId = c.state.doc.roots[0].children[0].id
        assertEquals(insertedId, c.state.focusedNodeId)

        // Pressing enter on empty indented leaf outdents it to root level
        c.enterAt(insertedId, cursorOffset = 0)
        assertEquals(3, c.state.doc.roots.size)
        assertEquals(insertedId, c.state.doc.roots[1].id)

        // Mid-line split keeps prefix & carries suffix to next sibling
        c.updateText(insertedId, "前半后半", 2, 2)
        c.enterAt(insertedId, cursorOffset = 2)
        assertEquals("前半", c.state.doc.roots[1].text)
        assertEquals("后半", c.state.doc.roots[2].text)
    }

    @Test
    fun indentOutdentMoveAndZoomBreadcrumbsBehaveAsMubu() {
        val c = controller("- A\n- B\n  - B1\n- C")
        val bId = c.state.doc.roots[1].id
        assertTrue(c.indent(bId))
        assertEquals(2, c.state.doc.roots.size)
        assertEquals(bId, c.state.doc.roots[0].children.last().id)

        c.zoomTo(bId)
        val crumbs = c.breadcrumbs()
        assertEquals(listOf(null, c.state.doc.roots[0].id, bId), crumbs.map { it.nodeId })
        assertEquals(listOf("B1"), c.visibleItems().map { it.node.text })
        assertTrue(c.zoomOut())
        assertEquals(c.state.doc.roots[0].id, c.state.zoomedRootId)
        assertTrue(c.zoomOut())
        assertNull(c.state.zoomedRootId)

        assertTrue(c.outdent(bId))
        assertEquals(3, c.state.doc.roots.size)
        assertTrue(c.moveDown(bId))
        assertEquals(listOf("A", "C", "B"), c.state.doc.roots.map { it.text })
    }

    @Test
    fun collapseAndZoomKeepDirtyFalseWhileUndoRedoCapsAndCoalescesTyping() {
        val c = controller("- A\n  - A1")
        val aId = c.state.doc.roots[0].id
        c.toggleCollapse(aId)
        c.zoomTo(aId)
        assertFalse(c.state.dirty)
        c.zoomTo(null)
        c.toggleCollapse(aId)

        // Typing within 600ms coalesces into 1 undo step
        c.updateText(aId, "AB")
        fakeNow += 200L
        c.updateText(aId, "ABC")
        assertTrue(c.undo())
        assertEquals("A", c.state.doc.roots[0].text)
        assertTrue(c.redo())
        assertEquals("ABC", c.state.doc.roots[0].text)

        // Exceeding 80 structural edits caps undoStack at 80
        repeat(90) { i ->
            fakeNow += 1_000L
            c.updateText(aId, "v$i")
        }
        var undoCount = 0
        while (c.undo()) undoCount++
        assertEquals(80, undoCount)
    }

    @Test
    fun dragMoveRejectsCycleIntoDescendant() {
        val c = controller("- Parent\n  - Child\n    - GrandChild\n- Other")
        val parentId = c.state.doc.roots[0].id
        assertFalse(c.dragMove(sourceId = parentId, targetVisibleIndex = 1, targetDepth = 2))
        assertEquals(2, c.state.doc.roots.size)
        assertEquals("GrandChild", c.state.doc.roots[0].children[0].children[0].text)
    }

    @Test
    fun backspaceGuardsSoleRootAndRawBlock() {
        val c = controller("- 唯一节点")
        val soleId = c.state.doc.roots[0].id
        c.updateText(soleId, "")
        c.backspaceAtStart(soleId)
        assertEquals(1, c.state.doc.roots.size)

        val c2 = controller("```kotlin\ncode()\n```\n- 下方节点\n  - 子节点")
        val lowerId = c2.state.doc.roots[1].id
        c2.backspaceAtStart(lowerId)
        assertEquals(2, c2.state.doc.roots.size)
        assertEquals("下方节点", c2.state.doc.roots[1].text)
        assertEquals(1, c2.state.doc.roots[1].children.size)

        val c3 = controller("- 前节点\n- 待合并\n  - 保留子项")
        c3.backspaceAtStart(c3.state.doc.roots[1].id)
        assertEquals("前节点待合并", c3.state.doc.roots[0].text)
        assertEquals(1, c3.state.doc.roots[0].children.size)
        assertEquals("保留子项", c3.state.doc.roots[0].children[0].text)
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :app:testDebugUnitTest --tests "com.nullptr.evernotes.outliner.OutlineControllerTest"`
Expected: FAIL with unresolved reference `OutlineController`.

- [ ] **Step 3: Implement `OutlineController.kt`**

Implement pure Kotlin immutable tree manipulation in `OutlineController`:
- `visibleItems` flattens either `doc.roots` (or the `children` of `zoomedRootId`), respects `collapsed` unless an item/descendant must be revealed for search (`ensureVisible` opens collapsed ancestors cleanly with `dirty` unchanged).
- `enterAt`: empty indented leaf calls `outdent`; expanded parent cursor at end prepends empty child (inheriting `Unchecked` only when appropriate for sibling tasks, child starts `None`); mid/leaf splits text into next sibling inheriting `Unchecked` when `taskState != None`.
- `backspaceAtStart`: empty node -> outdent if indented, else remove if not sole root and `children.isEmpty()`, focus previous visible node's end; non-empty -> refuse if previous visible node is `null` or `rawBlock != null`, else append `text` to previous node and lift `children` into previous node's child list (if expanded/has children) or right after previous node at its parent level.
- `dragMove(sourceId, targetVisibleIndex, targetDepth)`: reject if `sourceId` equals target or any ancestor of target is `sourceId`; compute target parent & index from the node immediately before `targetVisibleIndex` constrained to `[0..prevDepth + 1]` relative to current zoomed subtree, remove `source` subtree, reinsert atomically, push 1 undo snapshot.
- `undo` / `redo`: stack of up to `maxUndoSteps` (`80`) `OutlineSnapshot`s, coalescing `updateText` / `updateNote` on the same node within `typingCoalesceMs` (`600ms`); `toggleCollapse` / `zoomTo` / `zoomOut` do NOT set `dirty = true`.

- [ ] **Step 4: Run tests to verify pass**

Run: `./gradlew :app:testDebugUnitTest --tests "com.nullptr.evernotes.outliner.OutlineControllerTest"`
Expected: PASS (all 5 tests passed, 0 failed).

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/nullptr/evernotes/outliner/OutlineController.kt app/src/test/java/com/nullptr/evernotes/outliner/OutlineControllerTest.kt
git commit -m "Add pure Kotlin outliner state controller with undo/redo and drag reorder"
```

---

### Task 3: Inline Formatter & Compose Outliner Editor UI

**Files:**
- Create: `app/src/main/java/com/nullptr/evernotes/outliner/OutlineInlineFormatter.kt`
- Create: `app/src/main/java/com/nullptr/evernotes/outliner/OutlinerEditorView.kt`
- Test: `app/src/test/java/com/nullptr/evernotes/outliner/OutlineInlineFormatterTest.kt`

**Interfaces:**
- Consumes: `OutlineModel.kt`, `OutlineController.kt`, `LocalNoteFontFamily` (`ui/theme/NoteFonts.kt`)
- Produces:
  - `data class OutlineInlineStyles(val highlightBgArgb: Long, val highlightTextArgb: Long, val codeBgArgb: Long, val markerAlpha: Float = 0.35f)`
  - `OutlineInlineFormatter.formatReadOnly(text: String, styles: OutlineInlineStyles): AnnotatedString`
  - `OutlineInlineFormatter.buildEditTransformedText(text: AnnotatedString, styles: OutlineInlineStyles): TransformedText`
  - `OutlineInlineFormatter.editVisualTransformation(styles: OutlineInlineStyles): VisualTransformation`
  - `OutlineInlineFormatter.wrapMarker(text: String, selectionStart: Int, selectionEnd: Int, marker: String): Pair<String, Pair<Int, Int>>`
  - `@Composable fun OutlinerEditorView(controller: OutlineController, state: OutlineState, readOnly: Boolean, searchQuery: String, activeSearchNodeId: String?, onContentMutated: () -> Unit, onSwitchToRichTextForRawBlock: () -> Unit, modifier: Modifier = Modifier)`

- [ ] **Step 1: Write failing unit tests in `OutlineInlineFormatterTest.kt`**

Verify read-only marker hiding, `wrapMarker` selection vs cursor insertion, and strict 1:1 `OffsetMapping` over partial/nested/CJK strings:

```kotlin
package com.nullptr.evernotes.outliner

import androidx.compose.ui.text.AnnotatedString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OutlineInlineFormatterTest {
    private val styles = OutlineInlineStyles(
        highlightBgArgb = 0x44FFE066,
        highlightTextArgb = 0xFF1A1A1A,
        codeBgArgb = 0x22888888,
    )

    @Test
    fun formatReadOnlyStripsMarkersAndAppliesSpans() {
        val formatted = OutlineInlineFormatter.formatReadOnly("普通 **加粗** ==高亮== ~~删除~~ `code`", styles)
        assertEquals("普通 加粗 高亮 删除 code", formatted.text)
        assertTrue(formatted.spanStyles.size >= 4)
    }

    @Test
    fun wrapMarkerWrapsSelectionOrInsertsPairAtCursor() {
        val (wrapped, sel) = OutlineInlineFormatter.wrapMarker("hello world", 6, 11, "**")
        assertEquals("hello **world**", wrapped)
        assertEquals(6 to 15, sel)

        val (inserted, cursor) = OutlineInlineFormatter.wrapMarker("ab", 1, 1, "==")
        assertEquals("a====b", inserted)
        assertEquals(3 to 3, cursor)
    }

    @Test
    fun editTransformationPreservesExactOneToOneOffsets() {
        val inputs = listOf(
            "",
            "**未闭合中文输入法组合态",
            "==嵌套**混合== ~~test~~ `c` **b**",
            "前缀****空标记",
        )
        for (raw in inputs) {
            val transformed = OutlineInlineFormatter.buildEditTransformedText(AnnotatedString(raw), styles)
            assertEquals(raw.length, transformed.text.length)
            for (i in 0..raw.length) {
                assertEquals(i, transformed.offsetMapping.originalToTransformed(i))
                assertEquals(i, transformed.offsetMapping.transformedToOriginal(i))
            }
        }
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :app:testDebugUnitTest --tests "com.nullptr.evernotes.outliner.OutlineInlineFormatterTest"`
Expected: FAIL with unresolved reference `OutlineInlineFormatter`.

- [ ] **Step 3: Implement `OutlineInlineFormatter.kt` and `OutlinerEditorView.kt`**

- In `OutlineInlineFormatter.kt`: scan `**...**`, `==...==`, `~~...~~`, and `` `...` `` cleanly; `formatReadOnly` appends clean text with matching `SpanStyle`s; `buildEditTransformedText` keeps the exact original string (`OffsetMapping.Identity` equivalent, length unchanged) and adds dimmed `SpanStyle(alpha = markerAlpha)` on delimiter indices plus bold/highlight/strikethrough/monospace styles inside matched spans so CJK IME composition never shifts cursors.
- In `OutlinerEditorView.kt`:
  - Render breadcrumb row (`整篇 > 祖先 > 当前`) when `state.zoomedRootId != null`.
  - Use `LazyColumn` keyed by `item.node.id`; intercept `\n` inside `BasicTextField` `onValueChange` (or `onPreviewKeyEvent` hardware Enter/Backspace) to call `controller.enterAt(...)` + `onContentMutated()`; trigger focus requesters keyed by `focusedNodeId`; auto-scroll to `activeSearchNodeId`.
  - Draw `20.dp * depth` left indentation + `1.dp` vertical tree guide (`outlineVariant.copy(alpha = 0.45f)`); interactive collapse triangle (`▾`/`▸`) + haloed dot (tap dot -> `controller.zoomTo(node.id)`) or `18.dp` rounded task checkbox with strikethrough; `headingLevel` font sizes (`20.sp` / `18.sp` / `16.5.sp` / `15.5.sp`) using `LocalNoteFontFamily.current`; gray `12.5.sp` sub-note editor revealed on tap or toolbar button and collapsed when blank + unfocused; `rawBlock` read-only card with tap action calling `onSwitchToRichTextForRawBlock`.
  - Drag-handle gesture (`detectDragGesturesAfterLongPress`) calculating target visible row & horizontal depth delta (`targetDepth`), painting a theme-accent insertion indicator bar + circle, and committing via `controller.dragMove(...)` + `onContentMutated()` on release.
  - Bottom `Row(Modifier.horizontalScroll(rememberScrollState()))` toolbar (inside `Column`) containing all 13 actions in exact spec order: 反缩进, 缩进, 上移, 下移, 待办, 备注, 标题, 加粗, 高亮, 聚焦, 撤销, 重做, 收起键盘 (shown when `!readOnly`).

- [ ] **Step 4: Run tests to verify pass**

Run: `./gradlew :app:testDebugUnitTest --tests "com.nullptr.evernotes.outliner.OutlineInlineFormatterTest"`
Expected: PASS (3 tests passed, 0 failed).

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/nullptr/evernotes/outliner/OutlineInlineFormatter.kt app/src/main/java/com/nullptr/evernotes/outliner/OutlinerEditorView.kt app/src/test/java/com/nullptr/evernotes/outliner/OutlineInlineFormatterTest.kt
git commit -m "Add IME-safe inline formatter and Compose outliner editor UI"
```

---

### Task 4: Mind Map Layout Engine, Interactive Canvas View & PNG Exporter

**Files:**
- Create: `app/src/main/java/com/nullptr/evernotes/outliner/MindMapLayout.kt`
- Create: `app/src/main/java/com/nullptr/evernotes/outliner/MindMapExporter.kt`
- Create: `app/src/main/java/com/nullptr/evernotes/outliner/MindMapView.kt`
- Test: `app/src/test/java/com/nullptr/evernotes/outliner/MindMapLayoutTest.kt`

**Interfaces:**
- Consumes: `OutlineModel.kt`, `OutlineController.kt`, `ModernTextField` (`ui/common/ModernUi.kt`)
- Produces:
  - `enum class MindMapDirection(val label: String) { RightOnly("向右"), BalancedBothSides("双侧") }`
  - `data class MindMapTextSize(val width: Float, val height: Float)`
  - `data class MindMapNodeBox(val nodeId: String, val title: String, val notePreview: String, val headingLevel: Int, val taskState: OutlineTaskState, val isRoot: Boolean, val side: Int, val branchColorIndex: Int, val hasChildren: Boolean, val collapsed: Boolean, val hiddenDescendantCount: Int, val x: Float, val y: Float, val width: Float, val height: Float)`
  - `data class MindMapEdge(val fromId: String, val toId: String, val branchColorIndex: Int, val side: Int)`
  - `data class MindMapScene(val rootBox: MindMapNodeBox, val nodes: List<MindMapNodeBox>, val edges: List<MindMapEdge>, val boundsWidth: Float, val boundsHeight: Float)`
  - `MindMapLayout.compute(rootTitle: String, doc: OutlineDocument, zoomedRootId: String? = null, direction: MindMapDirection = MindMapDirection.BalancedBothSides, measureText: (title: String, notePreview: String, headingLevel: Int, isRoot: Boolean) -> MindMapTextSize): MindMapScene`
  - `data class MindMapColorPalette(val backgroundColor: Int, val rootFillColor: Int, val rootTextColor: Int, val cardFillColor: Int, val cardStrokeColor: Int, val titleTextColor: Int, val secondaryTextColor: Int, val badgeFillColor: Int, val branchColors: List<Int>)`
  - `MindMapExporter.computeExportScale(boundsWidth: Float, boundsHeight: Float, maxEdgePx: Int = 4096, preferredScale: Float = 2f): Float`
  - `MindMapExporter.exportPng(context: Context, scene: MindMapScene, palette: MindMapColorPalette, title: String): File`
  - `MindMapExporter.sharePng(context: Context, file: File, title: String)`
  - `@Composable fun MindMapView(rootTitle: String, controller: OutlineController, state: OutlineState, readOnly: Boolean, onContentMutated: () -> Unit, onJumpToOutlinerNode: (String) -> Unit, onExportError: (String) -> Unit, modifier: Modifier = Modifier)`

- [ ] **Step 1: Write failing unit tests in `MindMapLayoutTest.kt`**

Test `RightOnly` vs `BalancedBothSides` zero-overlap invariant, collapsed subtree descendant counts (`+N`), zoomed subtree root switching, empty/large (>50 nodes) trees, and `MindMapExporter.computeExportScale` clamping:

```kotlin
package com.nullptr.evernotes.outliner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MindMapLayoutTest {
    private val fixedMeasure: (String, String, Int, Boolean) -> MindMapTextSize = { title, note, _, _ ->
        MindMapTextSize(
            width = (title.length * 14f).coerceIn(80f, 360f),
            height = if (note.isBlank()) 44f else 68f,
        )
    }

    private fun assertZeroOverlaps(scene: MindMapScene) {
        val boxes = scene.nodes
        for (i in boxes.indices) {
            for (j in i + 1 until boxes.size) {
                val a = boxes[i]
                val b = boxes[j]
                val overlapX = a.x < b.x + b.width && a.x + a.width > b.x
                val overlapY = a.y < b.y + b.height && a.y + a.height > b.y
                assertFalse("Overlap between ${a.title} and ${b.title}", overlapX && overlapY)
            }
        }
        assertTrue(scene.boundsWidth > 0f && scene.boundsHeight > 0f)
    }

    @Test
    fun bothDirectionsProduceNonOverlappingBoxesAndTrackCollapsedCounts() {
        val md = """
            - 分支一
              - 子节点 1A
              - 子节点 1B
                - 孙节点
            - 分支二
              - 子节点 2A
            - 分支三
              - 子节点 3A
        """.trimIndent()
        val doc = OutlineMarkdownCodec.parse(md) { "id_${it.hashCode()}" }
        // Collapse first root branch (with 3 descendants: 1A, 1B, Grandchild)
        val collapsedRoots = doc.roots.mapIndexed { idx, n -> if (idx == 0) n.copy(collapsed = true) else n }
        val collapsedDoc = OutlineDocument(collapsedRoots)

        val rightScene = MindMapLayout.compute("中心主题", collapsedDoc, direction = MindMapDirection.RightOnly, measureText = fixedMeasure)
        assertZeroOverlaps(rightScene)
        val branch1 = rightScene.nodes.first { it.title == "分支一" }
        assertEquals(3, branch1.hiddenDescendantCount)

        val balancedScene = MindMapLayout.compute("中心主题", collapsedDoc, direction = MindMapDirection.BalancedBothSides, measureText = fixedMeasure)
        assertZeroOverlaps(balancedScene)
        assertTrue(balancedScene.nodes.any { it.side == -1 })
        assertTrue(balancedScene.nodes.any { it.side == 1 })
    }

    @Test
    fun zoomedSubtreeUsesZoomedNodeAsRoot() {
        val doc = OutlineMarkdownCodec.parse("- 父级\n  - 子级A\n  - 子级B")
        val parentId = doc.roots[0].id
        val scene = MindMapLayout.compute("整篇标题", doc, zoomedRootId = parentId, direction = MindMapDirection.RightOnly, measureText = fixedMeasure)
        assertEquals("父级", scene.rootBox.title)
        assertEquals(3, scene.nodes.size)
        assertZeroOverlaps(scene)
    }

    @Test
    fun largeAndEmptyTreesHaveNoOverlapAndClampedExportScale() {
        val emptyDoc = OutlineMarkdownCodec.parse("")
        assertZeroOverlaps(MindMapLayout.compute("", emptyDoc, measureText = fixedMeasure))

        val largeMd = buildString {
            repeat(12) { p ->
                appendLine("- 主题$p")
                repeat(4) { c -> appendLine("  - 子项$p-$c") }
            }
        }
        val largeDoc = OutlineMarkdownCodec.parse(largeMd)
        val largeScene = MindMapLayout.compute("大图", largeDoc, direction = MindMapDirection.BalancedBothSides, measureText = fixedMeasure)
        assertTrue(largeScene.nodes.size > 50)
        assertZeroOverlaps(largeScene)

        val normalScale = MindMapExporter.computeExportScale(800f, 600f)
        assertEquals(2f, normalScale, 0.001f)
        val clampedScale = MindMapExporter.computeExportScale(5000f, 3000f)
        assertTrue(5000f * clampedScale <= 4096.5f)
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :app:testDebugUnitTest --tests "com.nullptr.evernotes.outliner.MindMapLayoutTest"`
Expected: FAIL with unresolved reference `MindMapLayout`.

- [ ] **Step 3: Implement `MindMapLayout.kt`, `MindMapExporter.kt`, and `MindMapView.kt`**

- In `MindMapLayout.kt`: bottom-up recursive subtree height calculation, cubic Bézier edge descriptors (`fromId -> toId`), greedy height balancing for `BalancedBothSides` when children > 1, translation so all coordinates lie cleanly inside `[padding .. boundsWidth/boundsHeight - padding]`, skipping `collapsed` descendants while recording `hiddenDescendantCount`.
- In `MindMapExporter.kt`: implement `computeExportScale` (JVM-testable math without Android `Bitmap`), plus `exportPng` drawing themed background, rounded cards, task badges, `+N` collapse chips, and cubic Bézier curves via `android.graphics.Canvas` to `${context.cacheDir}/exports/...png`, sharing via `FileProvider` (`"${context.packageName}.fileprovider"` + `Intent.ACTION_SEND`).
- In `MindMapView.kt`: Compose `Canvas` with `detectTransformGestures` (`0.35f..2.5f` zoom + pan) + `detectTapGestures` inverse-transform hit testing; bottom control pill (`适配居中`, `向右`/`双侧`, `展开`/`收起至一级`, `导出 PNG`); selected-node floating bar (`编辑`, `加子节点`, `折叠/展开`, `跳到大纲`) with an inline `AlertDialog` using `ModernTextField` when editing text/note/task state.

- [ ] **Step 4: Run tests to verify pass**

Run: `./gradlew :app:testDebugUnitTest --tests "com.nullptr.evernotes.outliner.MindMapLayoutTest"`
Expected: PASS (3 tests passed, 0 failed).

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/nullptr/evernotes/outliner/MindMapLayout.kt app/src/main/java/com/nullptr/evernotes/outliner/MindMapExporter.kt app/src/main/java/com/nullptr/evernotes/outliner/MindMapView.kt app/src/test/java/com/nullptr/evernotes/outliner/MindMapLayoutTest.kt
git commit -m "Add horizontal mind map layout engine, Canvas viewer, and PNG exporter"
```

---

### Task 5: Preferences, Settings UI, NoteViewModel & NoteScreen Three-Mode Integration

**Files:**
- Modify: `app/src/main/java/com/nullptr/evernotes/data/UiPreferences.kt`
- Modify: `app/src/main/java/com/nullptr/evernotes/ui/settings/SettingsScreen.kt`
- Modify: `app/src/main/java/com/nullptr/evernotes/ui/note/NoteViewModel.kt`
- Modify: `app/src/main/java/com/nullptr/evernotes/ui/note/NoteScreen.kt`
- Test: `app/src/test/java/com/nullptr/evernotes/data/DefaultEditorModeTest.kt`

**Interfaces:**
- Consumes: `OutlineController`, `OutlineMarkdownCodec`, `OutlinerEditorView`, `MindMapView`
- Produces:
  - `enum class DefaultEditorMode(val id: String, val label: String) { RichText("richtext", "富文本"), Outliner("outliner", "幕布大纲") }` + `UiPreferences.defaultEditorMode` & `setDefaultEditorMode(...)`
  - `enum class NoteViewMode(val label: String) { RichText("富文本"), Outliner("大纲"), MindMap("导图") }` in `NoteViewModel.kt`
  - `NoteViewModel.switchViewMode(target: NoteViewMode, richSnapshot: suspend () -> Pair<String, String>?)`
  - `NoteViewModel.onOutlinerMutated()`
  - `NoteViewModel.revealOutlinerNode(nodeId: String)`

- [ ] **Step 1: Write failing unit tests in `DefaultEditorModeTest.kt`**

```kotlin
package com.nullptr.evernotes.data

import org.junit.Assert.assertEquals
import org.junit.Test

class DefaultEditorModeTest {
    @Test
    fun fromIdResolvesKnownAndUnknownIdsSafely() {
        assertEquals(DefaultEditorMode.RichText, DefaultEditorMode.fromId(null))
        assertEquals(DefaultEditorMode.RichText, DefaultEditorMode.fromId("unknown"))
        assertEquals(DefaultEditorMode.RichText, DefaultEditorMode.fromId("richtext"))
        assertEquals(DefaultEditorMode.Outliner, DefaultEditorMode.fromId("outliner"))
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :app:testDebugUnitTest --tests "com.nullptr.evernotes.data.DefaultEditorModeTest"`
Expected: FAIL with unresolved reference `DefaultEditorMode`.

- [ ] **Step 3: Implement `UiPreferences` & `SettingsScreen` changes**

- Add `DefaultEditorMode` (`RichText`, `Outliner`) + `defaultEditorMode: StateFlow<DefaultEditorMode>` + `setDefaultEditorMode` (`KEY_DEFAULT_EDITOR_MODE = "default_editor_mode"`) to `UiPreferences.kt`.
- Add `defaultEditorMode` + `selectDefaultEditorMode` to `SettingsViewModel` and add an「编辑器」`ModernGroupedSection` in `SettingsScreen.kt` with a `SingleChoiceSegmentedButtonRow` choosing between `富文本` and `幕布大纲`.

- [ ] **Step 4: Wire `NoteViewModel.kt` and `NoteScreen.kt`**

- In `NoteViewModel.kt`:
  - Add `viewMode by mutableStateOf(NoteViewMode.RichText)`, `val outlineController = OutlineController()`, `var outlineState by mutableStateOf(outlineController.state)` synced via `outlineController.onStateChanged = { outlineState = it }`.
  - In `onMemoLoaded`: when `first && wantsEditing && readOnlyReason == null && container.uiPreferences.defaultEditorMode.value == DefaultEditorMode.Outliner`, load `row.contentMarkdown` into `outlineController.load(..., markClean = true)`, set `viewMode = NoteViewMode.Outliner`, `editing = true`, and skip the initial TipTap `EditorRequest` push.
  - `startEditing()`: if `viewMode == NoteViewMode.Outliner`, set `editing = true` and focus the first editable node without pushing a WebView `EditorRequest`. If `viewMode == NoteViewMode.RichText`, keep existing WebView `EditorRequest` push.
  - `switchViewMode(target, richSnapshot)`:
    - Leaving `RichText`: if `editing`, call `richSnapshot()` and persist any dirty changes (`save(snap)`) before leaving; parse the effective latest Markdown into `outlineController.load(..., markClean = true)` and switch `viewMode = target`. If `target == NoteViewMode.MindMap` and `editing`, flush cleanly so viewer/canvas state matches.
    - Returning `Outliner`/`MindMap -> RichText`: if `outlineController.dirty`, serialize Markdown, update `pendingMarkdown`/`bodyDirty` and `saveLocal(..., contentJson = null)`, then push `Mode.Editor` or `Mode.Viewer` WebView `EditorRequest`; otherwise switch back directly without unnecessary DB writes.
  - `save()`, `finishEditing()`, `onLeave()`, `saveInBackground()`, `currentMarkdownForAi()`, `applyAiDraft()`, `undoLastAiApply()`, `applyExternalDocMutation()`, `moveToNotebook()`, `updateTags()`, `saveAsTemplate()`, `insertVoiceNote()`, `transcribeResource()`: always pull `outlineController.serializeMarkdown()` when `viewMode != NoteViewMode.RichText && outlineController.dirty` (including direct quick-edits from `MindMap` even when `editing == false`), and call `outlineController.load(updated.contentMarkdown, markClean = true)` inside `applyExternalDocMutation` when `viewMode != NoteViewMode.RichText`. When `finishEditing` runs in `Outliner` / `MindMap`, do not push a WebView `EditorRequest` if `viewMode != NoteViewMode.RichText`.
- In `NoteScreen.kt`:
  - Add compact iOS segmented mode bar (`富文本 | 大纲 | 导图`) below title/metadata when `memo != null && !vm.missing`.
  - When `vm.viewMode == NoteViewMode.RichText`: render `AndroidView(NoteEditorView)` (resetting `ready = false; editorView = null` in `onRelease`).
  - When `vm.viewMode == NoteViewMode.Outliner`: render `OutlinerEditorView(readOnly = !vm.editing || vm.readOnlyReason != null, ...)`; TopAppBar hides image/file insertion (or keeps Voice Note quick entry if signed in) and wires Search to `vm.outlineController.matchingNodeIds(searchQuery)`, navigating matches via `vm.revealOutlinerNode(nodeId)`. Double-tapping a read-only outliner node when `vm.readOnlyReason == null` or tapping Edit in TopAppBar enters edit mode (`vm.startEditing()`). Clicking a `rawBlock` card switches cleanly to `RichText`.
  - When `vm.viewMode == NoteViewMode.MindMap`: render `MindMapView(readOnly = vm.readOnlyReason != null, ...)` — allow quick node edit/add child/collapse whenever `vm.readOnlyReason == null` (auto-marking `onOutlinerMutated` without requiring prior Outliner edit state), Search button switches to `Outliner` and opens search bar, and node "跳到大纲" switches to `Outliner` and calls `vm.revealOutlinerNode(nodeId)`.
  - Update `BackHandler` order: `uploadProgress != null` → `showSearchBar` → (`viewMode == NoteViewMode.Outliner && vm.outlineController.zoomOut()`) → `vm.editing` → `leave()`.

- [ ] **Step 5: Run full unit test suite & Debug/Release builds**

Run: `./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease && git status --short third_party/edgeever`
Expected: `BUILD SUCCESSFUL`, all unit test suites pass (0 failures/errors/skipped), `third_party/edgeever` clean.

- [ ] **Step 6: On-device verification & final commit**

Install Release APK (`adb install -r app/build/outputs/apk/release/app-release.apk`) onto connected phone, verify Settings default mode, Outliner typing/indent/drag/zoom/undo/redo, MindMap zoom/pan/edit/PNG export, and RichText round-trip without crashes (`logcat -d -t 50 AndroidRuntime:E *:S`), then commit Task 5 changes.

```bash
git add app/src/main/java/com/nullptr/evernotes/data/UiPreferences.kt app/src/main/java/com/nullptr/evernotes/ui/settings/SettingsScreen.kt app/src/main/java/com/nullptr/evernotes/ui/note/NoteViewModel.kt app/src/main/java/com/nullptr/evernotes/ui/note/NoteScreen.kt app/src/test/java/com/nullptr/evernotes/data/DefaultEditorModeTest.kt
git commit -m "Integrate outliner and mind map modes across preferences, NoteViewModel, and NoteScreen"
```
