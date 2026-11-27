package com.nullptr.evernotes.outliner

/**
 * Task checkbox state for an [OutlineNode].
 */
enum class OutlineTaskState {
    None,
    Unchecked,
    Checked,
}

/**
 * Immutable tree node in an [OutlineDocument].
 */
data class OutlineNode(
    val id: String,
    val text: String = "",
    val note: String = "",
    val headingLevel: Int = 0,
    val taskState: OutlineTaskState = OutlineTaskState.None,
    val collapsed: Boolean = false,
    val rawBlock: String? = null,
    val children: List<OutlineNode> = emptyList(),
)

/**
 * Root container representing an entire parsed outline tree.
 */
data class OutlineDocument(
    val roots: List<OutlineNode>,
)

/**
 * Flattened visible row produced by traversing an [OutlineDocument] from a focused root.
 */
data class VisibleOutlineItem(
    val node: OutlineNode,
    val depth: Int,
    val parentId: String?,
    val indexInParent: Int,
    val siblingCount: Int,
    val hasChildren: Boolean,
    val matchedSearch: Boolean = false,
)
