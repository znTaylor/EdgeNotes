package com.nullptr.evernotes.outliner

import android.graphics.Typeface
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.UnfoldLess
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nullptr.evernotes.i18n.AppI18n
import com.nullptr.evernotes.i18n.LocalAppLanguage
import com.nullptr.evernotes.i18n.tr
import com.nullptr.evernotes.ui.common.ModernTextField
import com.nullptr.evernotes.ui.theme.LocalDarkTheme
import com.nullptr.evernotes.ui.theme.LocalNoteFontFamily
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.ceil

private data class MindMapMeasureKey(
    val title: String,
    val notePreview: String,
    val headingLevel: Int,
    val isRoot: Boolean,
)

private data class MindMapMeasuredText(
    val titleLayout: TextLayoutResult,
    val noteLayout: TextLayoutResult?,
    val noteGapPx: Float,
)

private data class MindMapPreparedScene(
    val scene: MindMapScene,
    val textLayouts: Map<MindMapMeasureKey, MindMapMeasuredText>,
    val badgeLayouts: Map<Int, TextLayoutResult>,
)

/**
 * Interactive Jetpack Compose Canvas mind map viewer with pinch-to-zoom (`0.35f..2.5f`),
 * pan, node selection floating actions, quick-edit dialog, layout/expand controls, and PNG export.
 */
