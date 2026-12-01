package com.nullptr.evernotes.outliner

import com.nullptr.evernotes.i18n.AppI18n

/**
 * Expansion direction for [MindMapLayout.compute].
 */
enum class MindMapDirection {
    RightOnly,
    BalancedBothSides,
    ;

    val label: String
        get() = localizedLabel()

    fun localizedLabel(): String = when (this) {
        RightOnly -> AppI18n.t("向右", "Right")
        BalancedBothSides -> AppI18n.t("双侧", "Balanced")
    }
}

/**
 * Measured text dimensions in logical dp units returned by [MindMapLayout.compute]'s callback.
 */
data class MindMapTextSize(
    val width: Float,
    val height: Float,
)

/**
 * Positioned node card inside a computed [MindMapScene].
 */
data class MindMapNodeBox(
    val nodeId: String,
    val title: String,
    val notePreview: String,
    val headingLevel: Int,
    val taskState: OutlineTaskState,
    val isRoot: Boolean,
    val side: Int,
    val branchColorIndex: Int,
    val hasChildren: Boolean,
    val collapsed: Boolean,
    val hiddenDescendantCount: Int,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
)

/**
 * Directed parent-to-child cubic Bézier edge descriptor in a [MindMapScene].
 */
data class MindMapEdge(
    val fromId: String,
    val toId: String,
    val branchColorIndex: Int,
    val side: Int,
)

/**
 * Complete non-overlapping horizontal mind map layout scene.
 */
data class MindMapScene(
    val rootBox: MindMapNodeBox,
    val nodes: List<MindMapNodeBox>,
    val edges: List<MindMapEdge>,
    val boundsWidth: Float,
    val boundsHeight: Float,
)

internal data class MindMapEdgeGeometry(
    val startX: Float,
    val startY: Float,
    val midX: Float,
    val endX: Float,
    val endY: Float,
)

internal object MindMapMetrics {
    const val SYNTHETIC_ROOT_ID = "__mindmap_root__"
    const val HORIZONTAL_GAP = 56f
    const val VERTICAL_GAP = 16f
    const val CANVAS_PADDING = 48f
    const val CARD_PAD_X = 14f
    const val CARD_PAD_Y = 9f
    const val ROOT_PAD_X = 18f
    const val ROOT_PAD_Y = 12f
    const val TASK_SLOT_WIDTH = 22f
    const val COLLAPSE_BADGE_BASE_WIDTH = 28f
    const val COLLAPSE_BADGE_CHAR_WIDTH = 7f
    const val MIN_NODE_WIDTH = 72f
    const val MIN_NODE_HEIGHT = 36f
    const val MIN_ROOT_WIDTH = 96f
    const val MIN_ROOT_HEIGHT = 48f

    fun collapseBadgeSlotWidth(hiddenDescendantCount: Int): Float =
        COLLAPSE_BADGE_BASE_WIDTH + hiddenDescendantCount.toString().length * COLLAPSE_BADGE_CHAR_WIDTH

    fun edgeGeometry(fromBox: MindMapNodeBox, toBox: MindMapNodeBox): MindMapEdgeGeometry {
        val isRight = toBox.side >= 0
        val startX = if (isRight) fromBox.x + fromBox.width else fromBox.x
        val startY = fromBox.y + fromBox.height / 2f
        val endX = if (isRight) toBox.x else toBox.x + toBox.width
        val endY = toBox.y + toBox.height / 2f
        val midX = (startX + endX) / 2f
        return MindMapEdgeGeometry(
            startX = startX,
            startY = startY,
            midX = midX,
            endX = endX,
            endY = endY,
        )
    }
}

/**
 * Pure Kotlin horizontal mind map auto-layout engine supporting both right-only
 * and greedy height-balanced bidirectional trees with strict non-overlap guarantees.
 */
object MindMapLayout {
    private class LayoutNode(
        val nodeId: String,
        val title: String,
        val notePreview: String,
        val headingLevel: Int,
        val taskState: OutlineTaskState,
        val isRoot: Boolean,
        val hasChildren: Boolean,
        val collapsed: Boolean,
        val hiddenDescendantCount: Int,
        val width: Float,
        val height: Float,
        var side: Int = 0,
        var branchColorIndex: Int = 0,
        val children: MutableList<LayoutNode> = mutableListOf(),
        var subtreeHeight: Float = height,
        var x: Float = 0f,
        var y: Float = 0f,
    )

