package com.nullptr.evernotes.outliner

import com.nullptr.evernotes.i18n.AppI18n
import java.util.UUID

/**
 * Single breadcrumb entry for zoomed subtree navigation.
 */
data class BreadcrumbItem(
    val nodeId: String?,
    val label: String,
)

/**
 * Undo/redo snapshot capturing tree structure and active focus/zoom context.
 */
data class OutlineSnapshot(
    val doc: OutlineDocument,
    val focusedNodeId: String?,
    val zoomedRootId: String?,
)

/**
 * Immutable UI-facing state emitted by [OutlineController].
 */
data class OutlineState(
    val doc: OutlineDocument,
    val focusedNodeId: String? = null,
    val selectionStart: Int = 0,
    val selectionEnd: Int = 0,
    val zoomedRootId: String? = null,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val dirty: Boolean = false,
    val revision: Int = 0,
)

/**
 * Normalized non-blank text selection range inside a single editable [OutlineNode].
 */
data class OutlineTextSelection(
    val nodeId: String,
    val start: Int,
    val end: Int,
    val text: String,
)

/**
 * Pure Kotlin Mubu-style outliner state machine with 80-step undo/redo,
 * typing coalescing, zoomed subtree breadcrumbs, and atomic drag reorder.
 */
class OutlineController(
    initialMarkdown: String = "",
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
    private val maxUndoSteps: Int = 80,
    private val typingCoalesceMs: Long = 600L,
) {
    private enum class EditKind {
        Text,
        Note,
    }

    private data class NodeLocation(
        val parentId: String?,
        val siblings: List<OutlineNode>,
        val index: Int,
        val node: OutlineNode,
        val ancestorIds: List<String>,
    )

    private val undoStack = ArrayDeque<OutlineSnapshot>()
    private val redoStack = ArrayDeque<OutlineSnapshot>()
    private var lastEditKind: EditKind? = null
    private var lastEditNodeId: String? = null
    private var lastEditTimeMs: Long = 0L

    var state: OutlineState = OutlineState(
        doc = OutlineMarkdownCodec.parse(initialMarkdown, idGenerator),
    )
        private set

    var onStateChanged: ((OutlineState) -> Unit)? = null

    /**
     * Parses [markdown] into a fresh [OutlineDocument] and resets undo/redo history.
     */
    fun load(markdown: String, markClean: Boolean = true): OutlineState {
        undoStack.clear()
        redoStack.clear()
        resetCoalescing()
        val parsed = OutlineMarkdownCodec.parse(markdown, idGenerator)
        return emitState(
            doc = parsed,
            focusedNodeId = null,
            selectionStart = 0,
            selectionEnd = 0,
            zoomedRootId = null,
            dirty = !markClean,
        )
    }

    /**
     * Moves focus and selection to [nodeId] without marking the document dirty.
     */
    fun focusNode(
        nodeId: String?,
        selectionStart: Int = 0,
        selectionEnd: Int = selectionStart,
    ) {
        if (nodeId == null) {
            if (state.focusedNodeId != null || state.selectionStart != 0 || state.selectionEnd != 0) {
                resetCoalescing()
                emitState(
                    focusedNodeId = null,
                    selectionStart = 0,
                    selectionEnd = 0,
                )
            }
            return
        }
        val node = findNode(state.doc.roots, nodeId) ?: return
        val len = node.text.length
        val start = selectionStart.coerceIn(0, len)
        val end = selectionEnd.coerceIn(0, len)
        if (nodeId != state.focusedNodeId) {
            resetCoalescing()
        }
        if (state.focusedNodeId == nodeId &&
            state.selectionStart == start &&
            state.selectionEnd == end
        ) {
            return
        }
        emitState(
            focusedNodeId = nodeId,
            selectionStart = start,
            selectionEnd = end,
        )
    }

    /**
     * Updates text for [nodeId], coalescing rapid typing within [typingCoalesceMs].
     */
    fun updateText(
        nodeId: String,
        newText: String,
        selectionStart: Int = newText.length,
        selectionEnd: Int = selectionStart,
    ) {
        val node = findNode(state.doc.roots, nodeId) ?: return
        if (node.rawBlock != null) return

        val clampedStart = selectionStart.coerceIn(0, newText.length)
        val clampedEnd = selectionEnd.coerceIn(0, newText.length)
        if (newText == node.text) {
            focusNode(nodeId, clampedStart, clampedEnd)
            return
        }

        recordCoalescedUndo(EditKind.Text, nodeId)
        val updatedRoots = updateNode(state.doc.roots, nodeId) { it.copy(text = newText) }
        emitState(
            doc = OutlineDocument(updatedRoots),
            focusedNodeId = nodeId,
            selectionStart = clampedStart,
            selectionEnd = clampedEnd,
            dirty = true,
        )
    }

    /**
     * Updates sub-note text for [nodeId], coalescing rapid typing within [typingCoalesceMs].
     */
    fun updateNote(nodeId: String, newNote: String) {
        val node = findNode(state.doc.roots, nodeId) ?: return
        if (node.rawBlock != null || node.note == newNote) return

        recordCoalescedUndo(EditKind.Note, nodeId)
        val updatedRoots = updateNode(state.doc.roots, nodeId) { it.copy(note = newNote) }
        emitState(
            doc = OutlineDocument(updatedRoots),
            dirty = true,
        )
    }

    /**
     * Handles Mubu-style Enter key at [cursorOffset] inside [nodeId].
     */
    fun enterAt(nodeId: String, cursorOffset: Int) {
        val loc = findLocation(state.doc.roots, nodeId) ?: return
        val node = loc.node
        if (node.rawBlock != null) return

        val cursor = cursorOffset.coerceIn(0, node.text.length)

        // Zoomed page header creates a new first child inside the zoomed subtree rather than
        // outdenting or spawning an invisible sibling outside the zoom scope.
        if (nodeId == state.zoomedRootId) {
            pushStructuralUndo()
            val prefix = node.text.substring(0, cursor)
            val suffix = node.text.substring(cursor)
            val newChild = OutlineNode(
                id = idGenerator(),
                text = suffix,
            )
            val updatedRoots = updateNode(state.doc.roots, nodeId) { target ->
                target.copy(
                    text = prefix,
                    collapsed = false,
                    children = listOf(newChild) + target.children,
                )
            }
            emitState(
                doc = OutlineDocument(updatedRoots),
                focusedNodeId = newChild.id,
                selectionStart = 0,
                selectionEnd = 0,
                dirty = true,
            )
            return
        }

        // 1. Empty indented leaf outdents back one level
        if (node.text.isEmpty() && node.children.isEmpty() && canOutdent(nodeId)) {
            outdent(nodeId)
            return
        }

        pushStructuralUndo()

        // 2. End of expanded parent with children inserts a new first child
        if (cursor == node.text.length && !node.collapsed && node.children.isNotEmpty()) {
            val newChild = OutlineNode(id = idGenerator())
            val updatedRoots = updateNode(state.doc.roots, nodeId) { target ->
                target.copy(children = listOf(newChild) + target.children)
            }
            emitState(
                doc = OutlineDocument(updatedRoots),
                focusedNodeId = newChild.id,
                selectionStart = 0,
                selectionEnd = 0,
                dirty = true,
            )
            return
        }

        // 3. Otherwise split at cursor into a new sibling right below
        val prefix = node.text.substring(0, cursor)
        val suffix = node.text.substring(cursor)
        val inheritedTask = if (node.taskState != OutlineTaskState.None) {
            OutlineTaskState.Unchecked
        } else {
            OutlineTaskState.None
        }
        val newSibling = OutlineNode(
            id = idGenerator(),
            text = suffix,
            taskState = inheritedTask,
        )
        val updatedRoots = updateChildren(state.doc.roots, loc.parentId) { siblings ->
            buildList(siblings.size + 1) {
                siblings.forEachIndexed { idx, item ->
                    if (idx == loc.index) {
                        add(item.copy(text = prefix))
                        add(newSibling)
                    } else {
                        add(item)
                    }
                }
            }
        }
        emitState(
            doc = OutlineDocument(updatedRoots),
            focusedNodeId = newSibling.id,
            selectionStart = 0,
            selectionEnd = 0,
            dirty = true,
        )
    }

    /**
     * Handles Backspace at offset 0 of [nodeId], outdenting/deleting empty nodes or merging cleanly.
     */
    fun backspaceAtStart(nodeId: String) {
        val loc = findLocation(state.doc.roots, nodeId) ?: return
        val node = loc.node
        if (node.rawBlock != null) return
        if (nodeId == state.zoomedRootId) return

        val visible = visibleItems()
        val visIndex = visible.indexOfFirst { it.node.id == nodeId }
        val prevVisible = if (visIndex > 0) visible[visIndex - 1].node else null

        if (node.text.isEmpty()) {
            if (canOutdent(nodeId)) {
                outdent(nodeId)
                return
            }
            if (node.children.isEmpty()) {
                if (isSoleTopLevelInScope(loc)) {
                    return
                }
                pushStructuralUndo()
                val (afterRemove, _) = removeSubtree(state.doc.roots, nodeId)
                val nextFocus = prevVisible ?: visible.getOrNull(visIndex + 1)?.node
                val focusOffset = if (prevVisible != null && prevVisible.rawBlock == null) {
                    prevVisible.text.length
                } else {
                    0
                }
                emitState(
                    doc = OutlineDocument(afterRemove),
                    focusedNodeId = nextFocus?.id,
                    selectionStart = focusOffset,
                    selectionEnd = focusOffset,
                    dirty = true,
                )
                return
            }
        }

        if (prevVisible == null || prevVisible.rawBlock != null) {
            return
        }

        pushStructuralUndo()
        val mergeOffset = prevVisible.text.length
        val mergedText = prevVisible.text + node.text
        val mergedNote = when {
            prevVisible.note.isEmpty() -> node.note
            node.note.isEmpty() -> prevVisible.note
            else -> "${prevVisible.note}\n${node.note}"
        }

        val updatedRoots = when {
            // Node is a direct child of prevVisible: replace node with its children in place
            loc.parentId == prevVisible.id -> {
                updateNode(state.doc.roots, prevVisible.id) { prev ->
                    val replacedChildren = buildList {
                        prev.children.forEach { child ->
                            if (child.id == nodeId) {
                                addAll(node.children)
                            } else {
                                add(child)
                            }
                        }
                    }
                    prev.copy(
                        text = mergedText,
                        note = mergedNote,
                        collapsed = false,
                        children = replacedChildren,
                    )
                }
            }

            // prevVisible is collapsed with hidden children: lift node's children right after prevVisible
            prevVisible.collapsed && prevVisible.children.isNotEmpty() -> {
                val (withoutNode, _) = removeSubtree(state.doc.roots, nodeId)
                val prevLoc = findLocation(withoutNode, prevVisible.id)!!
                val withMergedPrev = updateNode(withoutNode, prevVisible.id) { prev ->
                    prev.copy(text = mergedText, note = mergedNote)
                }
                if (node.children.isEmpty()) {
                    withMergedPrev
                } else {
                    updateChildren(withMergedPrev, prevLoc.parentId) { siblings ->
                        buildList(siblings.size + node.children.size) {
                            siblings.forEach { item ->
                                add(item)
                                if (item.id == prevVisible.id) {
                                    addAll(node.children)
                                }
                            }
                        }
                    }
                }
            }

            // prevVisible is expanded or leaf: adopt node's children at the end of prevVisible.children
            else -> {
                val (withoutNode, _) = removeSubtree(state.doc.roots, nodeId)
                updateNode(withoutNode, prevVisible.id) { prev ->
                    prev.copy(
                        text = mergedText,
                        note = mergedNote,
                        collapsed = false,
                        children = prev.children + node.children,
                    )
                }
            }
        }

        emitState(
            doc = OutlineDocument(updatedRoots),
            focusedNodeId = prevVisible.id,
            selectionStart = mergeOffset,
            selectionEnd = mergeOffset,
            dirty = true,
        )
    }

    fun canIndent(nodeId: String): Boolean {
        if (nodeId == state.zoomedRootId) return false
        val loc = findLocation(state.doc.roots, nodeId) ?: return false
        if (loc.index <= 0) return false
        return loc.siblings[loc.index - 1].rawBlock == null
    }

    /**
     * Indents [nodeId] under its preceding sibling and expands that sibling.
     */
    fun indent(nodeId: String): Boolean {
        if (nodeId == state.zoomedRootId) return false
        val loc = findLocation(state.doc.roots, nodeId) ?: return false
        if (loc.index <= 0) return false
        val prevSibling = loc.siblings[loc.index - 1]
        if (prevSibling.rawBlock != null) return false

        pushStructuralUndo()
        val updatedRoots = updateChildren(state.doc.roots, loc.parentId) { siblings ->
            buildList(siblings.size - 1) {
                siblings.forEachIndexed { idx, item ->
                    when (idx) {
                        loc.index - 1 -> add(
                            item.copy(
                                collapsed = false,
                                children = item.children + loc.node,
                            ),
                        )
                        loc.index -> Unit
                        else -> add(item)
                    }
                }
            }
        }
        emitState(
            doc = OutlineDocument(updatedRoots),
            dirty = true,
        )
        return true
    }

    fun canOutdent(nodeId: String): Boolean {
        if (nodeId == state.zoomedRootId) return false
        val loc = findLocation(state.doc.roots, nodeId) ?: return false
        val parentId = loc.parentId ?: return false
        return state.zoomedRootId == null || parentId != state.zoomedRootId
    }

    /**
     * Outdents [nodeId] (and its subtree) to immediately follow its parent node.
     */
    fun outdent(nodeId: String): Boolean {
        if (!canOutdent(nodeId)) return false
        val loc = findLocation(state.doc.roots, nodeId) ?: return false
        val parentId = loc.parentId ?: return false
        val parentLoc = findLocation(state.doc.roots, parentId) ?: return false

        pushStructuralUndo()
        val withoutNodeFromParent = updateNode(state.doc.roots, parentId) { parent ->
            parent.copy(children = parent.children.filterNot { it.id == nodeId })
        }
        val updatedRoots = updateChildren(withoutNodeFromParent, parentLoc.parentId) { parentSiblings ->
            buildList(parentSiblings.size + 1) {
                parentSiblings.forEach { item ->
                    add(item)
                    if (item.id == parentId) {
                        add(loc.node)
                    }
                }
            }
        }
        emitState(
            doc = OutlineDocument(updatedRoots),
            dirty = true,
        )
        return true
    }

    fun canMoveUp(nodeId: String): Boolean {
        if (nodeId == state.zoomedRootId) return false
        val loc = findLocation(state.doc.roots, nodeId) ?: return false
        return loc.index > 0
    }

    /**
     * Swaps [nodeId] with its preceding sibling.
     */
    fun moveUp(nodeId: String): Boolean {
        if (nodeId == state.zoomedRootId) return false
        val loc = findLocation(state.doc.roots, nodeId) ?: return false
        if (loc.index <= 0) return false
        return swapSiblings(loc.parentId, loc.index - 1, loc.index)
    }

    fun canMoveDown(nodeId: String): Boolean {
        if (nodeId == state.zoomedRootId) return false
        val loc = findLocation(state.doc.roots, nodeId) ?: return false
        return loc.index < loc.siblings.lastIndex
    }

    /**
     * Swaps [nodeId] with its following sibling.
     */
    fun moveDown(nodeId: String): Boolean {
        if (nodeId == state.zoomedRootId) return false
        val loc = findLocation(state.doc.roots, nodeId) ?: return false
        if (loc.index >= loc.siblings.lastIndex) return false
        return swapSiblings(loc.parentId, loc.index, loc.index + 1)
    }

    /**
     * Atomically drags [sourceId] (with its entire subtree) to [targetVisibleIndex] at [targetDepth]
     * relative to the current zoomed root, rejecting cycles into [sourceId] or its descendants.
     */
    fun dragMove(sourceId: String, targetVisibleIndex: Int, targetDepth: Int): Boolean {
        if (sourceId == state.zoomedRootId) return false
        val visible = visibleItems()
        if (visible.none { it.node.id == sourceId }) return false

        val clampedIndex = targetVisibleIndex.coerceIn(0, visible.size)
        val targetParentId: String?
        val insertAsFirstChild: Boolean
        val insertAfterSiblingId: String?

        if (clampedIndex == 0) {
            targetParentId = state.zoomedRootId
            insertAsFirstChild = true
            insertAfterSiblingId = null
        } else {
            val prevItem = visible[clampedIndex - 1]
            if (prevItem.node.id == sourceId ||
                isAncestor(state.doc.roots, ancestorId = sourceId, descendantId = prevItem.node.id)
            ) {
                return false
            }

            val maxDepth = if (prevItem.node.rawBlock != null) prevItem.depth else prevItem.depth + 1
            val clampedDepth = targetDepth.coerceIn(0, maxDepth)

            if (clampedDepth == prevItem.depth + 1) {
                targetParentId = prevItem.node.id
                insertAsFirstChild = true
                insertAfterSiblingId = null
            } else {
                val chain = relativeChain(prevItem.node.id) ?: return false
                if (clampedDepth >= chain.size) return false
                val siblingBefore = chain[clampedDepth]
                targetParentId = if (clampedDepth == 0) {
                    state.zoomedRootId
                } else {
                    chain[clampedDepth - 1].id
                }
                insertAsFirstChild = false
                insertAfterSiblingId = siblingBefore.id
            }
        }

        val (withoutSource, removedNode) = removeSubtree(state.doc.roots, sourceId)
        val sourceNode = removedNode ?: return false

        val reinsertedRoots = updateChildren(withoutSource, targetParentId) { siblings ->
            if (insertAsFirstChild) {
                listOf(sourceNode) + siblings
            } else {
                val afterIdx = siblings.indexOfFirst { it.id == insertAfterSiblingId }
                if (afterIdx < 0) {
                    siblings + sourceNode
                } else {
                    buildList(siblings.size + 1) {
                        siblings.forEachIndexed { idx, item ->
                            add(item)
                            if (idx == afterIdx) {
                                add(sourceNode)
                            }
                        }
                    }
                }
            }
        }

        val finalRoots = if (insertAsFirstChild && targetParentId != null) {
            updateNode(reinsertedRoots, targetParentId) { parent ->
                parent.copy(collapsed = false)
            }
        } else {
            reinsertedRoots
        }

        if (finalRoots == state.doc.roots) return false

        pushStructuralUndo()
        emitState(
            doc = OutlineDocument(finalRoots),
            dirty = true,
        )
        return true
    }

    /**
     * Toggles collapsed state of [nodeId] without marking the document dirty.
     */
    fun toggleCollapse(nodeId: String) {
        val node = findNode(state.doc.roots, nodeId) ?: return
        if (node.children.isEmpty()) return
        val nextCollapsed = !node.collapsed
        val updatedRoots = updateNode(state.doc.roots, nodeId) {
            it.copy(collapsed = nextCollapsed)
        }
        val currentFocus = state.focusedNodeId
        val nextFocus = if (nextCollapsed &&
            currentFocus != null &&
            currentFocus != nodeId &&
            isAncestor(state.doc.roots, ancestorId = nodeId, descendantId = currentFocus)
        ) {
            nodeId
        } else {
            currentFocus
        }
        val nextSel = if (nextFocus != currentFocus) 0 else state.selectionStart
        val nextSelEnd = if (nextFocus != currentFocus) 0 else state.selectionEnd
        emitState(
            doc = OutlineDocument(updatedRoots),
            focusedNodeId = nextFocus,
            selectionStart = nextSel,
            selectionEnd = nextSelEnd,
        )
    }

    /**
     * Expands all collapsed nodes across the document without marking dirty.
     */
    fun expandAll() {
        val updatedRoots = mapAll(state.doc.roots) { node ->
            if (node.collapsed) node.copy(collapsed = false) else node
        }
        if (updatedRoots != state.doc.roots) {
            emitState(doc = OutlineDocument(updatedRoots))
        }
    }

    /**
     * Collapses level-1 nodes in the current scope without marking dirty.
     */
    fun collapseToLevel1() {
        val zoomedId = state.zoomedRootId
        val updatedRoots = if (zoomedId == null) {
            state.doc.roots.map { root ->
                if (root.children.isNotEmpty() && !root.collapsed) {
                    root.copy(collapsed = true)
                } else {
                    root
                }
            }
        } else {
            updateChildren(state.doc.roots, zoomedId) { children ->
                children.map { child ->
                    if (child.children.isNotEmpty() && !child.collapsed) {
                        child.copy(collapsed = true)
                    } else {
                        child
                    }
                }
            }
        }
        val level1Nodes = if (zoomedId == null) {
            updatedRoots
        } else {
            findNode(updatedRoots, zoomedId)?.children ?: emptyList()
        }
        val currentFocus = state.focusedNodeId
        val collapsedAncestor = if (currentFocus != null) {
            level1Nodes.firstOrNull { l1 ->
                l1.collapsed && l1.children.isNotEmpty() &&
                    l1.id != currentFocus && containsNode(l1.children, currentFocus)
            }
        } else {
            null
        }
        val nextFocus = collapsedAncestor?.id ?: currentFocus
        val focusMoved = nextFocus != currentFocus
        if (focusMoved) {
            resetCoalescing()
        }
        if (updatedRoots != state.doc.roots || focusMoved) {
            emitState(
                doc = OutlineDocument(updatedRoots),
                focusedNodeId = nextFocus,
                selectionStart = if (focusMoved) 0 else state.selectionStart,
                selectionEnd = if (focusMoved) 0 else state.selectionEnd,
            )
        }
    }

    /**
     * Cycles task checkbox state: None -> Unchecked -> Checked -> Unchecked.
     */
    fun toggleTask(nodeId: String) {
        val node = findNode(state.doc.roots, nodeId) ?: return
        val nextState = when (node.taskState) {
            OutlineTaskState.None -> OutlineTaskState.Unchecked
            OutlineTaskState.Unchecked -> OutlineTaskState.Checked
            OutlineTaskState.Checked -> OutlineTaskState.Unchecked
        }
        setTaskState(nodeId, nextState)
    }

    /**
     * Explicitly sets [taskState] on [nodeId], recording undo and marking dirty only if changed.
     */
    fun setTaskState(nodeId: String, taskState: OutlineTaskState) {
        val node = findNode(state.doc.roots, nodeId) ?: return
        if (node.rawBlock != null || node.taskState == taskState) return

        pushStructuralUndo()
        val updatedRoots = updateNode(state.doc.roots, nodeId) {
            it.copy(taskState = taskState)
        }
        emitState(
            doc = OutlineDocument(updatedRoots),
            dirty = true,
        )
    }

    /**
     * Cycles heading level: 0 -> 1 -> 2 -> 3 -> 0.
     */
    fun cycleHeading(nodeId: String) {
        val node = findNode(state.doc.roots, nodeId) ?: return
        if (node.rawBlock != null) return

        pushStructuralUndo()
        val nextLevel = (node.headingLevel + 1) % 4
        val updatedRoots = updateNode(state.doc.roots, nodeId) {
            it.copy(headingLevel = nextLevel)
        }
        emitState(
            doc = OutlineDocument(updatedRoots),
            dirty = true,
        )
    }

    /**
     * Wraps the active selection in [nodeId] with [marker] (e.g. `**` or `==`) and returns
     * the updated `(selectionStart, selectionEnd)` pair.
     */
    fun wrapSelection(nodeId: String, marker: String): Pair<Int, Int>? {
        if (marker.isEmpty()) return null
        val node = findNode(state.doc.roots, nodeId) ?: return null
        if (node.rawBlock != null) return null

        val len = node.text.length
        val (selStart, selEnd) = if (state.focusedNodeId == nodeId) {
            val a = state.selectionStart.coerceIn(0, len)
            val b = state.selectionEnd.coerceIn(0, len)
            minOf(a, b) to maxOf(a, b)
        } else {
            len to len
        }

        val newText: String
        val newRange: Pair<Int, Int>
        if (selStart < selEnd) {
            newText = node.text.substring(0, selStart) +
                marker +
                node.text.substring(selStart, selEnd) +
                marker +
                node.text.substring(selEnd)
            newRange = selStart to (selEnd + marker.length * 2)
        } else {
            newText = node.text.substring(0, selStart) +
                marker +
                marker +
                node.text.substring(selStart)
            val caret = selStart + marker.length
            newRange = caret to caret
        }

        pushStructuralUndo()
        val updatedRoots = updateNode(state.doc.roots, nodeId) { it.copy(text = newText) }
        emitState(
            doc = OutlineDocument(updatedRoots),
            focusedNodeId = nodeId,
            selectionStart = newRange.first,
            selectionEnd = newRange.second,
            dirty = true,
        )
        return newRange
    }

    /**
     * Returns the normalized non-blank text selection for the currently focused editable node,
     * or `null` if no non-blank range is selected.
     */
    fun currentTextSelection(): OutlineTextSelection? {
        val nodeId = state.focusedNodeId ?: return null
        val node = findNode(state.doc.roots, nodeId) ?: return null
        if (node.rawBlock != null) return null

        val len = node.text.length
        val start = minOf(state.selectionStart, state.selectionEnd).coerceIn(0, len)
        val end = maxOf(state.selectionStart, state.selectionEnd).coerceIn(0, len)
        if (start >= end) return null

        val sub = node.text.substring(start, end)
        if (sub.isBlank()) return null

        return OutlineTextSelection(
            nodeId = nodeId,
            start = start,
            end = end,
            text = sub,
        )
    }

    /**
     * Replaces (or appends after when [append] is `true`) the `[start, end)` range of [nodeId]
     * with newline-collapsed [replacement], pushing an undo snapshot and moving the caret.
     */
    fun replaceSelection(
        nodeId: String,
        start: Int,
        end: Int,
        replacement: String,
        append: Boolean = false,
    ): Boolean {
        val node = findNode(state.doc.roots, nodeId) ?: return false
        if (node.rawBlock != null) return false

        val len = node.text.length
        val safeStart = minOf(start, end).coerceIn(0, len)
        val safeEnd = maxOf(start, end).coerceIn(0, len)
        if (safeStart >= safeEnd) return false

        val normalized = replacement.trim().replace(NEWLINE_RUN_REGEX, " ")
        if (normalized.isEmpty()) return false

        val insertPos = if (append) safeEnd else safeStart
        val newText = node.text.substring(0, insertPos) + normalized + node.text.substring(safeEnd)
        val caret = insertPos + normalized.length

        pushStructuralUndo()
        val updatedRoots = updateNode(state.doc.roots, nodeId) { it.copy(text = newText) }
        emitState(
            doc = OutlineDocument(updatedRoots),
            focusedNodeId = nodeId,
            selectionStart = caret,
            selectionEnd = caret,
            dirty = true,
        )
        return true
    }

    /**
     * Zooms into [nodeId]'s subtree (or `null` for the whole document) without marking dirty.
     */
    fun zoomTo(nodeId: String?) {
        if (nodeId == null) {
            if (state.zoomedRootId != null) {
                emitState(zoomedRootId = null)
            }
            return
        }
        val target = findNode(state.doc.roots, nodeId) ?: return
        if (target.rawBlock != null) return

        val currentFocus = state.focusedNodeId
        val isStrictDescendant = currentFocus != null &&
            currentFocus != nodeId &&
            isAncestor(state.doc.roots, ancestorId = nodeId, descendantId = currentFocus)
        val firstChild = firstVisibleEditableNode(target.children)
        val nextFocus = if (isStrictDescendant) {
            currentFocus
        } else {
            firstChild?.id ?: nodeId
        }
        val focusChanged = nextFocus != currentFocus
        if (focusChanged) {
            resetCoalescing()
        }
        val (nextSelStart, nextSelEnd) = when {
            !focusChanged -> state.selectionStart to state.selectionEnd
            nextFocus == nodeId -> target.text.length to target.text.length
            else -> 0 to 0
        }
        if (state.zoomedRootId != nodeId || focusChanged) {
            emitState(
                zoomedRootId = nodeId,
                focusedNodeId = nextFocus,
                selectionStart = nextSelStart,
                selectionEnd = nextSelEnd,
            )
        }
    }

    /**
     * Returns the currently zoomed root [OutlineNode], or `null` when viewing the whole document.
     */
    fun zoomedRootNode(): OutlineNode? = state.zoomedRootId?.let { findNode(state.doc.roots, it) }

    /**
     * Navigates one level up from the current [OutlineState.zoomedRootId].
     */
    fun zoomOut(): Boolean {
        val currentZoom = state.zoomedRootId ?: return false
        val loc = findLocation(state.doc.roots, currentZoom)
        emitState(zoomedRootId = loc?.parentId)
        return true
    }

    /**
     * Returns breadcrumb items from document root ("整篇") down to [OutlineState.zoomedRootId].
     */
    fun breadcrumbs(): List<BreadcrumbItem> {
        val items = mutableListOf(BreadcrumbItem(nodeId = null, label = AppI18n.t("整篇", "All")))
        val zoomedId = state.zoomedRootId ?: return items
        val path = findPath(state.doc.roots, zoomedId) ?: return items
        for (node in path) {
            items.add(
                BreadcrumbItem(
                    nodeId = node.id,
                    label = node.text.ifBlank { AppI18n.t("无标题", "Untitled") },
                ),
            )
        }
        return items
    }

    /**
     * Appends an empty child node under [parentId] (or root list when `null`) and focuses it.
     */
    fun addChild(parentId: String?): String {
        if (parentId != null) {
            val parent = findNode(state.doc.roots, parentId) ?: return ""
            if (parent.rawBlock != null) return ""
        }
        pushStructuralUndo()
        val newNode = OutlineNode(id = idGenerator())
        val updatedRoots = if (parentId == null) {
            state.doc.roots + newNode
        } else {
            updateNode(state.doc.roots, parentId) { parent ->
                parent.copy(
                    collapsed = false,
                    children = parent.children + newNode,
                )
            }
        }
        emitState(
            doc = OutlineDocument(updatedRoots),
            focusedNodeId = newNode.id,
            selectionStart = 0,
            selectionEnd = 0,
            dirty = true,
        )
        return newNode.id
    }

    /**
     * Deletes [nodeId] and its subtree unless it is the sole remaining root node.
     */
    fun deleteNode(nodeId: String): Boolean {
        val loc = findLocation(state.doc.roots, nodeId) ?: return false
        if (loc.parentId == null && state.doc.roots.size <= 1) return false

        val visibleBefore = visibleItems()
        val visIndex = visibleBefore.indexOfFirst { it.node.id == nodeId }
        val prevVisible = if (visIndex > 0) visibleBefore[visIndex - 1].node else null

        pushStructuralUndo()
        val (updatedRoots, _) = removeSubtree(state.doc.roots, nodeId)

        val currentZoom = state.zoomedRootId
        val nextZoom = if (currentZoom != null && !containsNode(updatedRoots, currentZoom)) {
            loc.parentId?.takeIf { containsNode(updatedRoots, it) }
        } else {
            currentZoom
        }

        val currentFocus = state.focusedNodeId
        val focusRemoved = currentFocus != null && !containsNode(updatedRoots, currentFocus)
        val nextFocus = if (focusRemoved) {
            prevVisible?.id?.takeIf { containsNode(updatedRoots, it) }
        } else {
            currentFocus
        }
        val nextSel = if (focusRemoved) 0 else state.selectionStart
        val nextSelEnd = if (focusRemoved) 0 else state.selectionEnd

        emitState(
            doc = OutlineDocument(updatedRoots),
            focusedNodeId = nextFocus,
            selectionStart = nextSel,
            selectionEnd = nextSelEnd,
            zoomedRootId = nextZoom,
            dirty = true,
        )
        return true
    }

    /**
     * Undoes the most recent edit or structural operation.
     */
    fun undo(): Boolean {
        if (undoStack.isEmpty()) return false
        resetCoalescing()
        redoStack.addLast(
            OutlineSnapshot(
                doc = state.doc,
                focusedNodeId = state.focusedNodeId,
                zoomedRootId = state.zoomedRootId,
            ),
        )
        val prev = undoStack.removeLast()
        val focusNode = prev.focusedNodeId?.let { findNode(prev.doc.roots, it) }
        val offset = focusNode?.text?.length ?: 0
        emitState(
            doc = prev.doc,
            focusedNodeId = focusNode?.id,
            selectionStart = offset,
            selectionEnd = offset,
            zoomedRootId = prev.zoomedRootId,
            dirty = true,
        )
        return true
    }

    /**
     * Redoes the most recently undone snapshot.
     */
    fun redo(): Boolean {
        if (redoStack.isEmpty()) return false
        resetCoalescing()
        undoStack.addLast(
            OutlineSnapshot(
                doc = state.doc,
                focusedNodeId = state.focusedNodeId,
                zoomedRootId = state.zoomedRootId,
            ),
        )
        trimUndoStack()
        val next = redoStack.removeLast()
        val focusNode = next.focusedNodeId?.let { findNode(next.doc.roots, it) }
        val offset = focusNode?.text?.length ?: 0
        emitState(
            doc = next.doc,
            focusedNodeId = focusNode?.id,
            selectionStart = offset,
            selectionEnd = offset,
            zoomedRootId = next.zoomedRootId,
            dirty = true,
        )
        return true
    }

    /**
     * Flattens visible outline rows under the active zoom root, automatically expanding
     * collapsed branches that contain [searchQuery] matches during traversal.
     */
    fun visibleItems(searchQuery: String = ""): List<VisibleOutlineItem> {
        val query = searchQuery.trim()
        val zoomedNode = state.zoomedRootId?.let { findNode(state.doc.roots, it) }
        val startNodes = zoomedNode?.children ?: state.doc.roots

        val result = mutableListOf<VisibleOutlineItem>()

        fun traverse(nodes: List<OutlineNode>, depth: Int, parentId: String?) {
            val count = nodes.size
            nodes.forEachIndexed { index, node ->
                val matched = query.isNotEmpty() && matchesQuery(node, query)
                result.add(
                    VisibleOutlineItem(
                        node = node,
                        depth = depth,
                        parentId = parentId,
                        indexInParent = index,
                        siblingCount = count,
                        hasChildren = node.children.isNotEmpty(),
                        matchedSearch = matched,
                    ),
                )
                val shouldDescend = node.children.isNotEmpty() &&
                    (!node.collapsed || (query.isNotEmpty() && hasMatchingDescendant(node, query)))
                if (shouldDescend) {
                    traverse(node.children, depth + 1, node.id)
                }
            }
        }

        traverse(startNodes, depth = 0, parentId = null)
        return result
    }

    /**
     * Returns all node IDs in pre-order matching [searchQuery] across the document.
     */
    fun matchingNodeIds(searchQuery: String): List<String> {
        val query = searchQuery.trim()
        if (query.isEmpty()) return emptyList()
        val matches = mutableListOf<String>()
        fun walk(nodes: List<OutlineNode>) {
            for (node in nodes) {
                if (matchesQuery(node, query)) {
                    matches.add(node.id)
                }
                if (node.children.isNotEmpty()) {
                    walk(node.children)
                }
            }
        }
        walk(state.doc.roots)
        return matches
    }

    /**
     * Expands collapsed ancestors of [nodeId] and resets `zoomedRootId = null` only if
     * `zoomedRootId != null` and [nodeId] lies outside that zoomed subtree, preserving `dirty`.
     */
    fun ensureVisible(nodeId: String) {
        val path = findPath(state.doc.roots, nodeId) ?: return
        val ancestors = path.dropLast(1)
        val ancestorIds = ancestors.map { it.id }.toSet()

        val currentZoom = state.zoomedRootId
        val insideZoomedSubtree = currentZoom != null && ancestorIds.contains(currentZoom)
        val nextZoom = if (currentZoom != null && !insideZoomedSubtree) null else currentZoom

        val updatedRoots = if (ancestorIds.isEmpty()) {
            state.doc.roots
        } else {
            mapAll(state.doc.roots) { node ->
                if (node.id in ancestorIds && node.collapsed) {
                    node.copy(collapsed = false)
                } else {
                    node
                }
            }
        }

        if (updatedRoots != state.doc.roots || nextZoom != state.zoomedRootId) {
            emitState(
                doc = OutlineDocument(updatedRoots),
                zoomedRootId = nextZoom,
            )
        }
    }

    /**
     * Clears the dirty flag after persistence without discarding undo/redo history.
     */
    fun markSaved() {
        if (state.dirty) {
            emitState(dirty = false)
        }
    }

    /**
     * Serializes the current [OutlineDocument] back into canonical Markdown.
     */
    fun serializeMarkdown(): String = OutlineMarkdownCodec.serialize(state.doc)

    private fun swapSiblings(parentId: String?, firstIndex: Int, secondIndex: Int): Boolean {
        pushStructuralUndo()
        val updatedRoots = updateChildren(state.doc.roots, parentId) { siblings ->
            siblings.toMutableList().apply {
                val tmp = this[firstIndex]
                this[firstIndex] = this[secondIndex]
                this[secondIndex] = tmp
            }
        }
        emitState(
            doc = OutlineDocument(updatedRoots),
            dirty = true,
        )
        return true
    }

    private fun recordCoalescedUndo(kind: EditKind, nodeId: String) {
        val now = nowMs()
        val canCoalesce = lastEditKind == kind &&
            lastEditNodeId == nodeId &&
            (now - lastEditTimeMs) <= typingCoalesceMs &&
            undoStack.isNotEmpty()
        if (!canCoalesce) {
            undoStack.addLast(
                OutlineSnapshot(
                    doc = state.doc,
                    focusedNodeId = state.focusedNodeId,
                    zoomedRootId = state.zoomedRootId,
                ),
            )
            trimUndoStack()
        }
        redoStack.clear()
        lastEditKind = kind
        lastEditNodeId = nodeId
        lastEditTimeMs = now
    }

    private fun pushStructuralUndo() {
        resetCoalescing()
        undoStack.addLast(
            OutlineSnapshot(
                doc = state.doc,
                focusedNodeId = state.focusedNodeId,
                zoomedRootId = state.zoomedRootId,
            ),
        )
        trimUndoStack()
        redoStack.clear()
    }

    private fun trimUndoStack() {
        while (undoStack.size > maxUndoSteps) {
            undoStack.removeFirst()
        }
    }

    private fun resetCoalescing() {
        lastEditKind = null
        lastEditNodeId = null
        lastEditTimeMs = 0L
    }

    private fun emitState(
        doc: OutlineDocument = state.doc,
        focusedNodeId: String? = state.focusedNodeId,
        selectionStart: Int = state.selectionStart,
        selectionEnd: Int = state.selectionEnd,
        zoomedRootId: String? = state.zoomedRootId,
        dirty: Boolean = state.dirty,
    ): OutlineState {
        val next = OutlineState(
            doc = doc,
            focusedNodeId = focusedNodeId,
            selectionStart = selectionStart,
            selectionEnd = selectionEnd,
            zoomedRootId = zoomedRootId,
            canUndo = undoStack.isNotEmpty(),
            canRedo = redoStack.isNotEmpty(),
            dirty = dirty,
            revision = state.revision + 1,
        )
        state = next
        onStateChanged?.invoke(next)
        return next
    }

    private fun isSoleTopLevelInScope(loc: NodeLocation): Boolean {
        if (loc.parentId == null) return state.doc.roots.size <= 1
        val zoomedId = state.zoomedRootId ?: return false
        return loc.parentId == zoomedId && loc.siblings.size <= 1
    }

    private fun firstVisibleEditableNode(nodes: List<OutlineNode>): OutlineNode? {
        for (node in nodes) {
            if (node.rawBlock == null) return node
            if (!node.collapsed && node.children.isNotEmpty()) {
                firstVisibleEditableNode(node.children)?.let { return it }
            }
        }
        return null
    }

    private fun relativeChain(nodeId: String): List<OutlineNode>? {
        val path = findPath(state.doc.roots, nodeId) ?: return null
        val zoomedId = state.zoomedRootId ?: return path
        val zoomIdx = path.indexOfFirst { it.id == zoomedId }
        if (zoomIdx < 0 || zoomIdx + 1 >= path.size) return null
        return path.subList(zoomIdx + 1, path.size)
    }

    private fun matchesQuery(node: OutlineNode, query: String): Boolean {
        return node.text.contains(query, ignoreCase = true) ||
            node.note.contains(query, ignoreCase = true) ||
            (node.rawBlock?.contains(query, ignoreCase = true) == true)
    }

    private fun hasMatchingDescendant(node: OutlineNode, query: String): Boolean {
        for (child in node.children) {
            if (matchesQuery(child, query) || hasMatchingDescendant(child, query)) {
                return true
            }
        }
        return false
    }

    private fun findNode(roots: List<OutlineNode>, targetId: String): OutlineNode? {
        for (node in roots) {
            if (node.id == targetId) return node
            findNode(node.children, targetId)?.let { return it }
        }
        return null
    }

    private fun findPath(roots: List<OutlineNode>, targetId: String): List<OutlineNode>? {
        for (node in roots) {
            if (node.id == targetId) return listOf(node)
            val childPath = findPath(node.children, targetId)
            if (childPath != null) return listOf(node) + childPath
        }
        return null
    }

    private fun findLocation(
        roots: List<OutlineNode>,
        targetId: String,
        parentId: String? = null,
        ancestors: List<String> = emptyList(),
    ): NodeLocation? {
        roots.forEachIndexed { index, node ->
            if (node.id == targetId) {
                return NodeLocation(
                    parentId = parentId,
                    siblings = roots,
                    index = index,
                    node = node,
                    ancestorIds = ancestors,
                )
            }
            if (node.children.isNotEmpty()) {
                findLocation(
                    roots = node.children,
                    targetId = targetId,
                    parentId = node.id,
                    ancestors = ancestors + node.id,
                )?.let { return it }
            }
        }
        return null
    }

    private fun containsNode(roots: List<OutlineNode>, targetId: String): Boolean {
        return findNode(roots, targetId) != null
    }

    private fun isAncestor(
        roots: List<OutlineNode>,
        ancestorId: String,
        descendantId: String,
    ): Boolean {
        val loc = findLocation(roots, descendantId) ?: return false
        return ancestorId in loc.ancestorIds
    }

    private fun updateNode(
        roots: List<OutlineNode>,
        targetId: String,
        transform: (OutlineNode) -> OutlineNode,
    ): List<OutlineNode> {
        var changed = false
        val updated = roots.map { node ->
            if (node.id == targetId) {
                changed = true
                transform(node)
            } else if (node.children.isNotEmpty()) {
                val nextChildren = updateNode(node.children, targetId, transform)
                if (nextChildren !== node.children) {
                    changed = true
                    node.copy(children = nextChildren)
                } else {
                    node
                }
            } else {
                node
            }
        }
        return if (changed) updated else roots
    }

    private fun updateChildren(
        roots: List<OutlineNode>,
        parentId: String?,
        transform: (List<OutlineNode>) -> List<OutlineNode>,
    ): List<OutlineNode> {
        if (parentId == null) {
            return transform(roots)
        }
        return updateNode(roots, parentId) { parent ->
            parent.copy(children = transform(parent.children))
        }
    }

    private fun removeSubtree(
        roots: List<OutlineNode>,
        targetId: String,
    ): Pair<List<OutlineNode>, OutlineNode?> {
        var removed: OutlineNode? = null
        val filtered = buildList(roots.size) {
            for (node in roots) {
                if (node.id == targetId) {
                    removed = node
                } else if (node.children.isNotEmpty() && removed == null) {
                    val (nextChildren, found) = removeSubtree(node.children, targetId)
                    if (found != null) {
                        removed = found
                        add(node.copy(children = nextChildren))
                    } else {
                        add(node)
                    }
                } else {
                    add(node)
                }
            }
        }
        return filtered to removed
    }

    private fun mapAll(
        nodes: List<OutlineNode>,
        transform: (OutlineNode) -> OutlineNode,
    ): List<OutlineNode> {
        var changed = false
        val mapped = nodes.map { node ->
            val mappedChildren = if (node.children.isNotEmpty()) {
                mapAll(node.children, transform)
            } else {
                node.children
            }
            val base = if (mappedChildren !== node.children) {
                changed = true
                node.copy(children = mappedChildren)
            } else {
                node
            }
            val transformed = transform(base)
            if (transformed != base) {
                changed = true
                transformed
            } else {
                base
            }
        }
        return if (changed) mapped else nodes
    }

    private companion object {
        val NEWLINE_RUN_REGEX = Regex("[\\r\\n]+")
    }
}
