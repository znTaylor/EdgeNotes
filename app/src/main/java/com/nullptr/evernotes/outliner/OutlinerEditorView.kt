package com.nullptr.evernotes.outliner

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowRight
import androidx.compose.material.icons.automirrored.filled.FormatIndentDecrease
import androidx.compose.material.icons.automirrored.filled.FormatIndentIncrease
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.BorderColor
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.FormatBold
import androidx.compose.material.icons.filled.KeyboardHide
import androidx.compose.material.icons.filled.Title
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nullptr.evernotes.i18n.LocalAppLanguage
import com.nullptr.evernotes.i18n.tr
import com.nullptr.evernotes.ui.theme.LocalDarkTheme
import com.nullptr.evernotes.ui.theme.LocalNoteFontFamily
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.roundToInt

internal val INDENT_STEP_DP = 28.dp
internal val ROW_START_PAD_DP = 8.dp
internal val ROW_END_PAD_DP = 12.dp
internal val DRAG_HANDLE_WIDTH_DP = 18.dp
internal val COLLAPSE_SLOT_WIDTH_DP = 16.dp
internal val BULLET_SLOT_WIDTH_DP = 20.dp

internal fun outlinePrefixStartDp(canDrag: Boolean): Dp =
    ROW_START_PAD_DP + if (canDrag) DRAG_HANDLE_WIDTH_DP else 0.dp

internal fun outlineCollapseStartDp(depth: Int, canDrag: Boolean): Dp =
    outlinePrefixStartDp(canDrag) + INDENT_STEP_DP * depth

internal fun outlineBulletCenterDp(depth: Int, canDrag: Boolean): Dp =
    outlineCollapseStartDp(depth, canDrag) + COLLAPSE_SLOT_WIDTH_DP + BULLET_SLOT_WIDTH_DP / 2f

internal fun outlineDragDropDotOffsetDp(targetDepth: Int): Dp =
    outlineBulletCenterDp(targetDepth, canDrag = true)

internal fun resolveFirstVisibleEditableNodeId(
    visibleItems: List<VisibleOutlineItem>,
    visibleItemIndices: List<Int>,
): String? = visibleItemIndices
    .asSequence()
    .filter { it in visibleItems.indices }
    .map { visibleItems[it].node }
    .firstOrNull { it.rawBlock == null }
    ?.id

internal data class OutlinerFocusTransition(
    val nextPendingFocusNodeId: String?,
    val nextLastObservedFocusId: String?,
    val nextWasReadOnly: Boolean,
    val clearActiveNote: Boolean,
)

internal fun resolveOutlinerFocusTransition(
    readOnly: Boolean,
    wasReadOnly: Boolean,
    targetId: String?,
    isTargetEditable: Boolean,
    lastObservedFocusId: String?,
    activeNoteNodeId: String?,
    currentPendingFocusNodeId: String?,
    zoomChanged: Boolean = false,
): OutlinerFocusTransition {
    if (readOnly) {
        return OutlinerFocusTransition(
            nextPendingFocusNodeId = null,
            nextLastObservedFocusId = targetId,
            nextWasReadOnly = true,
            clearActiveNote = true,
        )
    }
    val becameEditable = wasReadOnly
    val clearActiveNote = activeNoteNodeId != null && (targetId != activeNoteNodeId || zoomChanged)
    val effectiveActiveNoteId = if (clearActiveNote) null else activeNoteNodeId
    val focusChanged = targetId != lastObservedFocusId
    val nextPending = if (becameEditable || focusChanged || zoomChanged) {
        if (targetId != null && isTargetEditable && effectiveActiveNoteId != targetId) {
            targetId
        } else if (targetId == null || !isTargetEditable) {
            null
        } else {
            currentPendingFocusNodeId
        }
    } else {
        currentPendingFocusNodeId
    }
    return OutlinerFocusTransition(
        nextPendingFocusNodeId = nextPending,
        nextLastObservedFocusId = targetId,
        nextWasReadOnly = false,
        clearActiveNote = clearActiveNote,
    )
}

private data class OutlineDragState(
    val sourceId: String,
    val selfVisibleIndex: Int,
    val subtreeEndIndex: Int,
    val initialDepth: Int,
    val pointerYInList: Float,
    val totalDragX: Float,
    val targetVisibleIndex: Int,
    val targetDepth: Int,
    val indicatorYInList: Float,
)

internal data class DragPlacement(
    val targetVisibleIndex: Int,
    val targetDepth: Int,
    val indicatorSlot: Int,
    val indicatorYInList: Float,
)

/**
 * Native Jetpack Compose Mubu-style outliner editor with zoom breadcrumbs,
 * IME-safe inline formatting, long-press drag reordering, sub-notes, and a
 * keyboard-pinned quick action toolbar.
 */
