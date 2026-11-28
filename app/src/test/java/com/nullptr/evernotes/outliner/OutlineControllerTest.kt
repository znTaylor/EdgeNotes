package com.nullptr.evernotes.outliner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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

    @Test
    fun setTaskStateAndEnsureVisibleFollowPreFlightRulings() {
        val c = controller("- A\n  - A1\n    - A1a\n- B\n  - B1")
        val aId = c.state.doc.roots[0].id
        val a1Id = c.state.doc.roots[0].children[0].id
        val a1aId = c.state.doc.roots[0].children[0].children[0].id
        val bId = c.state.doc.roots[1].id
        val b1Id = c.state.doc.roots[1].children[0].id

        // setTaskState marks dirty and pushes undo only when state changes
        c.setTaskState(b1Id, OutlineTaskState.None)
        assertFalse(c.state.dirty)
        assertFalse(c.state.canUndo)

        c.setTaskState(b1Id, OutlineTaskState.Checked)
        assertTrue(c.state.dirty)
        assertTrue(c.state.canUndo)
        assertEquals(OutlineTaskState.Checked, c.state.doc.roots[1].children[0].taskState)
        assertTrue(c.undo())
        assertEquals(OutlineTaskState.None, c.state.doc.roots[1].children[0].taskState)

        c.markSaved()
        assertFalse(c.state.dirty)

        // Collapse A1 and zoom into A; ensureVisible on A1a keeps zoomedRootId == aId and dirty == false
        c.toggleCollapse(a1Id)
        c.zoomTo(aId)
        c.ensureVisible(a1aId)
        assertEquals(aId, c.state.zoomedRootId)
        assertFalse(c.state.doc.roots[0].children[0].collapsed)
        assertFalse(c.state.dirty)

        // ensureVisible on B1 (outside zoomed subtree A) resets zoomedRootId = null without dirtying
        c.toggleCollapse(bId)
        c.ensureVisible(b1Id)
        assertNull(c.state.zoomedRootId)
        assertFalse(c.state.doc.roots[1].collapsed)
        assertFalse(c.state.dirty)
    }

    @Test
    fun wrapSelectionCycleHeadingSearchAndDragReorderWork() {
        val c = controller("- hello world\n- second\n  - child")
        val firstId = c.state.doc.roots[0].id
        val secondId = c.state.doc.roots[1].id
        val childId = c.state.doc.roots[1].children[0].id

        c.focusNode(firstId, 6, 11)
        val newSel = c.wrapSelection(firstId, "**")
        assertEquals(6 to 15, newSel)
        assertEquals("hello **world**", c.state.doc.roots[0].text)

        c.cycleHeading(firstId)
        assertEquals(1, c.state.doc.roots[0].headingLevel)
        c.cycleHeading(firstId)
        c.cycleHeading(firstId)
        c.cycleHeading(firstId)
        assertEquals(0, c.state.doc.roots[0].headingLevel)

        // Collapse second node, verify search matches & reveals it in visibleItems
        c.toggleCollapse(secondId)
        assertEquals(listOf(firstId, secondId), c.visibleItems().map { it.node.id })
        assertEquals(listOf(childId), c.matchingNodeIds("child"))
        assertEquals(listOf(firstId, secondId, childId), c.visibleItems("child").map { it.node.id })
        assertTrue(c.visibleItems("child").last().matchedSearch)

        // Drag first node to become child of second (at visible index 2 after second, depth 1)
        c.expandAll()
        assertTrue(c.dragMove(sourceId = firstId, targetVisibleIndex = 2, targetDepth = 1))
        assertEquals(1, c.state.doc.roots.size)
        assertEquals(listOf(firstId, childId), c.state.doc.roots[0].children.map { it.id })
    }

    @Test
    fun collapseToLevel1AndZoomToKeepFocusedNodeVisibleWithoutDirtying() {
        val c = controller("- A\n  - A1\n    - A1a\n- B\n  - B1")
        val aId = c.state.doc.roots[0].id
        val a1Id = c.state.doc.roots[0].children[0].id
        val a1aId = c.state.doc.roots[0].children[0].children[0].id
        val bId = c.state.doc.roots[1].id
        val b1Id = c.state.doc.roots[1].children[0].id

        // Focus deep inside A; collapseToLevel1 moves focus up to A (0..0) without dirtying
        c.focusNode(a1aId, 1, 2)
        c.collapseToLevel1()
        assertEquals(aId, c.state.focusedNodeId)
        assertEquals(0, c.state.selectionStart)
        assertEquals(0, c.state.selectionEnd)
        assertFalse(c.state.dirty)

        // Expand all, focus A (outside B's subtree), zoomTo(B) moves focus to B's first visible non-raw child B1
        c.expandAll()
        c.focusNode(aId, 0, 1)
        c.zoomTo(bId)
        assertEquals(bId, c.state.zoomedRootId)
        assertEquals(b1Id, c.state.focusedNodeId)
        assertEquals(0, c.state.selectionStart)
        assertEquals(0, c.state.selectionEnd)
        assertFalse(c.state.dirty)

        // zoomTo a leaf node keeps/focuses the leaf node itself so its zoomed header is editable without dirtying
        c.zoomTo(b1Id)
        assertEquals(b1Id, c.state.zoomedRootId)
        assertEquals(b1Id, c.state.focusedNodeId)
        assertEquals(0, c.state.selectionStart)
        assertEquals(0, c.state.selectionEnd)
        assertFalse(c.state.dirty)

        // When focus is already a strict descendant of the zoom target (e.g. A1a inside A), zoomTo(A) keeps it
        c.zoomTo(null)
        c.focusNode(a1aId, 1, 1)
        c.zoomTo(aId)
        assertEquals(a1aId, c.state.focusedNodeId)
        assertEquals(1, c.state.selectionStart)
        assertFalse(c.state.dirty)

        // Zoomed collapseToLevel1 collapses level-1 children under zoomed root and clamps focus to A1
        c.collapseToLevel1()
        assertEquals(a1Id, c.state.focusedNodeId)
        assertEquals(0, c.state.selectionStart)
        assertFalse(c.state.dirty)
    }

    @Test
    fun backspaceAtStartGuardsSoleChildOfZoomedRoot() {
        val c = controller("- Parent\n  - ")
        val parentId = c.state.doc.roots[0].id
        val soleChildId = c.state.doc.roots[0].children[0].id

        c.zoomTo(parentId)
        assertEquals(listOf(soleChildId), c.visibleItems().map { it.node.id })

        c.backspaceAtStart(soleChildId)

        assertEquals(1, c.state.doc.roots[0].children.size)
        assertEquals(listOf(soleChildId), c.visibleItems().map { it.node.id })
        assertEquals(soleChildId, c.state.focusedNodeId)
        assertFalse(c.state.dirty)
    }

    @Test
    fun zoomedLeafRootSupportsEditingEnterCreatesChildAndGuardsStructure() {
        val c = controller("- A\n  - B\n- Leaf")
        val aId = c.state.doc.roots[0].id
        val leafId = c.state.doc.roots[1].id

        c.focusNode(aId, 0, 0)
        c.zoomTo(leafId)
        assertEquals(leafId, c.state.zoomedRootId)
        assertEquals(leafId, c.state.focusedNodeId)
        assertEquals(4, c.state.selectionStart)
        assertEquals(4, c.state.selectionEnd)
        assertFalse(c.state.dirty)
        assertEquals(leafId, c.zoomedRootNode()?.id)

        // Structural moves/indent/outdent and backspaceAtStart are all disabled for zoomedRootId
        assertFalse(c.canIndent(leafId))
        assertFalse(c.indent(leafId))
        assertFalse(c.canOutdent(leafId))
        assertFalse(c.outdent(leafId))
        assertFalse(c.canMoveUp(leafId))
        assertFalse(c.moveUp(leafId))
        assertFalse(c.canMoveDown(leafId))
        assertFalse(c.moveDown(leafId))
        c.backspaceAtStart(leafId)
        assertEquals(2, c.state.doc.roots.size)
        assertEquals(leafId, c.state.zoomedRootId)
        assertFalse(c.state.dirty)

        // Typing on zoomed root title updates it; empty title + backspace still does not delete or exit zoom
        c.updateText(leafId, "")
        c.backspaceAtStart(leafId)
        assertEquals(2, c.state.doc.roots.size)
        assertEquals(leafId, c.state.zoomedRootId)

        c.updateText(leafId, "叶子标题")
        assertEquals("叶子标题", c.zoomedRootNode()?.text)

        // Pressing Enter at end of zoomed root creates an empty first child and focuses it
        c.enterAt(leafId, cursorOffset = 4)
        val firstChildId = c.state.doc.roots[1].children.single().id
        assertFalse(c.state.doc.roots[1].collapsed)
        assertEquals(firstChildId, c.state.focusedNodeId)
        assertEquals(0, c.state.selectionStart)
        assertEquals(0, c.state.selectionEnd)
        assertEquals("", c.state.doc.roots[1].children.single().text)
        assertTrue(c.state.dirty)

        // Undo removes the newly inserted child and restores focus on zoomed leaf
        assertTrue(c.undo())
        assertTrue(c.state.doc.roots[1].children.isEmpty())
        assertEquals(leafId, c.state.focusedNodeId)

        // Mid-line Enter splits suffix into new first child
        c.enterAt(leafId, cursorOffset = 2)
        val splitChild = c.state.doc.roots[1].children.single()
        assertEquals("叶子", c.state.doc.roots[1].text)
        assertEquals("标题", splitChild.text)
        assertEquals(splitChild.id, c.state.focusedNodeId)

        // addChild appends a subsequent child and focuses it
        val secondChildId = c.addChild(leafId)
        assertEquals(listOf(splitChild.id, secondChildId), c.state.doc.roots[1].children.map { it.id })
        assertEquals(secondChildId, c.state.focusedNodeId)
    }

    @Test
    fun replaceSelectionCollapsesNewlinesSupportsAppendAndUndo() {
        val c = controller("- 前半 需要润色的部分 后半\n```kotlin\ncode()\n```")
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
}