@Composable
fun MindMapView(
    rootTitle: String,
    controller: OutlineController,
    state: OutlineState,
    readOnly: Boolean,
    onContentMutated: () -> Unit,
    onJumpToOutlinerNode: (String) -> Unit,
    onExportError: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val colorScheme = MaterialTheme.colorScheme
    val isDark = LocalDarkTheme.current
    val noteFont = LocalNoteFontFamily.current
    val fontFamilyResolver = LocalFontFamilyResolver.current
    val resolvedTypefaceState = remember(fontFamilyResolver, noteFont) {
        noteFont?.let { fontFamilyResolver.resolve(fontFamily = it) }
    }
    val resolvedTypeface = resolvedTypefaceState?.value as? Typeface
    val density = LocalDensity.current
    val densityPx = density.density
    val fontScale = density.fontScale
    val textMeasurer = rememberTextMeasurer()
    val scope = rememberCoroutineScope()

    val palette = remember(colorScheme, isDark) {
        buildMindMapPalette(colorScheme, isDark)
    }
    val inlineStyles = remember(colorScheme, isDark) {
        OutlineInlineStyles(
            highlightBgArgb = if (isDark) 0x55E5A93CL else 0x66FFE066L,
            highlightTextArgb = colorScheme.onSurface.toArgb().toLong() and 0xFFFFFFFFL,
            codeBgArgb = colorScheme.surfaceContainerHighest.toArgb().toLong() and 0xFFFFFFFFL,
            markerAlpha = 0.35f,
        )
    }

    var direction by remember { mutableStateOf(MindMapDirection.BalancedBothSides) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var selectedNodeId by remember { mutableStateOf<String?>(null) }
    var editingNodeId by remember { mutableStateOf<String?>(null) }
    var isExporting by remember { mutableStateOf(false) }

    val maxTextWidthPx = remember(densityPx) {
        ceil(220f * densityPx).toInt().coerceAtLeast(100)
    }
    val noteGapPx = remember(densityPx) { 4f * densityPx }
    val lang = LocalAppLanguage.current
    val centralTopicLabel = tr("中心主题", "Central Topic")
    val emptyNodeLabel = tr("空白节点", "Empty Node")

    val prepared = remember(
        rootTitle,
        state.doc,
        state.zoomedRootId,
        direction,
        palette,
        inlineStyles,
        noteFont,
        densityPx,
        fontScale,
        lang,
        centralTopicLabel,
        emptyNodeLabel,
    ) {
        val textLayouts = HashMap<MindMapMeasureKey, MindMapMeasuredText>()
        val computedScene = MindMapLayout.compute(
            rootTitle = rootTitle.trim().ifEmpty { centralTopicLabel },
            doc = state.doc,
            zoomedRootId = state.zoomedRootId,
            direction = direction,
        ) { title, notePreview, headingLevel, isRoot ->
            val key = MindMapMeasureKey(title, notePreview, headingLevel, isRoot)
            val cached = textLayouts.getOrPut(key) {
                val displayText = title.ifBlank { if (isRoot) centralTopicLabel else emptyNodeLabel }
                val annotatedTitle = OutlineInlineFormatter.formatReadOnly(displayText, inlineStyles)
                val titleSizeSp = when {
                    isRoot -> 16.sp
                    headingLevel == 1 -> 15.5.sp
                    headingLevel == 2 -> 14.5.sp
                    headingLevel == 3 -> 14.sp
                    else -> 13.5.sp
                }
                val titleStyle = TextStyle(
                    fontFamily = noteFont,
                    fontSize = titleSizeSp,
                    fontWeight = if (isRoot || headingLevel in 1..3) FontWeight.Bold else FontWeight.Normal,
                )
                val titleLayout = textMeasurer.measure(
                    text = annotatedTitle,
                    style = titleStyle,
                    constraints = Constraints(maxWidth = maxTextWidthPx),
                    overflow = TextOverflow.Clip,
                )
                val noteLayout = if (notePreview.isNotBlank()) {
                    textMeasurer.measure(
                        text = AnnotatedString(notePreview),
                        style = TextStyle(
                            fontFamily = noteFont,
                            fontSize = 11.5.sp,
                            lineHeight = 15.sp,
                        ),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        constraints = Constraints(maxWidth = maxTextWidthPx),
                    )
                } else {
                    null
                }
                MindMapMeasuredText(titleLayout, noteLayout, noteGapPx)
            }
            val measuredW = ceil(
                maxOf(
                    cached.titleLayout.size.width,
                    cached.noteLayout?.size?.width ?: 0,
                ) / densityPx,
            )
            val measuredH = ceil(
                (
                    cached.titleLayout.size.height +
                        if (cached.noteLayout != null) noteGapPx + cached.noteLayout.size.height else 0f
                    ) / densityPx,
            )
            MindMapTextSize(measuredW, measuredH)
        }

        val badgeLayouts = HashMap<Int, TextLayoutResult>()
        for (box in computedScene.nodes) {
            if (!box.isRoot && box.collapsed && box.hiddenDescendantCount > 0) {
                badgeLayouts.getOrPut(box.hiddenDescendantCount) {
                    textMeasurer.measure(
                        text = AnnotatedString("+${box.hiddenDescendantCount}"),
                        style = TextStyle(
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                    )
                }
            }
        }
        MindMapPreparedScene(
            scene = computedScene,
            textLayouts = textLayouts,
            badgeLayouts = badgeLayouts,
        )
    }

    val scene = prepared.scene

    val latestScene by rememberUpdatedState(scene)
    val latestDensity by rememberUpdatedState(densityPx)
    val latestViewport by rememberUpdatedState(viewportSize)

    fun fitSceneToViewport(
        targetScene: MindMapScene,
        vw: Float,
        vh: Float,
        densityScale: Float,
    ) {
        if (vw <= 0f || vh <= 0f) return
        val scenePxW = targetScene.boundsWidth * densityScale
        val scenePxH = targetScene.boundsHeight * densityScale
        if (scenePxW <= 0f || scenePxH <= 0f) return
        val fitZoom = minOf(vw / scenePxW, vh / scenePxH).coerceIn(0.35f, 1.15f)
        zoom = fitZoom
        pan = Offset(
            x = (vw - scenePxW * fitZoom) / 2f,
            y = (vh - scenePxH * fitZoom) / 2f,
        )
    }

    fun fitAndCenter() {
        fitSceneToViewport(
            targetScene = latestScene,
            vw = latestViewport.width.toFloat(),
            vh = latestViewport.height.toFloat(),
            densityScale = latestDensity,
        )
    }

    // Auto fit & center on initial measurement and whenever zoom root or direction changes.
    val hasViewport = viewportSize.width > 0 && viewportSize.height > 0
    LaunchedEffect(hasViewport, direction, state.zoomedRootId) {
        if (hasViewport) {
            fitAndCenter()
        }
    }

    // Clear stale selection if selected node is hidden by collapse or deleted.
    val selectedBox = remember(scene.nodes, selectedNodeId) {
        selectedNodeId?.let { id -> scene.nodes.firstOrNull { it.nodeId == id && !it.isRoot } }
    }
    val selectedOutlineNode = remember(state.doc, selectedBox) {
        selectedBox?.let { findOutlineNode(state.doc.roots, it.nodeId) }
    }
    LaunchedEffect(selectedNodeId, selectedOutlineNode) {
        if (selectedNodeId != null && selectedOutlineNode == null) {
            selectedNodeId = null
        }
    }

    val scopeNodes = remember(state.doc, state.zoomedRootId) {
        val zoomed = state.zoomedRootId?.let { findOutlineNode(state.doc.roots, it) }
        zoomed?.children ?: state.doc.roots
    }
    val hasAnyCollapsedInScope = remember(scopeNodes) { hasCollapsedSubtree(scopeNodes) }
    val hasAnyCollapsibleInScope = remember(scopeNodes) {
        scopeNodes.any { it.children.isNotEmpty() && !it.collapsed }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(palette.backgroundColor))
            .onSizeChanged { viewportSize = it }
            .pointerInput(Unit) {
                detectTransformGestures { centroid, panChange, zoomChange, _ ->
                    val oldZoom = zoom
                    val newZoom = (oldZoom * zoomChange).coerceIn(0.35f, 2.5f)
                    val scaleFactor = newZoom / oldZoom
                    pan = centroid - (centroid - pan) * scaleFactor + panChange
                    zoom = newZoom
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { tapOffset ->
                        val hit = hitTestMindMapBox(
                            tapOffset = tapOffset,
                            scene = latestScene,
                            pan = pan,
                            zoom = zoom,
                            densityPx = latestDensity,
                        )
                        selectedNodeId = if (hit != null && !hit.isRoot) hit.nodeId else null
                    },
                    onDoubleTap = { tapOffset ->
                        val hit = hitTestMindMapBox(
                            tapOffset = tapOffset,
                            scene = latestScene,
                            pan = pan,
                            zoom = zoom,
                            densityPx = latestDensity,
                        )
                        if (hit != null && !hit.isRoot && hit.hasChildren) {
                            controller.toggleCollapse(hit.nodeId)
                        } else {
                            fitAndCenter()
                        }
                    },
                )
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val nodesById = scene.nodes.associateBy { it.nodeId }
            val edgePath = Path()
            val checkPath = Path()

            withTransform({
                translate(left = pan.x, top = pan.y)
                scale(scaleX = zoom, scaleY = zoom, pivot = Offset.Zero)
            }) {
                // 1. Edges (cubic Bézier curves)
                for (edge in scene.edges) {
                    val fromBox = nodesById[edge.fromId] ?: continue
                    val toBox = nodesById[edge.toId] ?: continue
                    val geom = MindMapMetrics.edgeGeometry(fromBox, toBox)
                    val startX = geom.startX * densityPx
                    val startY = geom.startY * densityPx
                    val midX = geom.midX * densityPx
                    val endX = geom.endX * densityPx
                    val endY = geom.endY * densityPx

                    edgePath.reset()
                    edgePath.moveTo(startX, startY)
                    edgePath.cubicTo(midX, startY, midX, endY, endX, endY)
                    drawPath(
                        path = edgePath,
                        color = Color(palette.branchColorFor(edge.branchColorIndex)),
                        style = Stroke(
                            width = (if (fromBox.isRoot) 2.6f else 2.0f) * densityPx,
                            cap = StrokeCap.Round,
                        ),
                    )
                }

                // 2. Node cards
                for (box in scene.nodes) {
                    val branchColor = Color(palette.branchColorFor(box.branchColorIndex))
                    val xPx = box.x * densityPx
                    val yPx = box.y * densityPx
                    val wPx = box.width * densityPx
                    val hPx = box.height * densityPx
                    val cornerPx = (if (box.isRoot) 14f else 10f) * densityPx
                    val isSelected = !box.isRoot && box.nodeId == selectedNodeId

                    if (isSelected) {
                        val ringPad = 3f * densityPx
                        drawRoundRect(
                            color = colorScheme.primary.copy(alpha = 0.16f),
                            topLeft = Offset(xPx - ringPad, yPx - ringPad),
                            size = Size(wPx + ringPad * 2f, hPx + ringPad * 2f),
                            cornerRadius = CornerRadius(cornerPx + ringPad, cornerPx + ringPad),
                        )
                    }

                    if (box.isRoot) {
                        drawRoundRect(
                            color = Color(palette.rootFillColor),
                            topLeft = Offset(xPx, yPx),
                            size = Size(wPx, hPx),
                            cornerRadius = CornerRadius(cornerPx, cornerPx),
                        )
                    } else {
                        drawRoundRect(
                            color = Color(palette.cardFillColor),
                            topLeft = Offset(xPx, yPx),
                            size = Size(wPx, hPx),
                            cornerRadius = CornerRadius(cornerPx, cornerPx),
                        )
                        val strokeColor = if (isSelected) {
                            colorScheme.primary
                        } else {
                            lerp(Color(palette.cardStrokeColor), branchColor, 0.35f)
                        }
                        drawRoundRect(
                            color = strokeColor,
                            topLeft = Offset(xPx, yPx),
                            size = Size(wPx, hPx),
                            cornerRadius = CornerRadius(cornerPx, cornerPx),
                            style = Stroke(width = (if (isSelected) 2.2f else 1.25f) * densityPx),
                        )

                        val accentW = 3f * densityPx
                        val accentX = if (box.side >= 0) xPx else xPx + wPx - accentW
                        val accentPadY = 5f * densityPx
                        drawRoundRect(
                            color = branchColor,
                            topLeft = Offset(accentX, yPx + accentPadY),
                            size = Size(accentW, (hPx - accentPadY * 2f).coerceAtLeast(2f)),
                            cornerRadius = CornerRadius(1.5f * densityPx, 1.5f * densityPx),
                        )
                    }

                    val hPadPx = (if (box.isRoot) MindMapMetrics.ROOT_PAD_X else MindMapMetrics.CARD_PAD_X) * densityPx
                    val hasTask = !box.isRoot && box.taskState != OutlineTaskState.None
                    val taskOffsetPx = if (hasTask) MindMapMetrics.TASK_SLOT_WIDTH * densityPx else 0f

                    if (hasTask) {
                        val cbSize = 14f * densityPx
                        val cbLeft = xPx + hPadPx
                        val cbTop = yPx + (hPx - cbSize) / 2f
                        val cbCorner = CornerRadius(3.5f * densityPx, 3.5f * densityPx)
                        if (box.taskState == OutlineTaskState.Checked) {
                            drawRoundRect(
                                color = branchColor,
                                topLeft = Offset(cbLeft, cbTop),
                                size = Size(cbSize, cbSize),
                                cornerRadius = cbCorner,
                            )
                            checkPath.reset()
                            checkPath.moveTo(cbLeft + 3.2f * densityPx, cbTop + 7.2f * densityPx)
                            checkPath.lineTo(cbLeft + 6.0f * densityPx, cbTop + 10.2f * densityPx)
                            checkPath.lineTo(cbLeft + 10.8f * densityPx, cbTop + 4.2f * densityPx)
                            drawPath(
                                path = checkPath,
                                color = Color(palette.rootTextColor),
                                style = Stroke(
                                    width = 1.7f * densityPx,
                                    cap = StrokeCap.Round,
                                    join = StrokeJoin.Round,
                                ),
                            )
                        } else {
                            drawRoundRect(
                                color = branchColor,
                                topLeft = Offset(cbLeft, cbTop),
                                size = Size(cbSize, cbSize),
                                cornerRadius = cbCorner,
                                style = Stroke(width = 1.5f * densityPx),
                            )
                        }
                    }

                    val key = MindMapMeasureKey(box.title, box.notePreview, box.headingLevel, box.isRoot)
                    val measured = prepared.textLayouts[key]
                    if (measured != null) {
                        val totalTextH = measured.titleLayout.size.height +
                            if (measured.noteLayout != null) measured.noteGapPx + measured.noteLayout.size.height else 0f
                        val textLeft = xPx + hPadPx + taskOffsetPx
                        val textTop = yPx + (hPx - totalTextH) / 2f
                        val isChecked = !box.isRoot && box.taskState == OutlineTaskState.Checked
                        val titleColor = when {
                            box.isRoot -> Color(palette.rootTextColor)
                            box.title.isBlank() -> Color(palette.secondaryTextColor)
                            else -> Color(palette.titleTextColor)
                        }
                        drawText(
                            textLayoutResult = measured.titleLayout,
                            color = titleColor,
                            topLeft = Offset(textLeft, textTop),
                            alpha = if (isChecked) 0.58f else 1f,
                            textDecoration = if (isChecked) TextDecoration.LineThrough else TextDecoration.None,
                        )
                        val noteLayout = measured.noteLayout
                        if (noteLayout != null) {
                            val noteColor = if (box.isRoot) {
                                Color(palette.rootTextColor).copy(alpha = 0.82f)
                            } else {
                                Color(palette.secondaryTextColor)
                            }
                            drawText(
                                textLayoutResult = noteLayout,
                                color = noteColor,
                                topLeft = Offset(
                                    textLeft,
                                    textTop + measured.titleLayout.size.height + measured.noteGapPx,
                                ),
                            )
                        }
                    }

                    if (!box.isRoot && box.collapsed && box.hiddenDescendantCount > 0) {
                        val badgeSlotDp = MindMapMetrics.collapseBadgeSlotWidth(box.hiddenDescendantCount)
                        val badgeH = 18f * densityPx
                        val badgeW = (badgeSlotDp - 6f).coerceAtLeast(22f) * densityPx
                        val badgeLeft = xPx + wPx - hPadPx - badgeW
                        val badgeTop = yPx + (hPx - badgeH) / 2f
                        drawRoundRect(
                            color = lerp(Color(palette.badgeFillColor), branchColor, 0.25f),
                            topLeft = Offset(badgeLeft, badgeTop),
                            size = Size(badgeW, badgeH),
                            cornerRadius = CornerRadius(badgeH / 2f, badgeH / 2f),
                        )
                        val badgeLayout = prepared.badgeLayouts[box.hiddenDescendantCount]
                        if (badgeLayout != null) {
                            drawText(
                                textLayoutResult = badgeLayout,
                                color = branchColor,
                                topLeft = Offset(
                                    badgeLeft + (badgeW - badgeLayout.size.width) / 2f,
                                    badgeTop + (badgeH - badgeLayout.size.height) / 2f,
                                ),
                            )
                        }
                    }
                }
            }
        }

        // Top zoomed subtree / read-only indicator chips
        if (state.zoomedRootId != null || readOnly) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                if (state.zoomedRootId != null) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
                        border = BorderStroke(1.dp, colorScheme.outlineVariant.copy(alpha = 0.65f)),
                        shadowElevation = 2.dp,
                        modifier = Modifier.clickable { controller.zoomTo(null) },
                    ) {
                        Text(
                            text = tr("聚焦：${scene.rootBox.title} · 返回全图", "Focus: ${scene.rootBox.title} · Show All"),
                            style = MaterialTheme.typography.labelMedium,
                            color = colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
                if (readOnly) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
                        border = BorderStroke(1.dp, colorScheme.outlineVariant.copy(alpha = 0.65f)),
                        shadowElevation = 2.dp,
                    ) {
                        Text(
                            text = tr("只读浏览", "Read-only"),
                            style = MaterialTheme.typography.labelMedium,
                            color = colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }

        // Bottom floating bars (Selected-Node action bar + Global control pill)
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 12.dp, vertical = 14.dp),
        ) {
            if (selectedOutlineNode != null) {
                SelectedNodeFloatingBar(
                    node = selectedOutlineNode,
                    readOnly = readOnly,
                    onEdit = { editingNodeId = selectedOutlineNode.id },
                    onAddChild = {
                        val newId = controller.addChild(selectedOutlineNode.id)
                        if (newId.isNotEmpty()) {
                            onContentMutated()
                            selectedNodeId = newId
                            editingNodeId = newId
                        }
                    },
                    onToggleCollapse = {
                        controller.toggleCollapse(selectedOutlineNode.id)
                    },
                    onJumpToOutliner = {
                        controller.ensureVisible(selectedOutlineNode.id)
                        controller.focusNode(
                            nodeId = selectedOutlineNode.id,
                            selectionStart = selectedOutlineNode.text.length,
                        )
                        onJumpToOutlinerNode(selectedOutlineNode.id)
                    },
                    onDismiss = { selectedNodeId = null },
                )
            }

            MindMapControlPill(
                direction = direction,
                hasAnyCollapsed = hasAnyCollapsedInScope,
                hasAnyCollapsible = hasAnyCollapsibleInScope,
                isExporting = isExporting,
                onFitCenter = { fitAndCenter() },
                onToggleDirection = {
                    direction = if (direction == MindMapDirection.BalancedBothSides) {
                        MindMapDirection.RightOnly
                    } else {
                        MindMapDirection.BalancedBothSides
                    }
                },
                onToggleExpandAll = {
                    if (hasAnyCollapsedInScope) {
                        controller.expandAll()
                    } else {
                        controller.collapseToLevel1()
                    }
                },
                onExportPng = {
                    if (isExporting) return@MindMapControlPill
                    isExporting = true
                    val exportScene = scene
                    val exportPalette = palette
                    val exportTitle = rootTitle
                    val exportFontScale = fontScale
                    val exportTypeface = resolvedTypeface
                    scope.launch {
                        try {
                            val file = withContext(Dispatchers.IO) {
                                MindMapExporter.exportPng(
                                    context = context,
                                    scene = exportScene,
                                    palette = exportPalette,
                                    title = exportTitle,
                                    fontScale = exportFontScale,
                                    baseTypeface = exportTypeface,
                                )
                            }
                            MindMapExporter.sharePng(context, file, exportTitle)
                        } catch (t: Throwable) {
                            if (t is CancellationException) throw t
                            onExportError(t.message ?: AppI18n.t("导出思维导图 PNG 失败", "Failed to export mind map PNG"))
                        } finally {
                            isExporting = false
                        }
                    }
                },
            )
        }
    }

    val editingNode = remember(state.doc, editingNodeId, readOnly) {
        if (readOnly) null
        else editingNodeId?.let { id -> findOutlineNode(state.doc.roots, id) }
            ?.takeIf { it.rawBlock == null }
    }
    if (editingNode != null) {
        MindMapNodeEditDialog(
            node = editingNode,
            onDismiss = { editingNodeId = null },
            onSave = { newText, newNote, newTaskState ->
                var mutated = false
                if (newText != editingNode.text) {
                    controller.updateText(editingNode.id, newText)
                    mutated = true
                }
                if (newNote != editingNode.note) {
                    controller.updateNote(editingNode.id, newNote)
                    mutated = true
                }
                if (newTaskState != editingNode.taskState) {
                    controller.setTaskState(editingNode.id, newTaskState)
                    mutated = true
                }
                if (mutated) {
                    onContentMutated()
                }
                editingNodeId = null
            },
        )
    }
}