    /**
     * Computes a non-overlapping [MindMapScene] for [doc] (or [zoomedRootId]'s subtree).
     */
    fun compute(
        rootTitle: String,
        doc: OutlineDocument,
        zoomedRootId: String? = null,
        direction: MindMapDirection = MindMapDirection.BalancedBothSides,
        measureText: (title: String, notePreview: String, headingLevel: Int, isRoot: Boolean) -> MindMapTextSize,
    ): MindMapScene {
        val zoomedNode = zoomedRootId?.let { findNode(doc.roots, it) }
        val rootNode: LayoutNode
        val topBranches: List<OutlineNode>

        if (zoomedNode != null) {
            rootNode = createLayoutNode(
                nodeId = zoomedNode.id,
                title = displayTitle(zoomedNode),
                notePreview = normalizeNote(zoomedNode.note),
                headingLevel = zoomedNode.headingLevel,
                taskState = zoomedNode.taskState,
                isRoot = true,
                hasChildren = zoomedNode.children.isNotEmpty(),
                collapsed = false,
                hiddenDescendantCount = 0,
                side = 0,
                branchColorIndex = 0,
                measureText = measureText,
            )
            topBranches = zoomedNode.children
        } else {
            val effectiveTitle = rootTitle.trim().ifEmpty { AppI18n.t("中心主题", "Central Topic") }
            rootNode = createLayoutNode(
                nodeId = MindMapMetrics.SYNTHETIC_ROOT_ID,
                title = effectiveTitle,
                notePreview = "",
                headingLevel = 0,
                taskState = OutlineTaskState.None,
                isRoot = true,
                hasChildren = doc.roots.isNotEmpty(),
                collapsed = false,
                hiddenDescendantCount = 0,
                side = 0,
                branchColorIndex = 0,
                measureText = measureText,
            )
            topBranches = doc.roots
        }

        val branchNodes = topBranches.mapIndexed { index, child ->
            buildChildTree(
                node = child,
                branchColorIndex = index,
                side = 1,
                measureText = measureText,
            )
        }
        branchNodes.forEach(::computeSubtreeHeight)

        val (rightBranches, leftBranches) = partitionBranches(branchNodes, direction)
        rightBranches.forEach { setSubtreeSide(it, 1) }
        leftBranches.forEach { setSubtreeSide(it, -1) }
        rootNode.children.addAll(rightBranches)
        rootNode.children.addAll(leftBranches)

        val rightTotalHeight = totalStackHeight(rightBranches)
        val leftTotalHeight = totalStackHeight(leftBranches)
        val contentHeight = maxOf(rootNode.height, rightTotalHeight, leftTotalHeight)

        rootNode.x = 0f
        rootNode.y = (contentHeight - rootNode.height) / 2f

        if (rightBranches.isNotEmpty()) {
            val rightAnchorX = rootNode.x + rootNode.width + MindMapMetrics.HORIZONTAL_GAP
            var cursorY = (contentHeight - rightTotalHeight) / 2f
            for (branch in rightBranches) {
                placeSubtree(branch, anchorX = rightAnchorX, slotTop = cursorY, side = 1)
                cursorY += branch.subtreeHeight + MindMapMetrics.VERTICAL_GAP
            }
        }

        if (leftBranches.isNotEmpty()) {
            val leftAnchorX = rootNode.x - MindMapMetrics.HORIZONTAL_GAP
            var cursorY = (contentHeight - leftTotalHeight) / 2f
            for (branch in leftBranches) {
                placeSubtree(branch, anchorX = leftAnchorX, slotTop = cursorY, side = -1)
                cursorY += branch.subtreeHeight + MindMapMetrics.VERTICAL_GAP
            }
        }

        val allLayoutNodes = mutableListOf<LayoutNode>()
        collectNodes(rootNode, allLayoutNodes)

        val minX = allLayoutNodes.minOf { it.x }
        val minY = allLayoutNodes.minOf { it.y }
        val maxX = allLayoutNodes.maxOf { it.x + it.width }
        val maxY = allLayoutNodes.maxOf { it.y + it.height }

        val shiftX = MindMapMetrics.CANVAS_PADDING - minX
        val shiftY = MindMapMetrics.CANVAS_PADDING - minY
        val boundsWidth = (maxX - minX) + MindMapMetrics.CANVAS_PADDING * 2f
        val boundsHeight = (maxY - minY) + MindMapMetrics.CANVAS_PADDING * 2f

        val boxes = allLayoutNodes.map { node ->
            MindMapNodeBox(
                nodeId = node.nodeId,
                title = node.title,
                notePreview = node.notePreview,
                headingLevel = node.headingLevel,
                taskState = node.taskState,
                isRoot = node.isRoot,
                side = node.side,
                branchColorIndex = node.branchColorIndex,
                hasChildren = node.hasChildren,
                collapsed = node.collapsed,
                hiddenDescendantCount = node.hiddenDescendantCount,
                x = node.x + shiftX,
                y = node.y + shiftY,
                width = node.width,
                height = node.height,
            )
        }
        val edges = mutableListOf<MindMapEdge>()
        collectEdges(rootNode, edges)

        return MindMapScene(
            rootBox = boxes.first(),
            nodes = boxes,
            edges = edges,
            boundsWidth = boundsWidth,
            boundsHeight = boundsHeight,
        )
    }