@Composable
fun OutlinerEditorView(
    controller: OutlineController,
    state: OutlineState,
    readOnly: Boolean,
    searchQuery: String,
    activeSearchNodeId: String?,
    onContentMutated: () -> Unit,
    onSwitchToRichTextForRawBlock: () -> Unit,
    onDoubleTapNode: (String) -> Unit = {},
    onFirstVisibleEditableNodeChanged: (String?) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val isDark = LocalDarkTheme.current
    val noteFont = LocalNoteFontFamily.current
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val haptic = LocalHapticFeedback.current

    val inlineStyles = remember(colorScheme, isDark) {
        OutlineInlineStyles(
            highlightBgArgb = if (isDark) 0x55E5A93CL else 0x66FFE066L,
            highlightTextArgb = colorScheme.onSurface.toArgb().toLong() and 0xFFFFFFFFL,
            codeBgArgb = colorScheme.surfaceContainerHighest.toArgb().toLong() and 0xFFFFFFFFL,
            markerAlpha = 0.35f,
        )
    }
    @Suppress("DEPRECATION")
    val editVisualTransformation = remember(inlineStyles) {
        OutlineInlineFormatter.editVisualTransformation(inlineStyles)
    }

    val lang = LocalAppLanguage.current
    val visibleItems = remember(state.doc, state.zoomedRootId, searchQuery) {
        controller.visibleItems(searchQuery)
    }
    val breadcrumbs = remember(state.doc, state.zoomedRootId, lang) {
        controller.breadcrumbs()
    }
    val zoomedRootNode = remember(state.doc, state.zoomedRootId) {
        controller.zoomedRootNode()
    }
    val focusedNode = remember(state.doc, state.focusedNodeId) {
        state.focusedNodeId?.let { findOutlineNode(state.doc.roots, it) }
    }

    val listState = rememberLazyListState()
    val listLayoutCoordsState = remember { mutableStateOf<LayoutCoordinates?>(null) }

    var pendingFocusNodeId by remember { mutableStateOf<String?>(null) }
    var lastObservedFocusId by remember { mutableStateOf<String?>(null) }
    var lastObservedZoomedRootId by remember { mutableStateOf<String?>(null) }
    var wasReadOnly by remember { mutableStateOf(true) }
    var activeNoteNodeId by remember { mutableStateOf<String?>(null) }
    var pendingNoteFocusNodeId by remember { mutableStateOf<String?>(null) }
    var dragState by remember { mutableStateOf<OutlineDragState?>(null) }

    val isSearchFiltering = searchQuery.isNotBlank()
    val currentSearchQuery by rememberUpdatedState(searchQuery)
    val currentVisibleItems by rememberUpdatedState(visibleItems)
    val currentOnFirstVisibleEditableNodeChanged by rememberUpdatedState(onFirstVisibleEditableNodeChanged)
    val depthStepPx = with(density) { INDENT_STEP_DP.toPx() }

    LaunchedEffect(isSearchFiltering) {
        if (isSearchFiltering) {
            dragState = null
        }
    }

    LaunchedEffect(state.focusedNodeId, state.zoomedRootId, readOnly) {
        val targetId = state.focusedNodeId
        val targetNode = targetId?.let { findOutlineNode(state.doc.roots, it) }
        val zoomChanged = state.zoomedRootId != lastObservedZoomedRootId
        val transition = resolveOutlinerFocusTransition(
            readOnly = readOnly,
            wasReadOnly = wasReadOnly,
            targetId = targetId,
            isTargetEditable = targetNode != null && targetNode.rawBlock == null,
            lastObservedFocusId = lastObservedFocusId,
            activeNoteNodeId = activeNoteNodeId,
            currentPendingFocusNodeId = pendingFocusNodeId,
            zoomChanged = zoomChanged,
        )
        pendingFocusNodeId = transition.nextPendingFocusNodeId
        lastObservedFocusId = transition.nextLastObservedFocusId
        lastObservedZoomedRootId = state.zoomedRootId
        wasReadOnly = transition.nextWasReadOnly
        if (transition.clearActiveNote) {
            activeNoteNodeId = null
            pendingNoteFocusNodeId = null
        }
        if (readOnly) {
            return@LaunchedEffect
        }
        if (targetId != null) {
            val idx = visibleItems.indexOfFirst { it.node.id == targetId }
            if (idx >= 0) {
                val alreadyVisible = listState.layoutInfo.visibleItemsInfo.any { it.index == idx }
                if (!alreadyVisible) {
                    listState.animateScrollToItem(idx)
                }
            }
        }
    }

    LaunchedEffect(activeSearchNodeId, state.zoomedRootId) {
        val targetId = activeSearchNodeId ?: return@LaunchedEffect
        val idx = visibleItems.indexOfFirst { it.node.id == targetId }
        if (idx >= 0) {
            listState.animateScrollToItem(idx)
        }
    }

    LaunchedEffect(state.doc) {
        val noteId = activeNoteNodeId ?: return@LaunchedEffect
        if (findOutlineNode(state.doc.roots, noteId) == null) {
            activeNoteNodeId = null
        }
    }

    LaunchedEffect(visibleItems, listState) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.map { it.index } }
            .distinctUntilChanged()
            .collect { indices ->
                currentOnFirstVisibleEditableNodeChanged(
                    resolveFirstVisibleEditableNodeId(currentVisibleItems, indices),
                )
            }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding(),
    ) {
        if (state.zoomedRootId != null) {
            ZoomBreadcrumbBar(
                breadcrumbs = breadcrumbs,
                onSelect = { targetId -> controller.zoomTo(targetId) },
            )
            zoomedRootNode?.takeIf { it.rawBlock == null }?.let { rootNode ->
                ZoomedRootHeader(
                    node = rootNode,
                    controller = controller,
                    state = state,
                    readOnly = readOnly,
                    isActiveSearchMatch = rootNode.id == activeSearchNodeId,
                    inlineStyles = inlineStyles,
                    editVisualTransformation = editVisualTransformation,
                    noteFont = noteFont,
                    pendingFocusNodeId = pendingFocusNodeId,
                    onConsumeFocusRequest = { id ->
                        if (pendingFocusNodeId == id) pendingFocusNodeId = null
                    },
                    isNoteExpanded = rootNode.note.isNotEmpty() || activeNoteNodeId == rootNode.id,
                    isNoteEditing = !readOnly && activeNoteNodeId == rootNode.id,
                    pendingNoteFocus = !readOnly && pendingNoteFocusNodeId == rootNode.id,
                    onConsumeNoteFocus = { id ->
                        if (pendingNoteFocusNodeId == id) pendingNoteFocusNodeId = null
                    },
                    onRequestNoteEdit = {
                        activeNoteNodeId = rootNode.id
                        pendingNoteFocusNodeId = rootNode.id
                        lastObservedFocusId = rootNode.id
                        pendingFocusNodeId = null
                        if (state.focusedNodeId != rootNode.id) {
                            controller.focusNode(rootNode.id, rootNode.text.length, rootNode.text.length)
                        }
                    },
                    onNoteFocusGain = {
                        if (state.focusedNodeId != rootNode.id) {
                            lastObservedFocusId = rootNode.id
                            pendingFocusNodeId = null
                            controller.focusNode(rootNode.id, rootNode.text.length, rootNode.text.length)
                        }
                    },
                    onNoteBlur = {
                        if (activeNoteNodeId == rootNode.id) {
                            activeNoteNodeId = null
                        }
                    },
                    onContentMutated = onContentMutated,
                    onDoubleTapNode = onDoubleTapNode,
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .onGloballyPositioned { listLayoutCoordsState.value = it },
            ) {
                itemsIndexed(
                    items = visibleItems,
                    key = { _, item -> item.node.id },
                ) { index, item ->
                    val node = item.node
                    val isBeingDragged = dragState?.let {
                        index in it.selfVisibleIndex..it.subtreeEndIndex
                    } == true

                    DisposableEffect(node.id) {
                        onDispose {
                            if (dragState?.sourceId == node.id) {
                                dragState = null
                            }
                        }
                    }

                    OutlineRow(
                        item = item,
                        controller = controller,
                        state = state,
                        readOnly = readOnly,
                        isSearchFiltering = isSearchFiltering,
                        isActiveSearchMatch = node.id == activeSearchNodeId,
                        isBeingDragged = isBeingDragged,
                        inlineStyles = inlineStyles,
                        editVisualTransformation = editVisualTransformation,
                        noteFont = noteFont,
                        pendingFocusNodeId = pendingFocusNodeId,
                        onConsumeFocusRequest = { id ->
                            if (pendingFocusNodeId == id) pendingFocusNodeId = null
                        },
                        isNoteExpanded = node.note.isNotEmpty() || activeNoteNodeId == node.id,
                        isNoteEditing = !readOnly && activeNoteNodeId == node.id,
                        pendingNoteFocus = !readOnly && pendingNoteFocusNodeId == node.id,
                        onConsumeNoteFocus = { id ->
                            if (pendingNoteFocusNodeId == id) pendingNoteFocusNodeId = null
                        },
                        onRequestNoteEdit = { id ->
                            activeNoteNodeId = id
                            pendingNoteFocusNodeId = id
                            lastObservedFocusId = id
                            pendingFocusNodeId = null
                            if (state.focusedNodeId != id) {
                                controller.focusNode(id, node.text.length, node.text.length)
                            }
                        },
                        onNoteFocusGain = { id ->
                            if (state.focusedNodeId != id) {
                                lastObservedFocusId = id
                                pendingFocusNodeId = null
                                controller.focusNode(id, node.text.length, node.text.length)
                            }
                        },
                        onNoteBlur = { id, _ ->
                            if (activeNoteNodeId == id) {
                                activeNoteNodeId = null
                            }
                        },
                        onContentMutated = onContentMutated,
                        onSwitchToRichTextForRawBlock = onSwitchToRichTextForRawBlock,
                        onDoubleTapNode = onDoubleTapNode,
                        onStartDrag = { handleCoords, startOffset ->
                            if (readOnly || currentSearchQuery.isNotBlank()) return@OutlineRow
                            val itemsSnapshot = currentVisibleItems
                            val selfIdx = itemsSnapshot.indexOfFirst { it.node.id == node.id }
                            if (selfIdx < 0) return@OutlineRow
                            val sourceDepth = itemsSnapshot[selfIdx].depth
                            var endIdx = selfIdx
                            while (endIdx + 1 < itemsSnapshot.size &&
                                itemsSnapshot[endIdx + 1].depth > sourceDepth
                            ) {
                                endIdx++
                            }
                            val listCoords = listLayoutCoordsState.value
                            val startYInList = if (
                                listCoords != null &&
                                handleCoords != null &&
                                listCoords.isAttached &&
                                handleCoords.isAttached
                            ) {
                                listCoords.localPositionOf(handleCoords, Offset.Zero).y + startOffset.y
                            } else {
                                listState.layoutInfo.visibleItemsInfo
                                    .firstOrNull { it.index == selfIdx }
                                    ?.let { it.offset + startOffset.y }
                                    ?: 0f
                            }
                            val placement = computeDragPlacement(
                                items = itemsSnapshot,
                                selfIndex = selfIdx,
                                subtreeEndIndex = endIdx,
                                initialDepth = sourceDepth,
                                pointerYInList = startYInList,
                                totalDragX = 0f,
                                depthStepPx = depthStepPx,
                                visibleInfos = listState.layoutInfo.visibleItemsInfo,
                                viewportHeight = listState.layoutInfo.viewportSize.height.toFloat(),
                            )
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            dragState = OutlineDragState(
                                sourceId = node.id,
                                selfVisibleIndex = selfIdx,
                                subtreeEndIndex = endIdx,
                                initialDepth = sourceDepth,
                                pointerYInList = startYInList,
                                totalDragX = 0f,
                                targetVisibleIndex = placement.targetVisibleIndex,
                                targetDepth = placement.targetDepth,
                                indicatorYInList = placement.indicatorYInList,
                            )
                        },
                        onDragDelta = { delta ->
                            if (readOnly || currentSearchQuery.isNotBlank()) {
                                dragState = null
                                return@OutlineRow
                            }
                            val current = dragState ?: return@OutlineRow
                            if (current.sourceId != node.id) return@OutlineRow
                            val nextY = current.pointerYInList + delta.y
                            val nextX = current.totalDragX + delta.x
                            val placement = computeDragPlacement(
                                items = currentVisibleItems,
                                selfIndex = current.selfVisibleIndex,
                                subtreeEndIndex = current.subtreeEndIndex,
                                initialDepth = current.initialDepth,
                                pointerYInList = nextY,
                                totalDragX = nextX,
                                depthStepPx = depthStepPx,
                                visibleInfos = listState.layoutInfo.visibleItemsInfo,
                                viewportHeight = listState.layoutInfo.viewportSize.height.toFloat(),
                            )
                            dragState = current.copy(
                                pointerYInList = nextY,
                                totalDragX = nextX,
                                targetVisibleIndex = placement.targetVisibleIndex,
                                targetDepth = placement.targetDepth,
                                indicatorYInList = placement.indicatorYInList,
                            )
                        },
                        onEndDrag = { commit ->
                            val active = dragState
                            dragState = null
                            if (commit &&
                                !readOnly &&
                                currentSearchQuery.isBlank() &&
                                active != null &&
                                active.sourceId == node.id
                            ) {
                                if (controller.dragMove(
                                        sourceId = active.sourceId,
                                        targetVisibleIndex = active.targetVisibleIndex,
                                        targetDepth = active.targetDepth,
                                    )
                                ) {
                                    onContentMutated()
                                }
                            }
                        },
                    )
                }

                if (zoomedRootNode != null && visibleItems.isEmpty() && !isSearchFiltering) {
                    if (!readOnly) {
                        item(key = "__outliner_empty_add_child__") {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillParentMaxWidth()
                                    .clickable {
                                        val newId = controller.addChild(zoomedRootNode.id)
                                        if (newId.isNotEmpty()) {
                                            pendingFocusNodeId = newId
                                            onContentMutated()
                                        }
                                    }
                                    .padding(
                                        start = outlineCollapseStartDp(0, canDrag = true) + COLLAPSE_SLOT_WIDTH_DP,
                                        end = ROW_END_PAD_DP,
                                        top = 10.dp,
                                        bottom = 10.dp,
                                    ),
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.width(BULLET_SLOT_WIDTH_DP),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(5.5.dp)
                                            .clip(CircleShape)
                                            .background(colorScheme.onSurfaceVariant.copy(alpha = 0.4f)),
                                    )
                                }
                                Text(
                                    text = tr("添加子项…", "Add child…"),
                                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = noteFont),
                                    color = colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                                )
                            }
                        }
                    } else {
                        item(key = "__outliner_empty_readonly_hint__") {
                            Text(
                                text = tr("暂无子项，双击可编辑", "No children yet. Double-tap to edit"),
                                style = MaterialTheme.typography.bodyMedium.copy(fontFamily = noteFont),
                                color = colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                modifier = Modifier
                                    .fillParentMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 14.dp),
                            )
                        }
                    }
                }

                if (!readOnly) {
                    item(key = "__outliner_trailing_space__") {
                        Spacer(
                            modifier = Modifier
                                .fillParentMaxWidth()
                                .height(120.dp)
                                .clickable(
                                    interactionSource = null,
                                    indication = null,
                                ) {
                                    val lastEditable = visibleItems.lastOrNull { it.node.rawBlock == null }?.node
                                    if (lastEditable != null) {
                                        controller.focusNode(
                                            lastEditable.id,
                                            lastEditable.text.length,
                                            lastEditable.text.length,
                                        )
                                        pendingFocusNodeId = lastEditable.id
                                    } else if (!isSearchFiltering) {
                                        val newId = controller.addChild(state.zoomedRootId)
                                        if (newId.isNotEmpty()) {
                                            pendingFocusNodeId = newId
                                            onContentMutated()
                                        }
                                    }
                                },
                        )
                    }
                }
            }

            dragState?.let { activeDrag ->
                val accent = colorScheme.primary
                val dotOffsetX = with(density) {
                    outlineDragDropDotOffsetDp(activeDrag.targetDepth).toPx()
                }
                val endPadPx = with(density) { ROW_END_PAD_DP.toPx() }
                val strokePx = with(density) { 2.dp.toPx() }
                val dotRadiusPx = with(density) { 4.dp.toPx() }
                val haloRadiusPx = with(density) { 8.dp.toPx() }

                Canvas(modifier = Modifier.fillMaxSize()) {
                    val y = activeDrag.indicatorYInList.coerceIn(2f, size.height - 2f)
                    val startX = dotOffsetX.coerceIn(0f, size.width - endPadPx - 12f)
                    drawCircle(
                        color = accent.copy(alpha = 0.22f),
                        radius = haloRadiusPx,
                        center = Offset(startX, y),
                    )
                    drawCircle(
                        color = accent,
                        radius = dotRadiusPx,
                        center = Offset(startX, y),
                    )
                    drawLine(
                        color = accent,
                        start = Offset(startX + dotRadiusPx, y),
                        end = Offset((size.width - endPadPx).coerceAtLeast(startX + dotRadiusPx), y),
                        strokeWidth = strokePx,
                    )
                }
            }
        }

        if (!readOnly) {
            OutlinerToolbar(
                controller = controller,
                state = state,
                focusedNode = focusedNode,
                isNoteExpandedForFocused = focusedNode != null &&
                    (activeNoteNodeId == focusedNode.id || focusedNode.note.isNotEmpty()),
                onToggleNote = { nodeId ->
                    val current = findOutlineNode(state.doc.roots, nodeId)
                    if (activeNoteNodeId == nodeId) {
                        activeNoteNodeId = null
                        pendingNoteFocusNodeId = null
                        pendingFocusNodeId = nodeId
                    } else {
                        activeNoteNodeId = nodeId
                        pendingNoteFocusNodeId = nodeId
                        lastObservedFocusId = nodeId
                        pendingFocusNodeId = null
                        if (state.focusedNodeId != nodeId && current != null) {
                            controller.focusNode(nodeId, current.text.length, current.text.length)
                        }
                    }
                },
                onHideKeyboard = {
                    keyboardController?.hide()
                    focusManager.clearFocus()
                },
                onContentMutated = onContentMutated,
            )
        }
    }
}