@Composable
private fun SelectedNodeFloatingBar(
    node: OutlineNode,
    readOnly: Boolean,
    onEdit: () -> Unit,
    onAddChild: () -> Unit,
    onToggleCollapse: () -> Unit,
    onJumpToOutliner: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val canMutate = !readOnly && node.rawBlock == null
    val hasChildren = node.children.isNotEmpty()

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = colorScheme.surfaceContainerHigh.copy(alpha = 0.96f),
        border = BorderStroke(1.dp, colorScheme.outlineVariant.copy(alpha = 0.7f)),
        shadowElevation = 4.dp,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp, vertical = 4.dp),
        ) {
            MindMapPillButton(
                icon = Icons.Filled.Edit,
                label = tr("编辑", "Edit"),
                enabled = canMutate,
                onClick = onEdit,
            )
            MindMapPillButton(
                icon = Icons.Filled.Add,
                label = tr("加子节点", "Add Child"),
                enabled = canMutate,
                onClick = onAddChild,
            )
            MindMapPillButton(
                icon = if (node.collapsed) Icons.Filled.UnfoldMore else Icons.Filled.UnfoldLess,
                label = if (node.collapsed) tr("展开", "Expand") else tr("折叠", "Collapse"),
                enabled = hasChildren,
                onClick = onToggleCollapse,
            )
            MindMapPillButton(
                icon = Icons.AutoMirrored.Filled.FormatListBulleted,
                label = tr("跳到大纲", "Go to Outline"),
                enabled = true,
                onClick = onJumpToOutliner,
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(32.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = tr("取消选中", "Deselect"),
                    tint = colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun MindMapControlPill(
    direction: MindMapDirection,
    hasAnyCollapsed: Boolean,
    hasAnyCollapsible: Boolean,
    isExporting: Boolean,
    onFitCenter: () -> Unit,
    onToggleDirection: () -> Unit,
    onToggleExpandAll: () -> Unit,
    onExportPng: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = colorScheme.surfaceContainerLow.copy(alpha = 0.96f),
        border = BorderStroke(1.dp, colorScheme.outlineVariant.copy(alpha = 0.65f)),
        shadowElevation = 4.dp,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 4.dp),
        ) {
            MindMapPillButton(
                icon = Icons.Filled.CenterFocusStrong,
                label = tr("适配居中", "Fit"),
                enabled = true,
                onClick = onFitCenter,
            )
            MindMapPillButton(
                icon = Icons.Filled.AccountTree,
                label = when (direction) {
                    MindMapDirection.RightOnly -> tr("向右", "Right")
                    MindMapDirection.BalancedBothSides -> tr("双侧", "Balanced")
                },
                enabled = true,
                onClick = onToggleDirection,
            )
            MindMapPillButton(
                icon = if (hasAnyCollapsed) Icons.Filled.UnfoldMore else Icons.Filled.UnfoldLess,
                label = if (hasAnyCollapsed) tr("展开", "Expand") else tr("收起至一级", "Collapse L1"),
                enabled = hasAnyCollapsed || hasAnyCollapsible,
                onClick = onToggleExpandAll,
            )
            MindMapPillButton(
                icon = Icons.Filled.Share,
                label = if (isExporting) tr("导出中...", "Exporting...") else tr("导出 PNG", "Export PNG"),
                enabled = !isExporting,
                onClick = onExportPng,
            )
        }
    }
}

