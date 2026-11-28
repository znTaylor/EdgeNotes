# Editor UX Upgrade (Sub-project A) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Eliminate unwanted jump-to-bottom on edit entry (#1), display live body word counts in reading and editing modes (#3), and add dual-entry selection-triggered "询问 AI" partial polish/replace across RichText (viewer & editor) and Outliner (#4).

**Architecture:** Isolate pure business rules (Markdown/Outline word counting, unique-selection Markdown replacement, Outliner substring replacement, viewport node resolution, and partial-AI apply routing) into unit-tested Kotlin helpers and `OutlineController`, extend `NoteEditorView`'s injected WebView `<head>` shim + `ActionMode` wrapper without touching the upstream submodule, and wire everything into `NoteViewModel` and `NoteScreen`.

**Tech Stack:** Kotlin 2.4.21, Jetpack Compose (BOM 2026.11.01, Material 3), Android WebView + `ActionMode.Callback2`, existing TipTap `EditorBundle`, JUnit 4 (`./gradlew :app:testDebugUnitTest`).

**Spec:** [docs/superpowers/specs/2026-11-28-editor-ux-upgrade-design.md](../specs/2026-11-28-editor-ux-upgrade-design.md)

## Global Constraints

- Never modify `third_party/edgeever` submodule.
- Do not bump Room `AppDatabase` version (keep v2) and add zero new Gradle dependencies.
- Honor `readOnlyReason` (`isDeleted` or `EditorContentSource.blocksRichTextEdit(markdown)`) across RichText, Outliner, and MindMap — never mutate the DB when read-only or merely entering edit mode / viewing word counts.
- Hard safety invariant: when `selectionMode == true`, `applyAiDraft` MUST NEVER fall through to replacing the entire note body (`AiApplyMode.Replace` on full `noteMarkdown`).
- Word count covers note body only (excluding note title), counting CJK characters individually (`1` each) and contiguous Latin/alphanumeric tokens as `1` word each after stripping Markdown syntax, formatted as `1,234 字` / `0 字`.

## Review Focus

1. Collapsed outliner subtrees and node sub-notes must still be counted in `NoteWordCount.countOutline(doc)`, while inline markers (`**`, `==`, fences, `![alt](url)`, HTML comments) must not inflate word counts — pinned in Task 1 (`countOutlineIncludesCollapsedSubtreesAndSubNotes`).
2. Duplicate occurrences of `selectedText` in `SelectionMarkdownReplacer.replaceUniqueSelection` must return `null` rather than corrupting the first occurrence, and blank selections/replacements must be rejected — pinned in Task 1 (`replaceUniqueSelectionRejectsMissingAndAmbiguousMatches`).
3. `OutlineController.replaceSelection` must collapse `\r\n`/`\n` inside replacement drafts into single spaces, normalize reversed (`start > end`) or out-of-range offsets, push structural undo, and reject `rawBlock` nodes — pinned in Task 2 (`replaceSelectionCollapsesNewlinesSupportsAppendAndUndo`).
4. `resolveFirstVisibleEditableNodeId` must skip `rawBlock` items and `LazyColumn` sentinel indices (`>= visibleItems.size` such as trailing space) — pinned in Task 2 (`resolveFirstVisibleEditableNodeIdSkipsRawBlocksAndSentinels`).
5. When `selectionMode == true`, any failed partial application (expired TipTap fingerprint, ambiguous viewer DOM fallback, missing Outliner selection) must abort cleanly with an error notice/message and NEVER overwrite the full document — pinned in Task 4 (`resolvePartialApplyRouteSelectsSafeTargetWithoutFullDocFallback`).

## File Structure

| File | Action | Responsibility |
| --- | --- | --- |
| `app/src/main/java/com/nullptr/evernotes/editor/NoteWordCount.kt` | Create | `countMarkdown`, `countOutline`, `formatWordCount` |
| `app/src/main/java/com/nullptr/evernotes/editor/SelectionMarkdownReplacer.kt` | Create | Safe single-occurrence viewer DOM selection replacer |
| `app/src/main/java/com/nullptr/evernotes/outliner/OutlineController.kt` | Modify | `OutlineTextSelection`, `currentTextSelection()`, `replaceSelection()` |
| `app/src/main/java/com/nullptr/evernotes/outliner/OutlinerEditorView.kt` | Modify | Node double-tap target callback + first visible editable node tracking |
| `app/src/main/java/com/nullptr/evernotes/editor/NoteEditorView.kt` | Modify | Position-preserving edit entry, selection reporting, viewer DOM capture, viewer partial apply, `ActionMode` `"询问 AI"` menu |
| `app/src/main/java/com/nullptr/evernotes/ui/note/NoteViewModel.kt` | Modify | `liveWordCount`, target/viewport-aware `startEditing`, partial AI apply + undo routing & safety guard |
| `app/src/main/java/com/nullptr/evernotes/ui/note/NoteScreen.kt` | Modify | Position-preserving WebView/Outliner entry, live word count UI, floating `"询问 AI"` pill |
| `app/src/test/java/com/nullptr/evernotes/editor/NoteWordCountTest.kt` | Create | Word count accuracy & formatting tests |
| `app/src/test/java/com/nullptr/evernotes/editor/SelectionMarkdownReplacerTest.kt` | Create | Unique/ambiguous/append/missing selection replace tests |
| `app/src/test/java/com/nullptr/evernotes/editor/NoteEditorBridgeHelperTest.kt` | Create | `parseEditorSelectionState` & ActionMode helper tests |
| `app/src/test/java/com/nullptr/evernotes/outliner/OutlineControllerTest.kt` | Modify | Outliner `currentTextSelection` + `replaceSelection` tests |
| `app/src/test/java/com/nullptr/evernotes/outliner/OutlinerEditorDragTest.kt` | Modify | `resolveFirstVisibleEditableNodeId` tests |
| `app/src/test/java/com/nullptr/evernotes/ui/note/NoteSelectionAiSafetyTest.kt` | Create | Selection AI safety guard & edit-target priority tests |