@Composable
private fun ZoomBreadcrumbBar(
    breadcrumbs: List<BreadcrumbItem>,
    onSelect: (String?) -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val scrollState = rememberScrollState()
    LaunchedEffect(breadcrumbs.size) {
        scrollState.animateScrollTo(scrollState.maxValue)
    }

    Surface(
        color = colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(scrollState)
                    .padding(horizontal = 12.dp, vertical = 7.dp),
            ) {
                breadcrumbs.forEachIndexed { index, crumb ->
                    val isLast = index == breadcrumbs.lastIndex
                    if (index > 0) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            tint = colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                            modifier = Modifier
                                .padding(horizontal = 2.dp)
                                .size(16.dp),
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (isLast) colorScheme.primaryContainer else colorScheme.surfaceContainerHigh,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(enabled = !isLast) { onSelect(crumb.nodeId) },
                    ) {
                        Text(
                            text = crumb.label,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = if (isLast) FontWeight.SemiBold else FontWeight.Normal,
                            ),
                            color = if (isLast) colorScheme.onPrimaryContainer else colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
            }
            HorizontalDivider(color = colorScheme.outlineVariant.copy(alpha = 0.5f))
        }
    }
}

@Composable
private fun ZoomedRootHeader(
    node: OutlineNode,
    controller: OutlineController,
    state: OutlineState,
    readOnly: Boolean,
    isActiveSearchMatch: Boolean,
    inlineStyles: OutlineInlineStyles,
    @Suppress("DEPRECATION") editVisualTransformation: VisualTransformation,
    noteFont: FontFamily?,
    pendingFocusNodeId: String?,
    onConsumeFocusRequest: (String) -> Unit,
    isNoteExpanded: Boolean,
    isNoteEditing: Boolean,
    pendingNoteFocus: Boolean,
    onConsumeNoteFocus: (String) -> Unit,
    onRequestNoteEdit: () -> Unit,
    onNoteFocusGain: () -> Unit,
    onNoteBlur: (String) -> Unit,
    onContentMutated: () -> Unit,
    onDoubleTapNode: (String) -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val isFocusedNode = !readOnly && state.focusedNodeId == node.id && node.rawBlock == null
    val currentOnDoubleTapNode by rememberUpdatedState(onDoubleTapNode)
    val titleStyle = zoomedRootTextStyle(
        headingLevel = node.headingLevel,
        checked = node.taskState == OutlineTaskState.Checked,
        noteFont = noteFont,
        normalColor = colorScheme.onSurface,
        checkedColor = colorScheme.onSurface.copy(alpha = 0.45f),
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                if (isActiveSearchMatch) colorScheme.primaryContainer.copy(alpha = 0.32f) else Color.Transparent,
            ),
    ) {
        Row(
            verticalAlignment = Alignment.Top,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 10.dp),
        ) {
            if (node.taskState != OutlineTaskState.None) {
                OutlineTaskCheckbox(
                    checked = node.taskState == OutlineTaskState.Checked,
                    readOnly = readOnly,
                    boxSize = 18.dp,
                    slotModifier = Modifier.padding(top = 5.dp),
                    onToggle = {
                        controller.toggleTask(node.id)
                        onContentMutated()
                    },
                )
                Spacer(Modifier.width(8.dp))
            }

            Column(modifier = Modifier.weight(1f)) {
                if (isFocusedNode) {
                    FocusedOutlineNodeTextField(
                        node = node,
                        controller = controller,
                        state = state,
                        textStyle = titleStyle,
                        editVisualTransformation = editVisualTransformation,
                        shouldRequestFocus = pendingFocusNodeId == node.id,
                        onConsumeFocusRequest = { onConsumeFocusRequest(node.id) },
                        onContentMutated = onContentMutated,
                        placeholder = tr("输入标题…", "Enter title…"),
                    )
                } else {
                    val formatted = remember(node.text, inlineStyles) {
                        OutlineInlineFormatter.formatReadOnly(node.text, inlineStyles)
                    }
                    Box(
                        contentAlignment = Alignment.CenterStart,
                        modifier = Modifier
                            .fillMaxWidth()
                            .let { mod ->
                                if (!readOnly) {
                                    mod.clickable(
                                        interactionSource = null,
                                        indication = null,
                                    ) {
                                        controller.focusNode(node.id, node.text.length, node.text.length)
                                    }
                                } else {
                                    mod.pointerInput(readOnly, node.id) {
                                        detectTapGestures(
                                            onDoubleTap = { currentOnDoubleTapNode(node.id) },
                                        )
                                    }
                                }
                            }
                            .padding(vertical = 2.dp),
                    ) {
                        if (node.text.isEmpty()) {
                            Text(
                                text = tr("无标题", "Untitled"),
                                style = titleStyle.copy(
                                    color = colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                                ),
                            )
                        } else {
                            Text(
                                text = formatted,
                                style = titleStyle,
                            )
                        }
                    }
                }

                if (isNoteExpanded) {
                    OutlineSubNoteBlock(
                        node = node,
                        controller = controller,
                        readOnly = readOnly,
                        isEditing = isNoteEditing,
                        pendingFocus = pendingNoteFocus,
                        noteFont = noteFont,
                        onConsumeFocus = { onConsumeNoteFocus(node.id) },
                        onRequestEdit = onRequestNoteEdit,
                        onFocusGain = onNoteFocusGain,
                        onBlur = onNoteBlur,
                        onContentMutated = onContentMutated,
                    )
                }
            }
        }
        HorizontalDivider(
            color = colorScheme.outlineVariant.copy(alpha = 0.35f),
            modifier = Modifier.padding(horizontal = 16.dp),
        )
    }
}