@Composable
private fun MindMapPillButton(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val contentColor = if (enabled) colorScheme.onSurface else colorScheme.onSurface.copy(alpha = 0.36f)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 6.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = contentColor,
            modifier = Modifier.size(16.dp),
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = contentColor,
            maxLines = 1,
        )
    }
}

@Composable
private fun MindMapNodeEditDialog(
    node: OutlineNode,
    onDismiss: () -> Unit,
    onSave: (String, String, OutlineTaskState) -> Unit,
) {
    var draftText by remember(node.id) { mutableStateOf(node.text) }
    var draftNote by remember(node.id) { mutableStateOf(node.note) }
    var draftTaskState by remember(node.id) { mutableStateOf(node.taskState) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("编辑节点", "Edit Node")) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                ModernTextField(
                    value = draftText,
                    onValueChange = { raw ->
                        draftText = raw.replace("\r\n", " ").replace('\r', ' ').replace('\n', ' ')
                    },
                    label = tr("节点内容", "Node Content"),
                    placeholder = tr("输入节点标题...", "Enter node title..."),
                    maxLines = 4,
                )
                ModernTextField(
                    value = draftNote,
                    onValueChange = { draftNote = it },
                    label = tr("备注", "Note"),
                    placeholder = tr("可选小字备注...", "Optional sub-note..."),
                    maxLines = 4,
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = tr("节点状态", "Node Status"),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            OutlineTaskState.None to tr("普通", "Normal"),
                            OutlineTaskState.Unchecked to tr("待办", "To-Do"),
                            OutlineTaskState.Checked to tr("已完成", "Done"),
                        ).forEach { (stateOption, title) ->
                            FilterChip(
                                selected = draftTaskState == stateOption,
                                onClick = { draftTaskState = stateOption },
                                label = { Text(title) },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(draftText, draftNote, draftTaskState) }) {
                Text(tr("保存", "Save"))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(tr("取消", "Cancel"))
            }
        },
    )
}