---

### Task 1: Word Count Engine & Unique-Selection Markdown Replacer

**Files:**
- Create: `app/src/main/java/com/nullptr/evernotes/editor/NoteWordCount.kt`
- Create: `app/src/main/java/com/nullptr/evernotes/editor/SelectionMarkdownReplacer.kt`
- Test: `app/src/test/java/com/nullptr/evernotes/editor/NoteWordCountTest.kt`
- Test: `app/src/test/java/com/nullptr/evernotes/editor/SelectionMarkdownReplacerTest.kt`

**Interfaces:**
- Consumes: `com.nullptr.evernotes.outliner.OutlineDocument`, `com.nullptr.evernotes.outliner.OutlineNode`
- Produces:
  - `NoteWordCount.countMarkdown(markdown: String): Int`
  - `NoteWordCount.countOutline(doc: OutlineDocument): Int`
  - `NoteWordCount.formatWordCount(count: Int): String`
  - `SelectionMarkdownReplacer.replaceUniqueSelection(fullMarkdown: String, selectedText: String, replacement: String, append: Boolean): String?`

- [ ] **Step 1: Write failing tests in `NoteWordCountTest.kt` and `SelectionMarkdownReplacerTest.kt`**

```kotlin
// NoteWordCountTest.kt
class NoteWordCountTest {
    @Test
    fun countsMixedCjkAndLatinAfterStrippingMarkdownSyntax() {
        val md = """
            <!-- comment ignored -->
            # 标题一
            - [x] 完成 **EdgeNotes v2.0** 的 ==设计==，包含 [链接文字](https://example.com/long-url)
            ![封面图](resource://img-1)
            > 引用 `codeSnippet` 与 it's ok
            ---
            ```kotlin
            val count = 1
            ```
        """.trimIndent()
        // CJK chars: 标,题,一,完,成,的,设,计,包,含,链,接,文,字,引,用,与 (17)
        // Latin/alphanumeric words (excluding fence marker ```kotlin): EdgeNotes, v2.0, codeSnippet, it's, ok, val, count, 1 (8) -> 25
        assertEquals(25, NoteWordCount.countMarkdown(md))
        assertEquals("0 字", NoteWordCount.formatWordCount(0))
        assertEquals("1,234 字", NoteWordCount.formatWordCount(1234))
    }

    @Test
    fun countOutlineIncludesCollapsedSubtreesAndSubNotes() {
        val doc = OutlineDocument(
            roots = listOf(
                OutlineNode(
                    id = "1",
                    text = "**根节点**",
                    note = "小字备注",
                    collapsed = true,
                    children = listOf(
                        OutlineNode(id = "2", text = "collapsed item"),
                    ),
                ),
            ),
        )
        // 3 (根节点) + 4 (小字备注) + 2 (collapsed item) = 9
        assertEquals(9, NoteWordCount.countOutline(doc))
    }
}
```

```kotlin
// SelectionMarkdownReplacerTest.kt
class SelectionMarkdownReplacerTest {
    @Test
    fun replacesAndAppendsUniqueMatch() {
        val source = "第一段。\n\n这是一句需要润色的原话。\n\n结尾。"
        assertEquals(
            "第一段。\n\n润色后的表达。\n\n结尾。",
            SelectionMarkdownReplacer.replaceUniqueSelection(source, "这是一句需要润色的原话。", "润色后的表达。", append = false),
        )
        assertEquals(
            "第一段。\n\n这是一句需要润色的原话。\n\n补充说明。\n\n结尾。",
            SelectionMarkdownReplacer.replaceUniqueSelection(source, "这是一句需要润色的原话。", "补充说明。", append = true),
        )
    }