@Composable
private fun OutlineTaskCheckbox(
    checked: Boolean,
    readOnly: Boolean,
    boxSize: Dp,
    slotModifier: Modifier,
    onToggle: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    Box(
        contentAlignment = Alignment.Center,
        modifier = slotModifier
            .clip(RoundedCornerShape(6.dp))
            .clickable(enabled = !readOnly, onClick = onToggle),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(boxSize)
                .clip(RoundedCornerShape(5.dp))
                .background(if (checked) colorScheme.primary else Color.Transparent)
                .border(
                    width = 1.5.dp,
                    color = if (checked) colorScheme.primary else colorScheme.outline,
                    shape = RoundedCornerShape(5.dp),
                ),
        ) {
            if (checked) {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = tr("已完成", "Completed"),
                    tint = colorScheme.onPrimary,
                    modifier = Modifier.size(12.dp),
                )
            }
        }
    }
}

@Composable
private fun OutlineRow(
    item: VisibleOutlineItem,
    controller: OutlineController,
    state: OutlineState,
    readOnly: Boolean,
    isSearchFiltering: Boolean,
    isActiveSearchMatch: Boolean,
    isBeingDragged: Boolean,
    inlineStyles: OutlineInlineStyles,
    @Suppress("DEPRECATION") editVisualTransformation: VisualTransformation,
    noteFont: FontFamily?,
    pendingFocusNodeId: String?,
    onConsumeFocusRequest: (String) -> Unit,
    isNoteExpanded: Boolean,
    isNoteEditing: Boolean,
    pendingNoteFocus: Boolean,
    onConsumeNoteFocus: (String) -> Unit,
    onRequestNoteEdit: (String) -> Unit,
    onNoteFocusGain: (String) -> Unit,
    onNoteBlur: (String, String) -> Unit,
    onContentMutated: () -> Unit,
    onSwitchToRichTextForRawBlock: () -> Unit,
    onDoubleTapNode: (String) -> Unit,
    onStartDrag: (LayoutCoordinates?, Offset) -> Unit,
    onDragDelta: (Offset) -> Unit,
    onEndDrag: (commit: Boolean) -> Unit,
) {
    val node = item.node
    val colorScheme = MaterialTheme.colorScheme
    val guideColor = colorScheme.outlineVariant.copy(alpha = 0.45f)
    val isFocusedNode = !readOnly && state.focusedNodeId == node.id && node.rawBlock == null
    val canDrag = !readOnly && !isSearchFiltering && node.id != state.zoomedRootId
    val currentOnDoubleTapNode by rememberUpdatedState(onDoubleTapNode)

    val rowBg = when {
        isActiveSearchMatch -> colorScheme.primaryContainer.copy(alpha = 0.48f)
        item.matchedSearch -> colorScheme.primaryContainer.copy(alpha = 0.22f)
        else -> Color.Transparent
    }

    var handleCoords by remember(node.id) { mutableStateOf<LayoutCoordinates?>(null) }

    Row(
        verticalAlignment = Alignment.Top,
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (isBeingDragged) 0.45f else 1f)
            .background(rowBg)
            .drawBehind {
                if (item.depth > 0) {
                    val strokePx = 1.dp.toPx()
                    for (level in 0 until item.depth) {
                        val x = outlineBulletCenterDp(level, canDrag).toPx()
                        drawLine(
                            color = guideColor,
                            start = Offset(x, 0f),
                            end = Offset(x, size.height),
                            strokeWidth = strokePx,
                        )
                    }
                }
            }
            .padding(
                start = ROW_START_PAD_DP,
                end = ROW_END_PAD_DP,
                top = 4.dp,
                bottom = 4.dp,
            ),
    ) {
        val prefixHeight = when (node.headingLevel) {
            1 -> 28.dp
            2 -> 26.dp
            else -> 24.dp
        }

        if (canDrag) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .width(DRAG_HANDLE_WIDTH_DP)
                    .height(prefixHeight)
                    .onGloballyPositioned { handleCoords = it }
                    .pointerInput(node.id, readOnly, canDrag) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = { offset -> onStartDrag(handleCoords, offset) },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                onDragDelta(dragAmount)
                            },
                            onDragEnd = { onEndDrag(true) },
                            onDragCancel = { onEndDrag(false) },
                        )
                    },
            ) {
                Icon(
                    imageVector = Icons.Filled.DragIndicator,
                    contentDescription = tr("拖拽调序", "Drag to reorder"),
                    tint = colorScheme.onSurfaceVariant.copy(alpha = 0.38f),
                    modifier = Modifier.size(14.dp),
                )
            }
        }

        if (item.depth > 0) {
            Spacer(Modifier.width(INDENT_STEP_DP * item.depth))
        }

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .width(COLLAPSE_SLOT_WIDTH_DP)
                .height(prefixHeight)
                .let { mod ->
                    if (item.hasChildren) {
                        mod
                            .clip(CircleShape)
                            .clickable { controller.toggleCollapse(node.id) }
                    } else {
                        mod
                    }
                },
        ) {
            if (item.hasChildren) {
                Icon(
                    imageVector = if (node.collapsed) {
                        Icons.AutoMirrored.Filled.ArrowRight
                    } else {
                        Icons.Filled.ArrowDropDown
                    },
                    contentDescription = if (node.collapsed) tr("展开", "Expand") else tr("折叠", "Collapse"),
                    tint = colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                    modifier = Modifier.size(16.dp),
                )
            }
        }

        if (node.rawBlock == null) {
            if (node.taskState != OutlineTaskState.None) {
                OutlineTaskCheckbox(
                    checked = node.taskState == OutlineTaskState.Checked,
                    readOnly = readOnly,
                    boxSize = 17.dp,
                    slotModifier = Modifier
                        .width(BULLET_SLOT_WIDTH_DP)
                        .height(prefixHeight),
                    onToggle = {
                        controller.toggleTask(node.id)
                        onContentMutated()
                    },
                )
            } else {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .width(BULLET_SLOT_WIDTH_DP)
                        .height(prefixHeight)
                        .clip(CircleShape)
                        .clickable { controller.zoomTo(node.id) },
                ) {
                    if (item.hasChildren) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(15.dp)
                                .clip(CircleShape)
                                .background(
                                    if (node.collapsed) {
                                        colorScheme.primary.copy(alpha = 0.24f)
                                    } else {
                                        colorScheme.outlineVariant.copy(alpha = 0.55f)
                                    },
                                ),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (node.collapsed) {
                                            colorScheme.primary
                                        } else {
                                            colorScheme.onSurface.copy(alpha = 0.78f)
                                        },
                                    ),
                            )
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .size(5.5.dp)
                                .clip(CircleShape)
                                .background(colorScheme.onSurfaceVariant.copy(alpha = 0.72f)),
                        )
                    }
                }
            }
        } else {
            Spacer(Modifier.width(4.dp))
        }

        Column(modifier = Modifier.weight(1f)) {
            if (node.rawBlock != null) {
                RawBlockCard(
                    rawBlock = node.rawBlock,
                    onClick = onSwitchToRichTextForRawBlock,
                )
            } else {
                val baseTextStyle = outlineNodeTextStyle(
                    headingLevel = node.headingLevel,
                    checked = node.taskState == OutlineTaskState.Checked,
                    noteFont = noteFont,
                    normalColor = colorScheme.onSurface,
                    checkedColor = colorScheme.onSurface.copy(alpha = 0.45f),
                )

                if (isFocusedNode) {
                    FocusedOutlineNodeTextField(
                        node = node,
                        controller = controller,
                        state = state,
                        textStyle = baseTextStyle,
                        editVisualTransformation = editVisualTransformation,
                        shouldRequestFocus = pendingFocusNodeId == node.id,
                        onConsumeFocusRequest = { onConsumeFocusRequest(node.id) },
                        onContentMutated = onContentMutated,
                    )
                } else {
                    val formatted = remember(node.text, inlineStyles) {
                        OutlineInlineFormatter.formatReadOnly(node.text, inlineStyles)
                    }
                    Box(
                        contentAlignment = Alignment.CenterStart,
                        modifier = Modifier
                            .fillMaxWidth()
                            .let { mod ->
                                if (!readOnly) {
                                    mod.clickable(
                                        interactionSource = null,
                                        indication = null,
                                    ) {
                                        controller.focusNode(node.id, node.text.length, node.text.length)
                                    }
                                } else {
                                    mod.pointerInput(readOnly, node.id) {
                                        detectTapGestures(
                                            onDoubleTap = { currentOnDoubleTapNode(node.id) },
                                        )
                                    }
                                }
                            }
                            .padding(vertical = 2.dp),
                    ) {
                        if (node.text.isEmpty()) {
                            Text(
                                text = if (readOnly) " " else tr("输入内容…", "Type something…"),
                                style = baseTextStyle.copy(
                                    color = colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                                ),
                            )
                        } else {
                            Text(
                                text = formatted,
                                style = baseTextStyle,
                            )
                        }
                    }
                }

                if (isNoteExpanded) {
                    OutlineSubNoteBlock(
                        node = node,
                        controller = controller,
                        readOnly = readOnly,
                        isEditing = isNoteEditing,
                        pendingFocus = pendingNoteFocus,
                        noteFont = noteFont,
                        onConsumeFocus = { onConsumeNoteFocus(node.id) },
                        onRequestEdit = { onRequestNoteEdit(node.id) },
                        onFocusGain = { onNoteFocusGain(node.id) },
                        onBlur = { currentNote -> onNoteBlur(node.id, currentNote) },
                        onContentMutated = onContentMutated,
                    )
                }
            }
        }
    }
}

