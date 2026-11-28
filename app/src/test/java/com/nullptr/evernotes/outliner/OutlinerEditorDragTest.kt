package com.nullptr.evernotes.outliner

import androidx.compose.foundation.lazy.LazyListItemInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OutlinerEditorDragTest {
    private data class FakeLazyItemInfo(
        override val index: Int,
        override val key: Any,
        override val offset: Int,
        override val size: Int,
    ) : LazyListItemInfo

    private fun fakeInfos(items: List<VisibleOutlineItem>, rowHeight: Int = 100): List<LazyListItemInfo> =
        items.mapIndexed { index, item ->
            FakeLazyItemInfo(
                index = index,
                key = item.node.id,
                offset = index * rowHeight,
                size = rowHeight,
            )
        }

    private fun subtreeEnd(items: List<VisibleOutlineItem>, selfIndex: Int): Int {
        val depth = items[selfIndex].depth
        var end = selfIndex
        while (end + 1 < items.size && items[end + 1].depth > depth) {
            end++
        }
        return end
    }

    @Test
    fun dragOutdentWithFollowingSiblingsAlignsIndicatorAfterAncestorSubtree() {
        val md = """
            - A
              - A1
              - A2
                - A2a
              - A3
                - A3a
            - B
        """.trimIndent()
        var seq = 0
        val controller = OutlineController(md, idGenerator = { "n${++seq}" })
        val items = controller.visibleItems()
        val a2Index = items.indexOfFirst { it.node.text == "A2" }
        val a2Id = items[a2Index].node.id
        val a2End = subtreeEnd(items, a2Index)
        val depthStepPx = 56f

        // Hover near/below A2 (e.g., bottom half of A2 -> rawSlot = a2Index + 1) while dragging left to depth 0.
        val placement = computeDragPlacement(
            items = items,
            selfIndex = a2Index,
            subtreeEndIndex = a2End,
            initialDepth = items[a2Index].depth,
            pointerYInList = a2Index * 100f + 75f,
            totalDragX = -depthStepPx,
            depthStepPx = depthStepPx,
            visibleInfos = fakeInfos(items),
            viewportHeight = 1000f,
        )

        assertEquals(0, placement.targetDepth)
        assertEquals(6, placement.indicatorSlot)
        // B is at visible index 6 (offset 600f); outdenting A2 places it immediately after A's subtree (right above B).
        assertEquals(600f, placement.indicatorYInList, 0.01f)

        assertTrue(controller.dragMove(a2Id, placement.targetVisibleIndex, placement.targetDepth))
        val after = controller.visibleItems()
        assertEquals(
            listOf("A", "A1", "A3", "A3a", "A2", "A2a", "B"),
            after.map { it.node.text },
        )
        assertEquals(0, after.first { it.node.text == "A2" }.depth)
    }

    @Test
    fun dragOutdentLastChildAlignsIndicatorImmediatelyBelowOwnSubtree() {
        val md = """
            - A
              - A1
              - A2
                - A2a
            - B
        """.trimIndent()
        var seq = 0
        val controller = OutlineController(md, idGenerator = { "n${++seq}" })
        val items = controller.visibleItems()
        val a2Index = items.indexOfFirst { it.node.text == "A2" }
        val a2Id = items[a2Index].node.id
        val a2End = subtreeEnd(items, a2Index)
        val depthStepPx = 56f

        val placement = computeDragPlacement(
            items = items,
            selfIndex = a2Index,
            subtreeEndIndex = a2End,
            initialDepth = items[a2Index].depth,
            pointerYInList = a2Index * 100f + 80f,
            totalDragX = -depthStepPx,
            depthStepPx = depthStepPx,
            visibleInfos = fakeInfos(items),
            viewportHeight = 1000f,
        )

        assertEquals(0, placement.targetDepth)
        assertEquals(4, placement.indicatorSlot)
        // B is at index 4 (offset 400f), right after A2a.
        assertEquals(400f, placement.indicatorYInList, 0.01f)

        assertTrue(controller.dragMove(a2Id, placement.targetVisibleIndex, placement.targetDepth))
        val after = controller.visibleItems()
        assertEquals(
            listOf("A", "A1", "A2", "A2a", "B"),
            after.map { it.node.text },
        )
        assertEquals(0, after.first { it.node.text == "A2" }.depth)
    }

    @Test
    fun dragOutdentLastChildAtDocumentEndAlignsIndicatorAtBottom() {
        val md = """
            - A
              - A1
              - A2
                - A2a
        """.trimIndent()
        var seq = 0
        val controller = OutlineController(md, idGenerator = { "n${++seq}" })
        val items = controller.visibleItems()
        val a2Index = items.indexOfFirst { it.node.text == "A2" }
        val a2Id = items[a2Index].node.id
        val a2End = subtreeEnd(items, a2Index)
        val depthStepPx = 56f

        val placement = computeDragPlacement(
            items = items,
            selfIndex = a2Index,
            subtreeEndIndex = a2End,
            initialDepth = items[a2Index].depth,
            pointerYInList = (a2End + 1) * 100f,
            totalDragX = -depthStepPx,
            depthStepPx = depthStepPx,
            visibleInfos = fakeInfos(items),
            viewportHeight = 1000f,
        )

        assertEquals(0, placement.targetDepth)
        assertEquals(4, placement.indicatorSlot)
        assertEquals(400f, placement.indicatorYInList, 0.01f)

        assertTrue(controller.dragMove(a2Id, placement.targetVisibleIndex, placement.targetDepth))
        val after = controller.visibleItems()
        assertEquals(listOf("A", "A1", "A2", "A2a"), after.map { it.node.text })
        assertEquals(0, after.first { it.node.text == "A2" }.depth)
    }

    @Test
    fun dragGrandchildOutdentOneOrTwoLevelsAndIndentAlignCorrectly() {
        val md = """
            - A
              - A1
              - A2
                - A2a
              - A3
            - B
        """.trimIndent()
        var seq = 0
        val controller = OutlineController(md, idGenerator = { "n${++seq}" })
        val items = controller.visibleItems()
        val a2aIndex = items.indexOfFirst { it.node.text == "A2a" }
        val a2aId = items[a2aIndex].node.id
        val a2aEnd = subtreeEnd(items, a2aIndex)
        val depthStepPx = 56f

        // Outdent 1 level (depth 2 -> depth 1): A2a becomes sibling right after A2 (before A3 at index 4, offset 400f)
        val outdentOne = computeDragPlacement(
            items = items,
            selfIndex = a2aIndex,
            subtreeEndIndex = a2aEnd,
            initialDepth = 2,
            pointerYInList = a2aIndex * 100f + 70f,
            totalDragX = -depthStepPx,
            depthStepPx = depthStepPx,
            visibleInfos = fakeInfos(items),
            viewportHeight = 1000f,
        )
        assertEquals(1, outdentOne.targetDepth)
        assertEquals(4, outdentOne.indicatorSlot)
        assertEquals(400f, outdentOne.indicatorYInList, 0.01f)

        // Outdent 2 levels (depth 2 -> depth 0): A2a becomes sibling after A (before B at index 5, offset 500f)
        val outdentTwo = computeDragPlacement(
            items = items,
            selfIndex = a2aIndex,
            subtreeEndIndex = a2aEnd,
            initialDepth = 2,
            pointerYInList = a2aIndex * 100f + 70f,
            totalDragX = -2 * depthStepPx,
            depthStepPx = depthStepPx,
            visibleInfos = fakeInfos(items),
            viewportHeight = 1000f,
        )
        assertEquals(0, outdentTwo.targetDepth)
        assertEquals(5, outdentTwo.indicatorSlot)
        assertEquals(500f, outdentTwo.indicatorYInList, 0.01f)

        assertTrue(controller.dragMove(a2aId, outdentTwo.targetVisibleIndex, outdentTwo.targetDepth))
        val after = controller.visibleItems()
        assertEquals(listOf("A", "A1", "A2", "A3", "A2a", "B"), after.map { it.node.text })
        assertEquals(0, after.first { it.node.text == "A2a" }.depth)
    }

    @Test
    fun dragIndentUnderPrecedingSiblingKeepsIndicatorAtSelfIndex() {
        val md = """
            - A
              - A1
              - A2
            - B
        """.trimIndent()
        var seq = 0
        val controller = OutlineController(md, idGenerator = { "n${++seq}" })
        val items = controller.visibleItems()
        val a2Index = items.indexOfFirst { it.node.text == "A2" }
        val a2Id = items[a2Index].node.id
        val depthStepPx = 56f

        val indent = computeDragPlacement(
            items = items,
            selfIndex = a2Index,
            subtreeEndIndex = a2Index,
            initialDepth = 1,
            pointerYInList = a2Index * 100f + 70f,
            totalDragX = depthStepPx,
            depthStepPx = depthStepPx,
            visibleInfos = fakeInfos(items),
            viewportHeight = 1000f,
        )
        assertEquals(2, indent.targetDepth)
        assertEquals(a2Index, indent.indicatorSlot)
        assertEquals(a2Index * 100f, indent.indicatorYInList, 0.01f)

        assertTrue(controller.dragMove(a2Id, indent.targetVisibleIndex, indent.targetDepth))
        val after = controller.visibleItems()
        assertEquals(listOf("A", "A1", "A2", "B"), after.map { it.node.text })
        assertEquals(2, after.first { it.node.text == "A2" }.depth)
    }

    @Test
    fun dragDownAcrossParentIntoSiblingSubtreeAlignsIndicatorAfterSiblingSubtree() {
        val md = """
            - A
              - A1
            - B
              - B1
        """.trimIndent()
        var seq = 0
        val controller = OutlineController(md, idGenerator = { "n${++seq}" })
        val items = controller.visibleItems()
        val aId = items[0].node.id
        val depthStepPx = 56f

        // Drag A (depth 0) down between B (index 2) and B1 (index 3) while keeping depth 0 -> lands after B1 (index 4).
        val placement = computeDragPlacement(
            items = items,
            selfIndex = 0,
            subtreeEndIndex = 1,
            initialDepth = 0,
            pointerYInList = 280f, // rawSlot = 3 (between B and B1)
            totalDragX = 0f,
            depthStepPx = depthStepPx,
            visibleInfos = fakeInfos(items),
            viewportHeight = 1000f,
        )
        assertEquals(0, placement.targetDepth)
        assertEquals(4, placement.indicatorSlot)
        assertEquals(400f, placement.indicatorYInList, 0.01f)

        assertTrue(controller.dragMove(aId, placement.targetVisibleIndex, placement.targetDepth))
        assertEquals(listOf("B", "B1", "A", "A1"), controller.visibleItems().map { it.node.text })
    }

    @Test
    fun outlinerFocusTransitionRequestsFocusOnInitialEditableAndReadOnlyToEditable() {
        // Opening new Outliner note or switching RichText(editing) -> Outliner with pre-focused node
        val initialEditable = resolveOutlinerFocusTransition(
            readOnly = false,
            wasReadOnly = true,
            targetId = "n1",
            isTargetEditable = true,
            lastObservedFocusId = null,
            activeNoteNodeId = null,
            currentPendingFocusNodeId = null,
        )
        assertEquals("n1", initialEditable.nextPendingFocusNodeId)
        assertEquals("n1", initialEditable.nextLastObservedFocusId)
        assertFalse(initialEditable.nextWasReadOnly)

        // MindMap jump -> Outliner readOnly mode stores observed focus without requesting main-field focus
        val whileReadOnly = resolveOutlinerFocusTransition(
            readOnly = true,
            wasReadOnly = true,
            targetId = "n2",
            isTargetEditable = true,
            lastObservedFocusId = null,
            activeNoteNodeId = null,
            currentPendingFocusNodeId = null,
        )
        assertNull(whileReadOnly.nextPendingFocusNodeId)
        assertEquals("n2", whileReadOnly.nextLastObservedFocusId)
        assertTrue(whileReadOnly.nextWasReadOnly)
        assertTrue(whileReadOnly.clearActiveNote)

        // Tapping Edit after readOnly pass with unchanged focusedNodeId ("n2") must request focus
        val transitionToEditable = resolveOutlinerFocusTransition(
            readOnly = false,
            wasReadOnly = whileReadOnly.nextWasReadOnly,
            targetId = "n2",
            isTargetEditable = true,
            lastObservedFocusId = whileReadOnly.nextLastObservedFocusId,
            activeNoteNodeId = null,
            currentPendingFocusNodeId = null,
        )
        assertEquals("n2", transitionToEditable.nextPendingFocusNodeId)
        assertFalse(transitionToEditable.nextWasReadOnly)

        // Guard: sub-note edit active on same node does not steal main-field focus
        val subNoteGuard = resolveOutlinerFocusTransition(
            readOnly = false,
            wasReadOnly = false,
            targetId = "n2",
            isTargetEditable = true,
            lastObservedFocusId = "n1",
            activeNoteNodeId = "n2",
            currentPendingFocusNodeId = null,
        )
        assertNull(subNoteGuard.nextPendingFocusNodeId)

        // Guard: rawBlock node never receives main-field focus request
        val rawGuard = resolveOutlinerFocusTransition(
            readOnly = false,
            wasReadOnly = true,
            targetId = "raw1",
            isTargetEditable = false,
            lastObservedFocusId = null,
            activeNoteNodeId = null,
            currentPendingFocusNodeId = "n1",
        )
        assertNull(rawGuard.nextPendingFocusNodeId)

        // Zooming into/out of an already-focused node re-requests focus for the newly mounted header/row
        val zoomRemount = resolveOutlinerFocusTransition(
            readOnly = false,
            wasReadOnly = false,
            targetId = "n2",
            isTargetEditable = true,
            lastObservedFocusId = "n2",
            activeNoteNodeId = "n2",
            currentPendingFocusNodeId = null,
            zoomChanged = true,
        )
        assertEquals("n2", zoomRemount.nextPendingFocusNodeId)
        assertTrue(zoomRemount.clearActiveNote)
    }

    @Test
    fun verticalTreeGuideGeometryClearsFixedDragGutterAndChildCollapseSlots() {
        val fixedDragEnd = ROW_START_PAD_DP + DRAG_HANDLE_WIDTH_DP
        for (level in 0..4) {
            val editableGuideX = outlineBulletCenterDp(level, canDrag = true)
            val nextCollapseStartEditable = outlineCollapseStartDp(level + 1, canDrag = true)
            assertTrue("Guide $level must stay right of fixed drag handle", editableGuideX > fixedDragEnd)
            assertTrue(
                "Guide $level ($editableGuideX) must stay strictly left of child collapse slot ($nextCollapseStartEditable)",
                editableGuideX < nextCollapseStartEditable,
            )
            assertEquals(editableGuideX, outlineDragDropDotOffsetDp(level))

            val readOnlyGuideX = outlineBulletCenterDp(level, canDrag = false)
            val nextCollapseStartReadOnly = outlineCollapseStartDp(level + 1, canDrag = false)
            assertTrue(
                "Read-only guide $level ($readOnlyGuideX) must stay strictly left of child collapse slot ($nextCollapseStartReadOnly)",
                readOnlyGuideX < nextCollapseStartReadOnly,
            )
        }
    }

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
}