    @Test
    fun replaceUniqueSelectionRejectsMissingAndAmbiguousMatches() {
        val dup = "重复文本\n\n中间段落\n\n重复文本"
        assertNull(SelectionMarkdownReplacer.replaceUniqueSelection(dup, "重复文本", "新文本", append = false))
        assertNull(SelectionMarkdownReplacer.replaceUniqueSelection("abc", "不存在", "新文本", append = false))
        assertNull(SelectionMarkdownReplacer.replaceUniqueSelection("abc", "   ", "新文本", append = false))
        assertNull(SelectionMarkdownReplacer.replaceUniqueSelection("abc", "abc", "  ", append = false))
    }
}
```

- [ ] **Step 2: Run tests to verify compilation failure**

Run: `./gradlew :app:testDebugUnitTest --tests "com.nullptr.evernotes.editor.NoteWordCountTest" --tests "com.nullptr.evernotes.editor.SelectionMarkdownReplacerTest"`
Expected: FAIL (`Unresolved reference: NoteWordCount` / `SelectionMarkdownReplacer`).

- [ ] **Step 3: Implement `NoteWordCount.kt` and `SelectionMarkdownReplacer.kt`**

In `app/src/main/java/com/nullptr/evernotes/editor/NoteWordCount.kt`:
- Strip HTML comments `<!--[\s\S]*?-->`, HTML tags `<[^>]+>`, image syntax `!\[[^\]]*\]\([^)]*\)`, replace links `\[([^\]]*)\]\([^)]*\)` with `$1`, strip fence marker lines `(?m)^[ \t]{0,3}(?:```+|~~~+)[^\n]*$` (preserving code body lines while removing fence delimiters and language tags), strip heading/quote/list/task prefixes and thematic breaks (`---`/`***`/`___`), and strip inline emphasis tokens (`*`, `_`, `~`, `` ` ``, `==`).
- Count CJK characters (`\u4E00-\u9FFF`, `\u3400-\u4DBF`, `\uF900-\uFAFF`, `\u3040-\u30FF`, `\uAC00-\uD7AF`, plus surrogate Extension B–G codepoints `0x20000..0x2EBEF`) at `1` each, and match ASCII/Latin word tokens `[A-Za-z0-9]+(?:['’_.-][A-Za-z0-9]+)*` at `1` each.
- `countOutline(doc)` walks every node recursively regardless of `collapsed`, summing `countMarkdown(node.text) + countMarkdown(node.note) + (node.rawBlock?.let(::countMarkdown) ?: 0)`.
- `formatWordCount(count)` formats with `NumberFormat.getIntegerInstance(Locale.US).format(count.coerceAtLeast(0)) + " 字"`.

In `app/src/main/java/com/nullptr/evernotes/editor/SelectionMarkdownReplacer.kt`:
- Reject blank `selectedText` or blank `replacement` (`return null`).
- First search exact `selectedText`; if `0` occurrences found and `selectedText != selectedText.trim()`, search trimmed text. Accept only when `occurrenceCount == 1` (`indexOf` found once and not a second time); return `null` on `0` or `>= 2` matches.
- When `append == false`: replace `[matchStart, matchStart + target.length)` with `replacement.trim()`.
- When `append == true`: replace `[matchStart, matchStart + target.length)` with `"${target}\n\n${replacement.trim()}"`.

- [ ] **Step 4: Run tests to verify pass**

Run: `./gradlew :app:testDebugUnitTest --tests "com.nullptr.evernotes.editor.NoteWordCountTest" --tests "com.nullptr.evernotes.editor.SelectionMarkdownReplacerTest"`
Expected: PASS (all tests green).

- [ ] **Step 5: Commit Task 1**

```bash
git add app/src/main/java/com/nullptr/evernotes/editor/NoteWordCount.kt app/src/main/java/com/nullptr/evernotes/editor/SelectionMarkdownReplacer.kt app/src/test/java/com/nullptr/evernotes/editor/NoteWordCountTest.kt app/src/test/java/com/nullptr/evernotes/editor/SelectionMarkdownReplacerTest.kt
git commit -m "feat(editor): add Markdown/Outline word count and unique selection replacer"
```

---

### Task 2: Outliner Text Selection Replacement & Viewport/Target-Aware Focus

**Files:**
- Modify: `app/src/main/java/com/nullptr/evernotes/outliner/OutlineController.kt`
- Modify: `app/src/main/java/com/nullptr/evernotes/outliner/OutlinerEditorView.kt`
- Modify: `app/src/test/java/com/nullptr/evernotes/outliner/OutlineControllerTest.kt`
- Modify: `app/src/test/java/com/nullptr/evernotes/outliner/OutlinerEditorDragTest.kt`

**Interfaces:**
- Consumes: existing `OutlineController` state & `VisibleOutlineItem`
- Produces:
  - `data class OutlineTextSelection(val nodeId: String, val start: Int, val end: Int, val text: String)`
  - `OutlineController.currentTextSelection(): OutlineTextSelection?`
  - `OutlineController.replaceSelection(nodeId: String, start: Int, end: Int, replacement: String, append: Boolean = false): Boolean`
  - `internal fun resolveFirstVisibleEditableNodeId(visibleItems: List<VisibleOutlineItem>, visibleItemIndices: List<Int>): String?`
  - `OutlinerEditorView(..., onDoubleTapNode: (String) -> Unit = {}, onFirstVisibleEditableNodeChanged: (String?) -> Unit = {}, ...)`

- [ ] **Step 1: Write failing tests in `OutlineControllerTest.kt` and `OutlinerEditorDragTest.kt`**

Add to `OutlineControllerTest.kt`:
```kotlin
    @Test
    fun replaceSelectionCollapsesNewlinesSupportsAppendAndUndo() {
        val c = controller("- 前半 需要润色的部分 后半\n- ```kotlin\ncode()\n```")
        val n1Id = c.state.doc.roots[0].id
        val rawId = c.state.doc.roots[1].id

        assertNull(c.currentTextSelection())
        c.focusNode(n1Id, 10, 3) // reversed range covers "需要润色的部分"
        val sel = c.currentTextSelection()
        assertNotNull(sel)
        assertEquals(n1Id, sel!!.nodeId)
        assertEquals(3, sel.start)
        assertEquals(10, sel.end)
        assertEquals("需要润色的部分", sel.text)

        assertTrue(c.replaceSelection(n1Id, sel.start, sel.end, "第一行\r\n第二行", append = false))
        assertEquals("前半 第一行 第二行 后半", c.state.doc.roots[0].text)
        assertEquals(10, c.state.selectionStart) // 3 + "第一行 第二行".length
        assertTrue(c.state.dirty)

        assertTrue(c.undo())
        assertEquals("前半 需要润色的部分 后半", c.state.doc.roots[0].text)

        assertTrue(c.replaceSelection(n1Id, 3, 10, "（补充）", append = true))
        assertEquals("前半 需要润色的部分（补充） 后半", c.state.doc.roots[0].text)

        assertFalse(c.replaceSelection(rawId, 0, 2, "x", append = false))
        assertFalse(c.replaceSelection(n1Id, 3, 3, "x", append = false))
    }
```

Add to `OutlinerEditorDragTest.kt`:
```kotlin
    @Test
    fun resolveFirstVisibleEditableNodeIdSkipsRawBlocksAndSentinels() {
        val controller = OutlineController()
        controller.load("```kotlin\ncode()\n```\n- 第一行\n- 第二行")
        val items = controller.visibleItems()
        val firstEditableId = items[1].node.id

        assertEquals(firstEditableId, resolveFirstVisibleEditableNodeId(items, listOf(0, 1, 2, 3)))
        assertNull(resolveFirstVisibleEditableNodeId(items, listOf(0, 3, 4))) // 0 is rawBlock; 3,4 are footer sentinels
        assertNull(resolveFirstVisibleEditableNodeId(emptyList(), listOf(0, 1)))
    }
```

- [ ] **Step 2: Run outliner tests to verify failure**

Run: `./gradlew :app:testDebugUnitTest --tests "com.nullptr.evernotes.outliner.*"`
Expected: FAIL (`Unresolved reference: currentTextSelection`, `replaceSelection`, `resolveFirstVisibleEditableNodeId`).

- [ ] **Step 3: Implement `OutlineController` selection API and `OutlinerEditorView` double-tap/viewport hooks**

In `OutlineController.kt`:
- Add top-level `data class OutlineTextSelection(val nodeId: String, val start: Int, val end: Int, val text: String)`.
- Add `fun currentTextSelection(): OutlineTextSelection?`: find `state.focusedNodeId` node (non-`rawBlock`), normalize `start = minOf(selectionStart, selectionEnd).coerceIn(0, node.text.length)` and `end = maxOf(selectionStart, selectionEnd).coerceIn(0, node.text.length)`, slice `sub`, return `OutlineTextSelection` if `start < end && sub.isNotBlank()`, else `null`.
- Add `fun replaceSelection(nodeId: String, start: Int, end: Int, replacement: String, append: Boolean = false): Boolean`:
  - Reject if node missing or `node.rawBlock != null`.
  - Normalize `safeStart = minOf(start, end).coerceIn(0, node.text.length)`, `safeEnd = maxOf(start, end).coerceIn(0, node.text.length)`; reject if `safeStart >= safeEnd`.
  - Collapse `\r\n` / `\r` / `\n` runs in `replacement.trim()` to single `" "` (`normalized`), reject if empty.
  - `val insertPos = if (append) safeEnd else safeStart` and `val newText = if (append) node.text.substring(0, safeEnd) + normalized + node.text.substring(safeEnd) else node.text.substring(0, safeStart) + normalized + node.text.substring(safeEnd)`.
  - Call `pushStructuralUndo()`, update node text, `emitState(..., focusedNodeId = nodeId, selectionStart = insertPos + normalized.length, selectionEnd = insertPos + normalized.length, dirty = true)`, return `true`.

In `OutlinerEditorView.kt`:
- Add `internal fun resolveFirstVisibleEditableNodeId(visibleItems: List<VisibleOutlineItem>, visibleItemIndices: List<Int>): String?`: returns `visibleItemIndices.asSequence().filter { it in visibleItems.indices }.map { visibleItems[it].node }.firstOrNull { it.rawBlock == null }?.id`.
- Add `onDoubleTapNode: (String) -> Unit = {}` and `onFirstVisibleEditableNodeChanged: (String?) -> Unit = {}` to `OutlinerEditorView(...)`.
- Wire `LaunchedEffect(visibleItems, listState)` collecting `snapshotFlow { listState.layoutInfo.visibleItemsInfo.map { it.index } }.distinctUntilChanged()` (via `rememberUpdatedState(visibleItems)` so index list always resolves against fresh `visibleItems`) and calling `onFirstVisibleEditableNodeChanged(resolveFirstVisibleEditableNodeId(currentVisibleItems, indices))`.
- On readOnly `ZoomedRootHeader` title container and `OutlineRow` readOnly text container, add `pointerInput(readOnly, node.id)` with `detectTapGestures(onDoubleTap = { onDoubleTapNode(node.id) })` when `readOnly` (instead of `.clickable` when readOnly, and NOT interfering with bullet zoom tap or `OutlineRow` `!readOnly` click).
- Also ensure in `LaunchedEffect(state.focusedNodeId, state.zoomedRootId, readOnly)` that when `alreadyVisible` is true, `animateScrollToItem` does not fire — keeping the viewport completely still when entering editing at the current screen position.

- [ ] **Step 4: Run outliner tests to verify pass**

Run: `./gradlew :app:testDebugUnitTest --tests "com.nullptr.evernotes.outliner.*"`
Expected: PASS (all suites under `outliner.*` pass cleanly).

- [ ] **Step 5: Commit Task 2**

```bash
git add app/src/main/java/com/nullptr/evernotes/outliner/OutlineController.kt app/src/main/java/com/nullptr/evernotes/outliner/OutlinerEditorView.kt app/src/test/java/com/nullptr/evernotes/outliner/OutlineControllerTest.kt app/src/test/java/com/nullptr/evernotes/outliner/OutlinerEditorDragTest.kt
git commit -m "feat(outliner): add partial text selection replace and viewport/double-tap edit target"
```

---

### Task 3: RichText WebView Position Preservation, Selection Tracking, Viewer Apply & ActionMode Menu

**Files:**
- Modify: `app/src/main/java/com/nullptr/evernotes/editor/NoteEditorView.kt`
- Create: `app/src/test/java/com/nullptr/evernotes/editor/NoteEditorBridgeHelperTest.kt`

**Interfaces:**
- Consumes: existing `NoteEditorView`, `EditorContentSource.Mode`, `EditorContentSource.Decision`, `AiEditorSelection`
- Produces:
  - `data class EditorSelectionState(val hasSelection: Boolean = false, val charCount: Int = 0)`
  - `internal fun parseEditorSelectionState(body: JsonObject): EditorSelectionState`
  - `NoteEditorView.Listener.onSelectionStateChanged(state: EditorSelectionState)`
  - `NoteEditorView.Listener.onAskAiSelection()`
  - `NoteEditorView.canAskAiSelection: () -> Boolean`
  - `NoteEditorView.enterEditorPreservingPosition(decision: EditorContentSource.Decision, dark: Boolean, placeholder: String, isNewEmptyNote: Boolean)`
  - `NoteEditorView.captureSelection(): AiEditorSelection?` (now falls back to `.ProseMirror` DOM `window.getSelection()` in viewer mode with `from = -1, to = -1`)
  - `NoteEditorView.applySelectionDraftFromViewer(markdown: String, append: Boolean, dark: Boolean): Pair<String, String>?`

- [ ] **Step 1: Write failing test in `NoteEditorBridgeHelperTest.kt`**

```kotlin
class NoteEditorBridgeHelperTest {
    @Test
    fun parseEditorSelectionStateNormalizesNegativeAndEmptyPayloads() {
        val selected = parseEditorSelectionState(
            buildJsonObject {
                put("hasSelection", true)
                put("charCount", 18)
            },
        )
        assertEquals(EditorSelectionState(hasSelection = true, charCount = 18), selected)

        val inconsistentZero = parseEditorSelectionState(
            buildJsonObject {
                put("hasSelection", true)
                put("charCount", 0)
            },
        )
        assertEquals(EditorSelectionState(hasSelection = false, charCount = 0), inconsistentZero)

        val empty = parseEditorSelectionState(buildJsonObject {})
        assertEquals(EditorSelectionState(hasSelection = false, charCount = 0), empty)
    }
}
```

- [ ] **Step 2: Run editor tests to verify failure**

Run: `./gradlew :app:testDebugUnitTest --tests "com.nullptr.evernotes.editor.NoteEditorBridgeHelperTest"`
Expected: FAIL (`Unresolved reference: EditorSelectionState` / `parseEditorSelectionState`).

- [ ] **Step 3: Extend `NoteEditorView.kt` WebView SHIM, bridge methods, and `ActionMode`**

In `app/src/main/java/com/nullptr/evernotes/editor/NoteEditorView.kt`:
1. Add `data class EditorSelectionState(val hasSelection: Boolean = false, val charCount: Int = 0)` and `internal fun parseEditorSelectionState(body: JsonObject): EditorSelectionState` (returns `hasSelection = rawHas && count > 0, charCount = if (rawHas && count > 0) count else 0`).
2. Add `fun onSelectionStateChanged(state: EditorSelectionState) {}` and `fun onAskAiSelection() {}` to `NoteEditorView.Listener`, plus `var canAskAiSelection: () -> Boolean = { true }`.
3. In `dispatch(raw)`: handle `"selectionState" -> listener?.onSelectionStateChanged(parseEditorSelectionState(body))`.
4. Enhance `<head>` `SHIM` (injecting a lightweight self-contained JS module inside `<script>`):
   - Capture-phase `pointerup` and `dblclick` on `document` inside `#editor` excluding `a, button, img, input, textarea, select, .edgeever-image-node, #toolbar`: record `window.__edgenotesAnchor = { x: e.clientX, y: e.clientY, scrollTop: editorEl.scrollTop || 0, ts: Date.now() }`.
   - Helper `window.__edgenotesPlaceCaretAtAnchorOrViewport(prevScrollTop, isNewEmpty)`:
     - Immediately restore `editorEl.scrollTop = prevScrollTop` (unless `isNewEmpty`), then in `requestAnimationFrame(() => requestAnimationFrame(() => ...))` (strictly after upstream `configure()`'s single `rAF` `focus('end')`):
       - Re-apply `editorEl.scrollTop = isNewEmpty ? 0 : prevScrollTop`;
       - Locate `.ProseMirror` (`pm`);
       - If `isNewEmpty`: place collapsed Range at start of first element inside `pm` or `pm.focus({ preventScroll: true })`;
       - Else read `anchor = window.__edgenotesAnchor`; consume `window.__edgenotesAnchor = null`; if valid (`Date.now() - anchor.ts <= 5000 && Math.abs(anchor.scrollTop - prevScrollTop) < 80`) use `(anchor.x, anchor.y)` for `document.caretRangeFromPoint`, else probe `#editor.getBoundingClientRect()` at `x = rect.left + 28` and `y` in `[rect.top + 36, rect.top + 72, rect.top + 120, rect.top + rect.height * 0.35]` using `document.caretRangeFromPoint(px, py)` (falling back cleanly to first text node near viewport top inside `pm` if needed); if a Range inside `pm` is obtained, apply `sel.removeAllRanges(); sel.addRange(range)`;
       - Call `pm.focus({ preventScroll: true })` and finish with `editorEl.scrollTop = isNewEmpty ? 0 : prevScrollTop`.
   - Debounced (~80ms) `selectionchange` listener: inspect `window.getSelection()`, check non-collapsed & `.ProseMirror.contains(range.commonAncestorContainer)`, normalize collapsed text length via `text.replace(/\s+/g, ' ').trim().length`, and post `{ type: 'selectionState', hasSelection: len > 0, charCount: len }` whenever state/count changes.
   - Helper `window.__edgenotesCaptureDomSelectionFallback()`: returns JSON string `{ from: -1, to: -1, markdown: txt, text: txt }` when `window.getSelection()` is non-collapsed and strictly inside `.ProseMirror`, else `null`.
5. Add `fun enterEditorPreservingPosition(decision: EditorContentSource.Decision, dark: Boolean, placeholder: String, isNewEmptyNote: Boolean)`:
   - Encodes options JSON and document payload as base64, snapshots `prevScrollTop = editorEl.scrollTop || 0`, calls `EdgeEverEditor.configure(opts)` + `setDocumentFromJSON` / `setMarkdown`, then invokes `window.__edgenotesPlaceCaretAtAnchorOrViewport(prevScrollTop, isNewEmptyNote)`. (Never calls `focusEnd()`.)
6. Upgrade `captureSelection()`:
   - Evaluate `(EdgeEverEditor.captureSelection && EdgeEverEditor.captureSelection()) || (window.__edgenotesCaptureDomSelectionFallback && window.__edgenotesCaptureDomSelectionFallback()) || null` so both editor mode and viewer mode return non-null when text is selected.
7. Add `suspend fun applySelectionDraftFromViewer(markdown: String, append: Boolean, dark: Boolean): Pair<String, String>?`:
   - Guards `!isReady || markdown.isEmpty()` inside `suspendCancellableCoroutine`, runs an atomic JS transaction that snapshots `prevScrollTop = editorEl.scrollTop || 0`, switches TipTap in-place via `EdgeEverEditor.configure({ mode: 'editor', theme: dark ? 'dark' : 'light', locale: 'zh-CN' })` without calling `setContent` (so `pendingAiSelection` & `documentFingerprint` stay intact), calls `EdgeEverEditor.applySelectionDraft(markdown, modeValue)`, reads `{ md: getMarkdown(), json: getDocument() }` when applied, and inside `finally` immediately switches back via `EdgeEverEditor.configure({ mode: 'viewer', ... })` + restores `prevScrollTop` across current frame and double-`rAF` (reversing `configure` focus scroll). Returns `Pair(md, json)` or `null`.
8. Override both `startActionMode(callback: ActionMode.Callback)` and `startActionMode(callback: ActionMode.Callback, type: Int)`:
   - Wrap the `ActionMode.Callback` (when `callback` is `ActionMode.Callback2`, extend `ActionMode.Callback2` and override `onGetContentRect`) to inject `menu.add(Menu.NONE, MENU_ID_ASK_AI, Menu.FIRST, "询问 AI").setShowAsActionFlags(MenuItem.SHOW_AS_ACTION_ALWAYS or MenuItem.SHOW_AS_ACTION_WITH_TEXT)` when `canAskAiSelection()`, intercept `MENU_ID_ASK_AI` in `onActionItemClicked` calling `listener?.onAskAiSelection(); mode?.finish(); return true`, and forward all other callbacks.

- [ ] **Step 4: Run editor tests to verify pass**

Run: `./gradlew :app:testDebugUnitTest --tests "com.nullptr.evernotes.editor.*"`
Expected: PASS.

- [ ] **Step 5: Commit Task 3**

```bash
git add app/src/main/java/com/nullptr/evernotes/editor/NoteEditorView.kt app/src/test/java/com/nullptr/evernotes/editor/NoteEditorBridgeHelperTest.kt
git commit -m "feat(editor): preserve edit position, track selection, viewer partial apply, and Ask AI ActionMode"
```

---

### Task 4: Wire `NoteViewModel` & `NoteScreen` + End-to-End Verification & Device Install

**Files:**
- Modify: `app/src/main/java/com/nullptr/evernotes/ui/note/NoteViewModel.kt`
- Modify: `app/src/main/java/com/nullptr/evernotes/ui/note/NoteScreen.kt`
- Create: `app/src/test/java/com/nullptr/evernotes/ui/note/NoteSelectionAiSafetyTest.kt`

**Interfaces:**
- Consumes: `NoteWordCount`, `SelectionMarkdownReplacer`, `OutlineController.currentTextSelection`, `OutlineController.replaceSelection`, `resolveFirstVisibleEditableNodeId`, `NoteEditorView.enterEditorPreservingPosition`, `NoteEditorView.applySelectionDraftFromViewer`, `EditorSelectionState`
- Produces: Complete integrated UX for #1, #3, #4 in `NoteScreen` and `NoteViewModel`

- [ ] **Step 1: Write failing tests in `NoteSelectionAiSafetyTest.kt`**

```kotlin
class NoteSelectionAiSafetyTest {
    @Test
    fun resolvePartialApplyRouteSelectsSafeTargetWithoutFullDocFallback() {
        assertEquals(
            PartialApplyRoute.OutlinerPartial,
            resolvePartialApplyRoute(
                viewMode = NoteViewMode.Outliner,
                editing = true,
                hasOutlinerSelection = true,
                richSelectionFrom = 0,
                hasUniqueMarkdownMatch = false,
            ),
        )
        assertEquals(
            PartialApplyRoute.RichEditorPartial,
            resolvePartialApplyRoute(
                viewMode = NoteViewMode.RichText,
                editing = true,
                hasOutlinerSelection = false,
                richSelectionFrom = 4,
                hasUniqueMarkdownMatch = false,
            ),
        )
        assertEquals(
            PartialApplyRoute.RichViewerPartial,
            resolvePartialApplyRoute(
                viewMode = NoteViewMode.RichText,
                editing = false,
                hasOutlinerSelection = false,
                richSelectionFrom = 4,
                hasUniqueMarkdownMatch = false,
            ),
        )
        assertEquals(
            PartialApplyRoute.UniqueMarkdownFallback,
            resolvePartialApplyRoute(
                viewMode = NoteViewMode.RichText,
                editing = false,
                hasOutlinerSelection = false,
                richSelectionFrom = -1,
                hasUniqueMarkdownMatch = true,
            ),
        )
        // Partial failure when richSelectionFrom < 0 and markdown match is missing/ambiguous MUST abort, NEVER replace whole doc
        assertEquals(
            PartialApplyRoute.AbortSelectionInvalid,
            resolvePartialApplyRoute(
                viewMode = NoteViewMode.RichText,
                editing = false,
                hasOutlinerSelection = false,
                richSelectionFrom = -1,
                hasUniqueMarkdownMatch = false,
            ),
        )
    }

    @Test
    fun resolveOutlineEditTargetPrioritizesExplicitTargetOverRowZero() {
        val nodes = listOf(
            OutlineNode(id = "r0", text = "top"),
            OutlineNode(id = "r1", text = "middle"),
            OutlineNode(id = "r2", text = "bottom"),
        )
        val visible = nodes.mapIndexed { idx, n ->
            VisibleOutlineItem(n, depth = 0, parentId = null, indexInParent = idx, siblingCount = 3, hasChildren = false)
        }
        assertEquals("r2", resolveOutlineEditTarget("r2", visible, currentFocusId = "r0", zoomedRoot = null)?.id)
        assertEquals("r1", resolveOutlineEditTarget(null, visible, currentFocusId = "r1", zoomedRoot = null)?.id)
        assertEquals("r0", resolveOutlineEditTarget("missing", visible, currentFocusId = null, zoomedRoot = null)?.id)
        val leafRoot = OutlineNode(id = "leaf", text = "Leaf Title")
        assertEquals("leaf", resolveOutlineEditTarget(null, emptyList(), currentFocusId = null, zoomedRoot = leafRoot)?.id)
    }
}
```

- [ ] **Step 2: Run safety test to verify failure**

Run: `./gradlew :app:testDebugUnitTest --tests "com.nullptr.evernotes.ui.note.NoteSelectionAiSafetyTest"`
Expected: FAIL (`Unresolved reference: PartialApplyRoute` / `resolvePartialApplyRoute` / `resolveOutlineEditTarget`).

- [ ] **Step 3: Update `NoteViewModel.kt`**

In `app/src/main/java/com/nullptr/evernotes/ui/note/NoteViewModel.kt`:
1. Add package-internal helpers:
   - `internal enum class PartialApplyRoute { OutlinerPartial, RichEditorPartial, RichViewerPartial, UniqueMarkdownFallback, AbortSelectionInvalid }`
   - `internal enum class AiUndoKind { FullDoc, RichTextSelection, OutlinerSelection }`
   - `internal fun resolvePartialApplyRoute(viewMode: NoteViewMode, editing: Boolean, hasOutlinerSelection: Boolean, richSelectionFrom: Int?, hasUniqueMarkdownMatch: Boolean): PartialApplyRoute`
   - `internal fun resolveOutlineEditTarget(preferredNodeId: String?, visibleItems: List<VisibleOutlineItem>, currentFocusId: String?, zoomedRoot: OutlineNode?): OutlineNode?` (checks `preferredNodeId` in visible editable or `zoomedRoot?.id`, then `currentFocusId` in visible editable or `zoomedRoot?.id`, then first visible editable, then `zoomedRoot`).
2. Add `var liveWordCount by mutableIntStateOf(0) private set`, plus `private var wordCountJob: Job? = null`.
   - Recompute immediately in `onMemoLoaded` (`NoteWordCount.countMarkdown(...)` or `NoteWordCount.countOutline(...)`), `onOutlinerMutated` (`countOutline`), `applyExternalDocMutation`, `switchViewMode`, `save` settle; on `onEditorChange`, launch debounced (150ms) calculation on `Dispatchers.Default`.
3. Update `fun startEditing(preferredOutlineNodeId: String? = null)` and `private fun focusFirstEditableOutlineNode(preferredNodeId: String? = null)` using `resolveOutlineEditTarget(...)`.
4. Update `AiUndoSnapshot(val markdown: String, val json: String?, val kind: AiUndoKind)`.
5. Update `applyAiDraft(...)`:
   - If `selectionMode == true`: route via `resolvePartialApplyRoute(...)`.
     - `OutlinerPartial`: call `outlineController.replaceSelection(sel.nodeId, sel.start, sel.end, cleanDraft, append = mode == AiApplyMode.Append)`; if true, record `AiUndoSnapshot(prevMd, prevJson, AiUndoKind.OutlinerSelection)`, call `onOutlinerMutated()`, emit `"已应用到选中内容"` undo notice; else abort with error message.
     - `RichEditorPartial`: call `editorApplySelection(cleanDraft, mode == AiApplyMode.Append)` -> `takeSnapshot()` -> update `pendingMarkdown/Json`, `liveWordCount`, `save(postSnap)` -> emit undo notice; on `false`, ALWAYS abort with `"选区已失效，请重新选中后再试。"` (NEVER fall through to full-doc replace, even for `Append` if `selectionMode == true`).
     - `RichViewerPartial`: call `viewerApplySelection(cleanDraft, mode == AiApplyMode.Append)` -> update `savedMarkdown`, `savedJson`, `pendingMarkdown`, `pendingJson`, `liveWordCount`, and silently update `_request.value` with `EditorRequest(Mode.Viewer, EditorContentSource.resolve(Mode.Viewer, postSnap.second, postSnap.first), seq)` WITHOUT incrementing `seq` (so Room collector matches `current.decision == decision` in `pushViewer` without calling `setContent` or resetting viewer scroll) -> call `repo.saveLocal(s, memoId.value, title, postSnap.first, postSnap.second)` -> record `RichTextSelection` undo snapshot and emit undo notice.
     - `UniqueMarkdownFallback`: run `SelectionMarkdownReplacer.replaceUniqueSelection(prevMd, selText, cleanDraft, append = mode == AiApplyMode.Append)`; if non-null, save `FullDoc` undo snapshot + `repo.saveLocal(..., contentJson = null)` + `applyExternalDocMutation`; if null, abort with message `"选区包含复杂格式或正文存在多处相同内容，请进入编辑态或扩大选区后再试。"` and NEVER replace full document.
     - `AbortSelectionInvalid`: abort immediately with clear message, NEVER replace full document.
6. Update `undoLastAiApply`: handle `AiUndoKind.OutlinerSelection` (`outlineController.undo()` + `onOutlinerMutated()`) cleanly alongside `RichTextSelection` and `FullDoc`.

- [ ] **Step 4: Update `NoteScreen.kt`**

In `app/src/main/java/com/nullptr/evernotes/ui/note/NoteScreen.kt`:
1. Add state: `var richSelectionState by remember { mutableStateOf(EditorSelectionState()) }`, `var firstVisibleOutlineNodeId by remember { mutableStateOf<String?>(null) }`, `var aiSheetOutlinerSelection by remember { mutableStateOf<OutlineTextSelection?>(null) }`. Clear `richSelectionState` on view-mode switch and note leave.
2. In `LaunchedEffect(request?.seq, ready)`:
   - When `req.mode == Mode.Editor`, call `view.enterEditorPreservingPosition(req.decision, dark, "开始输入…", isNewEmptyNote = memo?.contentMarkdown.isNullOrBlank())` and `view.requestFocus()` (remove `view.focusEnd()`); keep `view.setThemeStyle(editorTheme)` and `view.setNoteFont(...)` applied before/after cleanly.
   - When `req.mode == Mode.Viewer`, keep `view.configure` + `view.setThemeStyle` + `view.setNoteFont` + `view.setContent`.
3. Update `NoteEditorView` factory listener & `canAskAiSelection`:
   - `canAskAiSelection = { val m = currentVm.memo; m != null && !m.isDeleted && currentVm.currentSession != null }`
   - `onSelectionStateChanged = { state -> richSelectionState = state }`
   - `onAskAiSelection = { openAiAssistant(preferSelection = true) }`
4. Update `openAiAssistant(preferSelection: Boolean = false)`:
   - If `vm.viewMode == NoteViewMode.Outliner && vm.editing`: capture `val outSel = vm.outlineController.currentTextSelection()`, store `aiSheetOutlinerSelection = outSel`, synthesize `aiSheetSelection = outSel?.let { AiEditorSelection(from = it.start, to = it.end, markdown = it.text, text = it.text) }`.
   - Else: `aiSheetOutlinerSelection = null`, capture `val sel = if (vm.viewMode == NoteViewMode.RichText) editorView?.captureSelection() else null` (note: capture in BOTH editing & viewer RichText!).
   - Pass `outlinerSelection = aiSheetOutlinerSelection` & `richSelection = aiSheetSelection` and `viewerApplySelection = { draft, append -> if (vm.viewMode == NoteViewMode.RichText) editorView?.applySelectionDraftFromViewer(draft, append, dark) else null }` into `vm.applyAiDraft(...)`.
5. Word count display:
   - Compute `val displayedWordCount = remember(vm.viewMode, vm.liveWordCount, vm.outlineState.doc) { if (vm.viewMode == NoteViewMode.RichText) vm.liveWordCount else NoteWordCount.countOutline(vm.outlineState.doc) }` and `val wordCountLabel = remember(displayedWordCount) { NoteWordCount.formatWordCount(displayedWordCount) }`.
   - In `!vm.editing && memo != null`: include `wordCountLabel` in `meta = listOfNotNull(formatRelative(...), wordCountLabel, vm.readOnlyReason).joinToString(" · ")`.
   - In `vm.editing`: pass `wordCountText = wordCountLabel` into `NoteMetadataChips` where chips sit inside `Row(Modifier.weight(1f).horizontalScroll(...))` and `wordCountText` is pinned at the trailing end with `16.dp` end padding and tabular/muted typography.
6. Outliner focus wiring:
   - Pass `onDoubleTapNode = { nodeId -> if (!currentVm.editing && currentVm.readOnlyReason == null) currentVm.startEditing(preferredOutlineNodeId = nodeId) }` and `onFirstVisibleEditableNodeChanged = { firstVisibleOutlineNodeId = it }` to `OutlinerEditorView`.
   - In TopAppBar Edit button (`IconButton(onClick = ...)`): pass `vm.startEditing(preferredOutlineNodeId = if (vm.viewMode == NoteViewMode.Outliner) firstVisibleOutlineNodeId else null)`.
   - In Outliner blank-area double-tap wrapper: pass `firstVisibleOutlineNodeId` too.
7. Floating `"✨ 询问 AI · N 字"` pill inside `Box(Modifier.fillMaxWidth().weight(1f))`:
   - Derive `val activeOutlineSel = remember(vm.viewMode, vm.editing, vm.outlineState) { if (vm.viewMode == NoteViewMode.Outliner && vm.editing) vm.outlineController.currentTextSelection() else null }`.
   - `val floatingSelectionCount = when { vm.viewMode == NoteViewMode.RichText && richSelectionState.hasSelection -> richSelectionState.charCount; activeOutlineSel != null -> activeOutlineSel.text.length; else -> 0 }`.
   - When `floatingSelectionCount > 0 && memo != null && !isTrashed && vm.currentSession != null && !openingAi`, show `AnimatedVisibility` at `Alignment.BottomEnd` (or `BottomCenter`) padded `bottom = if (vm.editing) 64.dp else 20.dp, end = 16.dp` above the bottom toolbar so it never covers the keyboard bar, triggering `openAiAssistant(preferSelection = true)`.

- [ ] **Step 5: Run full unit tests, APK builds, submodule check & install on device**

Run:
```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease && echo "submodule=[$(git status --short third_party/edgeever)]"
```
Expected: `BUILD SUCCESSFUL`, 0 test failures/errors/skipped, `submodule=[]`.

Then install and verify on phone:
```bash
adb -s <device-serial> install -r app/build/outputs/apk/release/app-release.apk && adb -s <device-serial> shell am force-stop com.nullptr.evernotes && adb -s <device-serial> shell am start -n com.nullptr.evernotes/.MainActivity && sleep 2 && adb -s <device-serial> shell pidof com.nullptr.evernotes && adb -s <device-serial> logcat -d -t 50 AndroidRuntime:E *:S
```
Expected: `Success`, valid PID printed, zero `AndroidRuntime:E` crashes.

- [ ] **Step 6: Commit Task 4**

```bash
git add app/src/main/java/com/nullptr/evernotes/ui/note/NoteViewModel.kt app/src/main/java/com/nullptr/evernotes/ui/note/NoteScreen.kt app/src/test/java/com/nullptr/evernotes/ui/note/NoteSelectionAiSafetyTest.kt
git commit -m "feat(note): wire position-preserving edit, live word count, and selection-triggered Ask AI"
```
