package com.nullptr.evernotes.ui.note

import com.nullptr.evernotes.outliner.OutlineNode
import com.nullptr.evernotes.outliner.VisibleOutlineItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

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
    fun resolvePartialApplyRouteAbortsAcrossInvalidOutlinerMindMapAndNullSelection() {
        assertEquals(
            PartialApplyRoute.AbortSelectionInvalid,
            resolvePartialApplyRoute(
                viewMode = NoteViewMode.Outliner,
                editing = true,
                hasOutlinerSelection = false,
                richSelectionFrom = 0,
                hasUniqueMarkdownMatch = true,
            ),
        )
        assertEquals(
            PartialApplyRoute.AbortSelectionInvalid,
            resolvePartialApplyRoute(
                viewMode = NoteViewMode.Outliner,
                editing = false,
                hasOutlinerSelection = true,
                richSelectionFrom = null,
                hasUniqueMarkdownMatch = true,
            ),
        )
        assertEquals(
            PartialApplyRoute.AbortSelectionInvalid,
            resolvePartialApplyRoute(
                viewMode = NoteViewMode.MindMap,
                editing = false,
                hasOutlinerSelection = true,
                richSelectionFrom = 2,
                hasUniqueMarkdownMatch = true,
            ),
        )
        assertEquals(
            PartialApplyRoute.AbortSelectionInvalid,
            resolvePartialApplyRoute(
                viewMode = NoteViewMode.RichText,
                editing = true,
                hasOutlinerSelection = false,
                richSelectionFrom = null,
                hasUniqueMarkdownMatch = true,
            ),
        )
        assertEquals(
            PartialApplyRoute.AbortSelectionInvalid,
            resolvePartialApplyRoute(
                viewMode = NoteViewMode.RichText,
                editing = true,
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

    @Test
    fun resolveOutlineEditTargetSkipsRawBlocksAndSupportsZoomedRootTarget() {
        val raw = OutlineNode(id = "raw0", rawBlock = "```kotlin\nval x = 1\n```")
        val editable = OutlineNode(id = "ed1", text = "Editable")
        val zoomed = OutlineNode(id = "zoom", text = "Zoomed Header")
        val visible = listOf(
            VisibleOutlineItem(raw, depth = 0, parentId = null, indexInParent = 0, siblingCount = 2, hasChildren = false),
            VisibleOutlineItem(editable, depth = 0, parentId = null, indexInParent = 1, siblingCount = 2, hasChildren = false),
        )
        assertEquals("ed1", resolveOutlineEditTarget("raw0", visible, currentFocusId = null, zoomedRoot = zoomed)?.id)
        assertEquals("zoom", resolveOutlineEditTarget("zoom", visible, currentFocusId = "ed1", zoomedRoot = zoomed)?.id)
        assertEquals("ed1", resolveOutlineEditTarget(null, visible, currentFocusId = "raw0", zoomedRoot = zoomed)?.id)

        val onlyRaw = listOf(
            VisibleOutlineItem(raw, depth = 0, parentId = null, indexInParent = 0, siblingCount = 1, hasChildren = false),
        )
        assertNull(resolveOutlineEditTarget(null, onlyRaw, currentFocusId = null, zoomedRoot = null))
    }
}