@Composable
private fun FocusedOutlineNodeTextField(
    node: OutlineNode,
    controller: OutlineController,
    state: OutlineState,
    textStyle: TextStyle,
    @Suppress("DEPRECATION") editVisualTransformation: VisualTransformation,
    shouldRequestFocus: Boolean,
    onConsumeFocusRequest: () -> Unit,
    onContentMutated: () -> Unit,
    placeholder: String? = null,
) {
    val resolvedPlaceholder = placeholder ?: tr("输入内容…", "Type something…")
    val colorScheme = MaterialTheme.colorScheme
    val focusRequester = remember(node.id) { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    val clampedStart = state.selectionStart.coerceIn(0, node.text.length)
    val clampedEnd = state.selectionEnd.coerceIn(0, node.text.length)

    var tfv by remember(node.id) {
        mutableStateOf(TextFieldValue(node.text, TextRange(clampedStart, clampedEnd)))
    }
    var lastSyncedRevision by remember(node.id) { mutableIntStateOf(state.revision) }
    var lastSyncedText by remember(node.id) { mutableStateOf(node.text) }

    if (state.revision != lastSyncedRevision) {
        val targetRange = TextRange(clampedStart, clampedEnd)
        val externalTextChanged = node.text != lastSyncedText && node.text != tfv.text
        val externalSelectionChanged = node.text == tfv.text && tfv.selection != targetRange
        if (externalTextChanged || externalSelectionChanged) {
            tfv = TextFieldValue(node.text, targetRange)
        }
        lastSyncedRevision = state.revision
        lastSyncedText = node.text
    }

    LaunchedEffect(shouldRequestFocus) {
        if (shouldRequestFocus) {
            val focused = runCatching { focusRequester.requestFocus() }.isSuccess
            if (focused) {
                keyboardController?.show()
            }
            onConsumeFocusRequest()
        }
    }

    @Suppress("DEPRECATION")
    BasicTextField(
        value = tfv,
        onValueChange = { next ->
            val livePrevText = tfv.text
            if (next.text.contains('\n')) {
                handleNewlineInput(
                    nodeId = node.id,
                    currentNodeText = livePrevText,
                    rawNewText = next.text,
                    controller = controller,
                    onContentMutated = onContentMutated,
                )
                return@BasicTextField
            }
            tfv = next
            if (next.text != livePrevText) {
                controller.updateText(
                    nodeId = node.id,
                    newText = next.text,
                    selectionStart = next.selection.start,
                    selectionEnd = next.selection.end,
                )
                onContentMutated()
            } else {
                controller.focusNode(
                    nodeId = node.id,
                    selectionStart = next.selection.start,
                    selectionEnd = next.selection.end,
                )
            }
        },
        textStyle = textStyle,
        cursorBrush = SolidColor(colorScheme.primary),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        visualTransformation = editVisualTransformation,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .focusRequester(focusRequester)
            .onFocusChanged { focusState ->
                if (focusState.isFocused && state.focusedNodeId != node.id) {
                    controller.focusNode(node.id, tfv.selection.start, tfv.selection.end)
                }
            }
            .onPreviewKeyEvent { keyEvent ->
                if (keyEvent.type != KeyEventType.KeyDown || tfv.composition != null) {
                    return@onPreviewKeyEvent false
                }
                when (keyEvent.key) {
                    Key.Enter, Key.NumPadEnter -> {
                        if (!keyEvent.isShiftPressed) {
                            val prevRev = controller.state.revision
                            controller.enterAt(node.id, tfv.selection.start)
                            if (controller.state.revision != prevRev) {
                                onContentMutated()
                            }
                            true
                        } else {
                            false
                        }
                    }
                    Key.Backspace -> {
                        if (tfv.selection.collapsed && tfv.selection.start == 0) {
                            val prevRev = controller.state.revision
                            controller.backspaceAtStart(node.id)
                            if (controller.state.revision != prevRev) {
                                onContentMutated()
                            }
                            true
                        } else {
                            false
                        }
                    }
                    Key.Tab -> {
                        val changed = if (keyEvent.isShiftPressed) {
                            controller.outdent(node.id)
                        } else {
                            controller.indent(node.id)
                        }
                        if (changed) onContentMutated()
                        true
                    }
                    else -> false
                }
            },
        decorationBox = { innerTextField ->
            Box(Modifier.fillMaxWidth()) {
                if (tfv.text.isEmpty()) {
                    Text(
                        text = resolvedPlaceholder,
                        style = textStyle.copy(
                            color = colorScheme.onSurfaceVariant.copy(alpha = 0.42f),
                        ),
                    )
                }
                innerTextField()
            }
        },
    )
}

@Composable
private fun OutlineSubNoteBlock(
    node: OutlineNode,
    controller: OutlineController,
    readOnly: Boolean,
    isEditing: Boolean,
    pendingFocus: Boolean,
    noteFont: FontFamily?,
    onConsumeFocus: () -> Unit,
    onRequestEdit: () -> Unit,
    onFocusGain: () -> Unit,
    onBlur: (String) -> Unit,
    onContentMutated: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val noteStyle = TextStyle(
        fontSize = 12.5.sp,
        lineHeight = 18.sp,
        fontFamily = noteFont,
        color = colorScheme.onSurfaceVariant,
    )

    if (!isEditing || readOnly) {
        if (node.note.isNotEmpty()) {
            Text(
                text = node.note,
                style = noteStyle,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp, bottom = 2.dp)
                    .let { mod ->
                        if (!readOnly) {
                            mod.clickable(
                                interactionSource = null,
                                indication = null,
                                onClick = onRequestEdit,
                            )
                        } else {
                            mod
                        }
                    },
            )
        }
        return
    }

    val noteFocusRequester = remember(node.id) { FocusRequester() }
    val noteFieldState = remember(node.id) { TextFieldState(node.note) }
    val latestNote by rememberUpdatedState(node.note)
    var everFocused by remember(node.id) { mutableStateOf(false) }

    LaunchedEffect(node.note) {
        if (noteFieldState.text.toString() != node.note) {
            noteFieldState.setTextAndPlaceCursorAtEnd(node.note)
        }
    }

    LaunchedEffect(noteFieldState) {
        snapshotFlow { noteFieldState.text.toString() }.collect { updated ->
            if (updated != latestNote) {
                val prevRev = controller.state.revision
                controller.updateNote(node.id, updated)
                if (controller.state.revision != prevRev) {
                    onContentMutated()
                }
            }
        }
    }

    LaunchedEffect(pendingFocus) {
        if (pendingFocus) {
            runCatching { noteFocusRequester.requestFocus() }
            onConsumeFocus()
        }
    }

    BasicTextField(
        state = noteFieldState,
        textStyle = noteStyle,
        cursorBrush = SolidColor(colorScheme.primary),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp, bottom = 2.dp)
            .focusRequester(noteFocusRequester)
            .onFocusChanged { focusState ->
                if (focusState.isFocused) {
                    everFocused = true
                    onFocusGain()
                } else if (everFocused) {
                    val current = noteFieldState.text.toString()
                    if (current != latestNote) {
                        val prevRev = controller.state.revision
                        controller.updateNote(node.id, current)
                        if (controller.state.revision != prevRev) {
                            onContentMutated()
                        }
                    }
                    onBlur(current)
                }
            },
        decorator = TextFieldDecorator { innerTextField ->
            Box(Modifier.fillMaxWidth()) {
                if (noteFieldState.text.isEmpty()) {
                    Text(
                        text = tr("添加备注…", "Add note…"),
                        style = noteStyle.copy(
                            color = colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                        ),
                    )
                }
                innerTextField()
            }
        },
    )
}