    private fun buildChildTree(
        node: OutlineNode,
        branchColorIndex: Int,
        side: Int,
        measureText: (title: String, notePreview: String, headingLevel: Int, isRoot: Boolean) -> MindMapTextSize,
    ): LayoutNode {
        val isCollapsed = node.collapsed && node.children.isNotEmpty()
        val hiddenCount = if (isCollapsed) countDescendants(node) else 0
        val layoutNode = createLayoutNode(
            nodeId = node.id,
            title = displayTitle(node),
            notePreview = if (node.rawBlock != null) "" else normalizeNote(node.note),
            headingLevel = node.headingLevel,
            taskState = node.taskState,
            isRoot = false,
            hasChildren = node.children.isNotEmpty(),
            collapsed = isCollapsed,
            hiddenDescendantCount = hiddenCount,
            side = side,
            branchColorIndex = branchColorIndex,
            measureText = measureText,
        )
        if (!isCollapsed) {
            for (child in node.children) {
                layoutNode.children.add(
                    buildChildTree(
                        node = child,
                        branchColorIndex = branchColorIndex,
                        side = side,
                        measureText = measureText,
                    ),
                )
            }
        }
        return layoutNode
    }

    private fun createLayoutNode(
        nodeId: String,
        title: String,
        notePreview: String,
        headingLevel: Int,
        taskState: OutlineTaskState,
        isRoot: Boolean,
        hasChildren: Boolean,
        collapsed: Boolean,
        hiddenDescendantCount: Int,
        side: Int,
        branchColorIndex: Int,
        measureText: (title: String, notePreview: String, headingLevel: Int, isRoot: Boolean) -> MindMapTextSize,
    ): LayoutNode {
        val measured = measureText(title, notePreview, headingLevel, isRoot)
        val textW = measured.width.takeIf { it.isFinite() && it > 0f } ?: 1f
        val textH = measured.height.takeIf { it.isFinite() && it > 0f } ?: 1f
        val hPad = if (isRoot) MindMapMetrics.ROOT_PAD_X * 2f else MindMapMetrics.CARD_PAD_X * 2f
        val vPad = if (isRoot) MindMapMetrics.ROOT_PAD_Y * 2f else MindMapMetrics.CARD_PAD_Y * 2f
        val taskReserve = if (!isRoot && taskState != OutlineTaskState.None) MindMapMetrics.TASK_SLOT_WIDTH else 0f
        val badgeReserve = if (!isRoot && collapsed && hiddenDescendantCount > 0) {
            MindMapMetrics.collapseBadgeSlotWidth(hiddenDescendantCount)
        } else {
            0f
        }
        val minW = if (isRoot) MindMapMetrics.MIN_ROOT_WIDTH else MindMapMetrics.MIN_NODE_WIDTH
        val minH = if (isRoot) MindMapMetrics.MIN_ROOT_HEIGHT else MindMapMetrics.MIN_NODE_HEIGHT
        return LayoutNode(
            nodeId = nodeId,
            title = title,
            notePreview = notePreview,
            headingLevel = headingLevel,
            taskState = taskState,
            isRoot = isRoot,
            hasChildren = hasChildren,
            collapsed = collapsed,
            hiddenDescendantCount = hiddenDescendantCount,
            width = maxOf(minW, textW + hPad + taskReserve + badgeReserve),
            height = maxOf(minH, textH + vPad),
            side = side,
            branchColorIndex = branchColorIndex,
        )
    }