private fun buildMindMapPalette(
    colorScheme: ColorScheme,
    isDark: Boolean,
): MindMapColorPalette {
    val branchColors = if (isDark) {
        listOf(
            colorScheme.primary.toArgb(),
            Color(0xFF4FD1C5).toArgb(),
            Color(0xFFF3B24D).toArgb(),
            Color(0xFFA792F5).toArgb(),
            Color(0xFFF28B82).toArgb(),
            Color(0xFF8FD16A).toArgb(),
        )
    } else {
        listOf(
            colorScheme.primary.toArgb(),
            Color(0xFF0E8A8A).toArgb(),
            Color(0xFFC87A14).toArgb(),
            Color(0xFF6B53C8).toArgb(),
            Color(0xFFD65A4F).toArgb(),
            Color(0xFF538A2E).toArgb(),
        )
    }
    return MindMapColorPalette(
        backgroundColor = colorScheme.surface.toArgb(),
        rootFillColor = colorScheme.primary.toArgb(),
        rootTextColor = colorScheme.onPrimary.toArgb(),
        cardFillColor = if (isDark) colorScheme.surfaceContainer.toArgb() else colorScheme.surfaceContainerLowest.toArgb(),
        cardStrokeColor = colorScheme.outlineVariant.toArgb(),
        titleTextColor = colorScheme.onSurface.toArgb(),
        secondaryTextColor = colorScheme.onSurfaceVariant.toArgb(),
        badgeFillColor = colorScheme.secondaryContainer.toArgb(),
        branchColors = branchColors,
    )
}

private fun hitTestMindMapBox(
    tapOffset: Offset,
    scene: MindMapScene,
    pan: Offset,
    zoom: Float,
    densityPx: Float,
): MindMapNodeBox? {
    val scale = zoom * densityPx
    if (scale <= 0f) return null
    val lx = (tapOffset.x - pan.x) / scale
    val ly = (tapOffset.y - pan.y) / scale
    val slop = 6f
    return scene.nodes.lastOrNull { box ->
        lx >= box.x - slop &&
            lx <= box.x + box.width + slop &&
            ly >= box.y - slop &&
            ly <= box.y + box.height + slop
    }
}

private fun findOutlineNode(roots: List<OutlineNode>, targetId: String): OutlineNode? {
    for (node in roots) {
        if (node.id == targetId) return node
        findOutlineNode(node.children, targetId)?.let { return it }
    }
    return null
}

private fun hasCollapsedSubtree(nodes: List<OutlineNode>): Boolean {
    for (node in nodes) {
        if (node.collapsed && node.children.isNotEmpty()) return true
        if (hasCollapsedSubtree(node.children)) return true
    }
    return false
}