@Composable
private fun RawBlockCard(
    rawBlock: String,
    onClick: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val lang = LocalAppLanguage.current
    val summary = remember(rawBlock, lang) { OutlineMarkdownCodec.plainSummary(rawBlock) }
    val preview = remember(rawBlock) {
        rawBlock.replace("\r\n", "\n").replace("\r", "\n")
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .take(2)
            .joinToString("\n")
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, colorScheme.outlineVariant.copy(alpha = 0.7f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = colorScheme.primaryContainer.copy(alpha = 0.75f),
                ) {
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.labelSmall,
                        color = colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                Text(
                    text = tr("在富文本模式下编辑", "Edit in Rich Text mode"),
                    style = MaterialTheme.typography.labelSmall,
                    color = colorScheme.onSurfaceVariant,
                )
            }
            if (preview.isNotEmpty()) {
                Text(
                    text = preview,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                    ),
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun OutlinerToolbar(
    controller: OutlineController,
    state: OutlineState,
    focusedNode: OutlineNode?,
    isNoteExpandedForFocused: Boolean,
    onToggleNote: (String) -> Unit,
    onHideKeyboard: () -> Unit,
    onContentMutated: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val focusedId = state.focusedNodeId
    val editable = focusedId != null && focusedNode != null && focusedNode.rawBlock == null

    val canOutdent = focusedId != null && controller.canOutdent(focusedId)
    val canIndent = focusedId != null && controller.canIndent(focusedId)
    val canMoveUp = focusedId != null && controller.canMoveUp(focusedId)
    val canMoveDown = focusedId != null && controller.canMoveDown(focusedId)
    val canZoom = editable && focusedId != state.zoomedRootId

    Surface(
        color = colorScheme.surfaceContainerLow,
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            HorizontalDivider(color = colorScheme.outlineVariant.copy(alpha = 0.55f))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 6.dp, vertical = 4.dp),
            ) {
                // 1. 反缩进
                ToolbarIconAction(
                    icon = Icons.AutoMirrored.Filled.FormatIndentDecrease,
                    label = tr("反缩进", "Outdent"),
                    enabled = canOutdent,
                    onClick = {
                        if (focusedId != null && controller.outdent(focusedId)) {
                            onContentMutated()
                        }
                    },
                )
                // 2. 缩进
                ToolbarIconAction(
                    icon = Icons.AutoMirrored.Filled.FormatIndentIncrease,
                    label = tr("缩进", "Indent"),
                    enabled = canIndent,
                    onClick = {
                        if (focusedId != null && controller.indent(focusedId)) {
                            onContentMutated()
                        }
                    },
                )
                // 3. 上移
                ToolbarIconAction(
                    icon = Icons.Filled.ArrowUpward,
                    label = tr("上移", "Move Up"),
                    enabled = canMoveUp,
                    onClick = {
                        if (focusedId != null && controller.moveUp(focusedId)) {
                            onContentMutated()
                        }
                    },
                )
                // 4. 下移
                ToolbarIconAction(
                    icon = Icons.Filled.ArrowDownward,
                    label = tr("下移", "Move Down"),
                    enabled = canMoveDown,
                    onClick = {
                        if (focusedId != null && controller.moveDown(focusedId)) {
                            onContentMutated()
                        }
                    },
                )
                // 5. 待办
                ToolbarIconAction(
                    icon = Icons.Filled.CheckBox,
                    label = tr("待办", "To-Do"),
                    enabled = editable,
                    active = focusedNode?.taskState != null && focusedNode.taskState != OutlineTaskState.None,
                    onClick = {
                        focusedId?.let {
                            controller.toggleTask(it)
                            onContentMutated()
                        }
                    },
                )
                // 6. 备注
                ToolbarIconAction(
                    icon = Icons.AutoMirrored.Filled.Notes,
                    label = tr("备注", "Note"),
                    enabled = editable,
                    active = isNoteExpandedForFocused,
                    onClick = { focusedId?.let(onToggleNote) },
                )
                // 7. 标题 (正文/H1/H2/H3)
                ToolbarHeadingAction(
                    headingLevel = focusedNode?.headingLevel ?: 0,
                    enabled = editable,
                    onClick = {
                        focusedId?.let {
                            controller.cycleHeading(it)
                            onContentMutated()
                        }
                    },
                )
                // 8. 加粗
                ToolbarIconAction(
                    icon = Icons.Filled.FormatBold,
                    label = tr("加粗", "Bold"),
                    enabled = editable,
                    onClick = {
                        if (focusedId != null && controller.wrapSelection(focusedId, "**") != null) {
                            onContentMutated()
                        }
                    },
                )
                // 9. 高亮
                ToolbarIconAction(
                    icon = Icons.Filled.BorderColor,
                    label = tr("高亮", "Highlight"),
                    enabled = editable,
                    onClick = {
                        if (focusedId != null && controller.wrapSelection(focusedId, "==") != null) {
                            onContentMutated()
                        }
                    },
                )
                // 10. 聚焦
                ToolbarIconAction(
                    icon = Icons.Filled.CenterFocusStrong,
                    label = tr("聚焦", "Focus"),
                    enabled = canZoom,
                    onClick = { focusedId?.let { controller.zoomTo(it) } },
                )
                // 11. 撤销
                ToolbarIconAction(
                    icon = Icons.AutoMirrored.Filled.Undo,
                    label = tr("撤销", "Undo"),
                    enabled = state.canUndo,
                    onClick = {
                        if (controller.undo()) {
                            onContentMutated()
                        }
                    },
                )
                // 12. 重做
                ToolbarIconAction(
                    icon = Icons.AutoMirrored.Filled.Redo,
                    label = tr("重做", "Redo"),
                    enabled = state.canRedo,
                    onClick = {
                        if (controller.redo()) {
                            onContentMutated()
                        }
                    },
                )
                // 13. 收起键盘
                ToolbarIconAction(
                    icon = Icons.Filled.KeyboardHide,
                    label = tr("收起键盘", "Hide Keyboard"),
                    enabled = true,
                    onClick = onHideKeyboard,
                )
            }
        }
    }
}