    private fun computeSubtreeHeight(node: LayoutNode): Float {
        if (node.children.isEmpty()) {
            node.subtreeHeight = node.height
            return node.subtreeHeight
        }
        var sum = 0f
        for ((index, child) in node.children.withIndex()) {
            sum += computeSubtreeHeight(child)
            if (index > 0) sum += MindMapMetrics.VERTICAL_GAP
        }
        node.subtreeHeight = maxOf(node.height, sum)
        return node.subtreeHeight
    }

    private fun partitionBranches(
        branches: List<LayoutNode>,
        direction: MindMapDirection,
    ): Pair<List<LayoutNode>, List<LayoutNode>> {
        if (direction == MindMapDirection.RightOnly || branches.size <= 1) {
            return branches to emptyList()
        }
        val indexedSorted = branches.withIndex()
            .sortedWith(compareByDescending<IndexedValue<LayoutNode>> { it.value.subtreeHeight }.thenBy { it.index })
        val rightIndexed = mutableListOf<IndexedValue<LayoutNode>>()
        val leftIndexed = mutableListOf<IndexedValue<LayoutNode>>()
        var rightHeight = 0f
        var leftHeight = 0f

        for (item in indexedSorted) {
            val weight = item.value.subtreeHeight + MindMapMetrics.VERTICAL_GAP
            if (rightHeight <= leftHeight) {
                rightIndexed.add(item)
                rightHeight += weight
            } else {
                leftIndexed.add(item)
                leftHeight += weight
            }
        }

        rightIndexed.sortBy { it.index }
        leftIndexed.sortBy { it.index }
        return rightIndexed.map { it.value } to leftIndexed.map { it.value }
    }

    private fun setSubtreeSide(node: LayoutNode, side: Int) {
        node.side = side
        for (child in node.children) {
            setSubtreeSide(child, side)
        }
    }

    private fun totalStackHeight(nodes: List<LayoutNode>): Float {
        if (nodes.isEmpty()) return 0f
        var sum = 0f
        for ((index, node) in nodes.withIndex()) {
            sum += node.subtreeHeight
            if (index > 0) sum += MindMapMetrics.VERTICAL_GAP
        }
        return sum
    }

    private fun placeSubtree(
        node: LayoutNode,
        anchorX: Float,
        slotTop: Float,
        side: Int,
    ) {
        node.y = slotTop + (node.subtreeHeight - node.height) / 2f
        node.x = if (side >= 0) anchorX else anchorX - node.width

        if (node.children.isEmpty()) return
        val childrenTotal = totalStackHeight(node.children)
        var childTop = slotTop + (node.subtreeHeight - childrenTotal) / 2f
        val nextAnchorX = if (side >= 0) {
            node.x + node.width + MindMapMetrics.HORIZONTAL_GAP
        } else {
            node.x - MindMapMetrics.HORIZONTAL_GAP
        }
        for (child in node.children) {
            placeSubtree(child, anchorX = nextAnchorX, slotTop = childTop, side = side)
            childTop += child.subtreeHeight + MindMapMetrics.VERTICAL_GAP
        }
    }

    private fun collectNodes(node: LayoutNode, out: MutableList<LayoutNode>) {
        out.add(node)
        for (child in node.children) {
            collectNodes(child, out)
        }
    }

    private fun collectEdges(node: LayoutNode, out: MutableList<MindMapEdge>) {
        for (child in node.children) {
            out.add(
                MindMapEdge(
                    fromId = node.nodeId,
                    toId = child.nodeId,
                    branchColorIndex = child.branchColorIndex,
                    side = child.side,
                ),
            )
            collectEdges(child, out)
        }
    }

    private fun findNode(roots: List<OutlineNode>, targetId: String): OutlineNode? {
        for (node in roots) {
            if (node.id == targetId) return node
            findNode(node.children, targetId)?.let { return it }
        }
        return null
    }

    private fun countDescendants(node: OutlineNode): Int {
        var total = 0
        for (child in node.children) {
            total += 1 + countDescendants(child)
        }
        return total
    }

    private fun displayTitle(node: OutlineNode): String {
        val raw = node.rawBlock
        return if (raw != null) OutlineMarkdownCodec.plainSummary(raw) else node.text
    }

    private fun normalizeNote(note: String): String {
        return note.replace("\r\n", "\n").replace('\r', '\n').trim()
    }
}