@Composable
private fun ToolbarIconAction(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val tint = when {
        !enabled -> colorScheme.onSurface.copy(alpha = 0.28f)
        active -> colorScheme.primary
        else -> colorScheme.onSurfaceVariant
    }
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .size(38.dp)
            .then(
                if (active && enabled) {
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(colorScheme.primaryContainer.copy(alpha = 0.6f))
                } else {
                    Modifier
                },
            ),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun ToolbarHeadingAction(
    headingLevel: Int,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val active = enabled && headingLevel in 1..3
    val tint = when {
        !enabled -> colorScheme.onSurface.copy(alpha = 0.28f)
        active -> colorScheme.primary
        else -> colorScheme.onSurfaceVariant
    }
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (active) colorScheme.primaryContainer.copy(alpha = 0.6f) else Color.Transparent,
        modifier = Modifier
            .height(38.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 8.dp),
        ) {
            if (headingLevel in 1..3) {
                Text(
                    text = "H$headingLevel",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = tint,
                )
            } else {
                Icon(
                    imageVector = Icons.Filled.Title,
                    contentDescription = tr("标题", "Heading"),
                    tint = tint,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

private fun outlineNodeTextStyle(
    headingLevel: Int,
    checked: Boolean,
    noteFont: FontFamily?,
    normalColor: Color,
    checkedColor: Color,
): TextStyle {
    val (size, lineHeight, weight) = when (headingLevel) {
        1 -> Triple(20.sp, 28.sp, FontWeight.Bold)
        2 -> Triple(18.sp, 25.sp, FontWeight.Bold)
        3 -> Triple(16.5.sp, 23.sp, FontWeight.SemiBold)
        else -> Triple(15.5.sp, 22.sp, FontWeight.Normal)
    }
    return TextStyle(
        fontSize = size,
        lineHeight = lineHeight,
        fontWeight = weight,
        fontFamily = noteFont,
        color = if (checked) checkedColor else normalColor,
        textDecoration = if (checked) TextDecoration.LineThrough else TextDecoration.None,
    )
}

private fun zoomedRootTextStyle(
    headingLevel: Int,
    checked: Boolean,
    noteFont: FontFamily?,
    normalColor: Color,
    checkedColor: Color,
): TextStyle {
    val (size, lineHeight, weight) = when (headingLevel) {
        1 -> Triple(22.sp, 30.sp, FontWeight.Bold)
        2 -> Triple(20.sp, 28.sp, FontWeight.Bold)
        3 -> Triple(18.5.sp, 26.sp, FontWeight.SemiBold)
        else -> Triple(20.sp, 28.sp, FontWeight.Bold)
    }
    return TextStyle(
        fontSize = size,
        lineHeight = lineHeight,
        fontWeight = weight,
        fontFamily = noteFont,
        color = if (checked) checkedColor else normalColor,
        textDecoration = if (checked) TextDecoration.LineThrough else TextDecoration.None,
    )
}

private fun handleNewlineInput(
    nodeId: String,
    currentNodeText: String,
    rawNewText: String,
    controller: OutlineController,
    onContentMutated: () -> Unit,
) {
    val clean = rawNewText.replace("\r", "")
    val parts = clean.split("\n")
    if (parts.size < 2) return

    if (parts.size == 2) {
        val withoutNewline = parts[0] + parts[1]
        val splitOffset = parts[0].length
        val prevRev = controller.state.revision
        if (withoutNewline != currentNodeText) {
            controller.updateText(nodeId, withoutNewline, splitOffset, splitOffset)
        }
        controller.enterAt(nodeId, splitOffset)
        if (controller.state.revision != prevRev) {
            onContentMutated()
        }
        return
    }

    // Multi-line paste: keep prefix on current node and split subsequent lines into nodes
    val prevRev = controller.state.revision
    controller.updateText(nodeId, parts.first(), parts.first().length, parts.first().length)
    controller.enterAt(nodeId, parts.first().length)
    for (middle in parts.subList(1, parts.lastIndex)) {
        val activeId = controller.state.focusedNodeId ?: break
        if (middle.isNotEmpty()) {
            controller.updateText(activeId, middle, middle.length, middle.length)
            controller.enterAt(activeId, middle.length)
        }
    }
    val tailId = controller.state.focusedNodeId
    if (tailId != null && parts.last().isNotEmpty()) {
        controller.updateText(tailId, parts.last(), parts.last().length, parts.last().length)
    }
    if (controller.state.revision != prevRev) {
        onContentMutated()
    }
}

internal fun computeDragPlacement(
    items: List<VisibleOutlineItem>,
    selfIndex: Int,
    subtreeEndIndex: Int,
    initialDepth: Int,
    pointerYInList: Float,
    totalDragX: Float,
    depthStepPx: Float,
    visibleInfos: List<LazyListItemInfo>,
    viewportHeight: Float,
): DragPlacement {
    if (items.isEmpty()) {
        return DragPlacement(
            targetVisibleIndex = 0,
            targetDepth = 0,
            indicatorSlot = 0,
            indicatorYInList = 0f,
        )
    }

    val sortedInfos = visibleInfos.sortedBy { it.index }
    val rawSlot = if (sortedInfos.isEmpty()) {
        selfIndex
    } else {
        val hit = sortedInfos.firstOrNull { info ->
            pointerYInList < info.offset + info.size / 2f
        }
        hit?.index ?: (sortedInfos.last().index + 1)
    }

    // OutlineController.dragMove rejects drops immediately after sourceId (selfIndex + 1)
    // or inside its own descendants; map that range to selfIndex so horizontal depth drags work.
    val targetVisibleIndex = if (rawSlot in (selfIndex + 1)..(subtreeEndIndex + 1)) {
        selfIndex
    } else {
        rawSlot.coerceIn(0, items.size)
    }

    val rawTargetDepth = initialDepth + (totalDragX / depthStepPx).roundToInt()
    val clampedDepth = if (targetVisibleIndex == 0) {
        0
    } else {
        val prevItem = items[targetVisibleIndex - 1]
        val maxDepth = if (prevItem.node.rawBlock != null) prevItem.depth else prevItem.depth + 1
        rawTargetDepth.coerceIn(0, maxDepth)
    }

    val indicatorSlot = computeIndicatorSlot(
        items = items,
        targetVisibleIndex = targetVisibleIndex,
        clampedDepth = clampedDepth,
    )

    val indicatorY = when {
        sortedInfos.isEmpty() -> 0f
        indicatorSlot < items.size -> {
            val match = sortedInfos.firstOrNull { it.index == indicatorSlot }
            when {
                match != null -> match.offset.toFloat()
                indicatorSlot < sortedInfos.first().index -> 0f
                else -> viewportHeight
            }
        }
        else -> {
            val last = sortedInfos.lastOrNull { it.index == items.lastIndex }
            last?.let { (it.offset + it.size).toFloat() } ?: viewportHeight
        }
    }

    return DragPlacement(
        targetVisibleIndex = targetVisibleIndex,
        targetDepth = clampedDepth,
        indicatorSlot = indicatorSlot,
        indicatorYInList = indicatorY,
    )
}

/**
 * Resolves the exact visible slot boundary where `OutlineController.dragMove` inserts the dragged
 * node, placing outdented/sibling drops immediately after the `clampedDepth` ancestor's subtree.
 */
private fun computeIndicatorSlot(
    items: List<VisibleOutlineItem>,
    targetVisibleIndex: Int,
    clampedDepth: Int,
): Int {
    if (targetVisibleIndex <= 0) return 0
    val prevIndex = (targetVisibleIndex - 1).coerceAtMost(items.lastIndex)
    val prevItem = items[prevIndex]
    if (clampedDepth == prevItem.depth + 1) {
        return targetVisibleIndex
    }
    var ancestorIdx = prevIndex
    while (ancestorIdx > 0 && items[ancestorIdx].depth > clampedDepth) {
        ancestorIdx--
    }
    if (items[ancestorIdx].depth != clampedDepth) {
        return targetVisibleIndex
    }
    var subtreeEnd = ancestorIdx
    while (subtreeEnd + 1 < items.size && items[subtreeEnd + 1].depth > clampedDepth) {
        subtreeEnd++
    }
    return subtreeEnd + 1
}

private fun findOutlineNode(roots: List<OutlineNode>, targetId: String): OutlineNode? {
    for (node in roots) {
        if (node.id == targetId) return node
        findOutlineNode(node.children, targetId)?.let { return it }
    }
    return null
}
