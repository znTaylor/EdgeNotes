package com.nullptr.evernotes.outliner

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.text.style.BackgroundColorSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.core.content.FileProvider
import androidx.core.graphics.ColorUtils
import com.nullptr.evernotes.editor.ResourceDocumentCodec
import com.nullptr.evernotes.i18n.AppI18n
import java.io.File
import java.io.FileOutputStream
import kotlin.math.ceil

/**
 * ARGB color palette shared between [MindMapView] and offscreen PNG export in [MindMapExporter].
 */
data class MindMapColorPalette(
    val backgroundColor: Int,
    val rootFillColor: Int,
    val rootTextColor: Int,
    val cardFillColor: Int,
    val cardStrokeColor: Int,
    val titleTextColor: Int,
    val secondaryTextColor: Int,
    val badgeFillColor: Int,
    val branchColors: List<Int>,
)

internal fun MindMapColorPalette.branchColorFor(index: Int): Int {
    if (branchColors.isEmpty()) return rootFillColor
    val safeIndex = ((index % branchColors.size) + branchColors.size) % branchColors.size
    return branchColors[safeIndex]
}

/**
 * Renders [MindMapScene] offscreen to high-resolution PNG files in `cacheDir/shared_resources`
 * and launches Android's system share sheet via `FileProvider`.
 */
object MindMapExporter {
    /**
     * Computes a safe export scale clamped so neither bitmap edge exceeds [maxEdgePx].
     */
    fun computeExportScale(
        boundsWidth: Float,
        boundsHeight: Float,
        maxEdgePx: Int = 4096,
        preferredScale: Float = 2f,
    ): Float {
        if (!boundsWidth.isFinite() ||
            !boundsHeight.isFinite() ||
            boundsWidth <= 0f ||
            boundsHeight <= 0f ||
            maxEdgePx <= 0 ||
            !preferredScale.isFinite() ||
            preferredScale <= 0f
        ) {
            return 1f
        }
        val maxEdge = maxOf(boundsWidth, boundsHeight)
        val maxAllowed = maxEdgePx.toFloat() / maxEdge
        return minOf(preferredScale, maxAllowed).coerceAtLeast(0.1f)
    }

    /**
     * Renders [scene] onto an offscreen [Bitmap] and writes a PNG file into
     * `File(context.cacheDir, "shared_resources")`.
     */
    @JvmOverloads
    fun exportPng(
        context: Context,
        scene: MindMapScene,
        palette: MindMapColorPalette,
        title: String,
        fontScale: Float = 1f,
        baseTypeface: Typeface? = null,
    ): File {
        val dir = File(context.cacheDir, "shared_resources").apply { mkdirs() }
        val baseName = ResourceDocumentCodec.sanitizeFilename(title)
            .trim('.')
            .ifBlank { "mindmap" }
        val file = uniqueExportFile(dir, baseName)

        val scale = computeExportScale(scene.boundsWidth, scene.boundsHeight)
        val widthPx = ceil(scene.boundsWidth * scale).toInt().coerceAtLeast(1)
        val heightPx = ceil(scene.boundsHeight * scale).toInt().coerceAtLeast(1)

        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(palette.backgroundColor)
            canvas.save()
            canvas.scale(scale, scale)
            drawScene(canvas, scene, palette, fontScale, baseTypeface)
            canvas.restore()

            FileOutputStream(file).use { out ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                    AppI18n.t("无法编码思维导图 PNG", "Failed to encode mind map PNG")
                }
            }
            return file
        } finally {
            bitmap.recycle()
        }
    }

    private data class NodeTextSlots(
        val hPad: Float,
        val vPad: Float,
        val taskOffset: Float,
        val badgeWidth: Float,
    )

    private fun computeTextSlots(box: MindMapNodeBox): NodeTextSlots {
        val hPad = if (box.isRoot) MindMapMetrics.ROOT_PAD_X else MindMapMetrics.CARD_PAD_X
        val vPad = if (box.isRoot) MindMapMetrics.ROOT_PAD_Y else MindMapMetrics.CARD_PAD_Y
        val taskOffset = if (!box.isRoot && box.taskState != OutlineTaskState.None) {
            MindMapMetrics.TASK_SLOT_WIDTH
        } else {
            0f
        }
        val badgeWidth = if (!box.isRoot && box.collapsed && box.hiddenDescendantCount > 0) {
            MindMapMetrics.collapseBadgeSlotWidth(box.hiddenDescendantCount)
        } else {
            0f
        }
        return NodeTextSlots(hPad, vPad, taskOffset, badgeWidth)
    }

    internal fun availableTextWidth(box: MindMapNodeBox): Int {
        val slots = computeTextSlots(box)
        return ceil(
            (box.width - slots.hPad * 2f - slots.taskOffset - slots.badgeWidth).coerceAtLeast(1f),
        ).toInt()
    }

    internal fun availableTextHeight(box: MindMapNodeBox): Float {
        val slots = computeTextSlots(box)
        return (box.height - slots.vPad * 2f).coerceAtLeast(1f)
    }

    /**
     * Opens the system share sheet for an exported PNG [file] via [FileProvider].
     */
    fun sharePng(
        context: Context,
        file: File,
        title: String,
    ) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val subject = title.trim().ifEmpty { AppI18n.t("思维导图", "Mind Map") }
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, subject)
            clipData = ClipData.newUri(context.contentResolver, subject, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(sendIntent, AppI18n.t("分享思维导图", "Share Mind Map")).apply {
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        context.startActivity(chooser)
    }

    private fun uniqueExportFile(dir: File, baseName: String): File {
        val ts = System.currentTimeMillis()
        var candidate = File(dir, "$baseName-$ts.png")
        var suffix = 1
        while (candidate.exists()) {
            candidate = File(dir, "$baseName-$ts-$suffix.png")
            suffix++
        }
        return candidate
    }

    private fun drawScene(
        canvas: Canvas,
        scene: MindMapScene,
        palette: MindMapColorPalette,
        fontScale: Float,
        baseTypeface: Typeface?,
    ) {
        val effectiveFontScale = if (fontScale.isFinite() && fontScale > 0f) fontScale else 1f
        val regularTypeface = baseTypeface ?: Typeface.DEFAULT
        val boldTypeface = Typeface.create(regularTypeface, Typeface.BOLD)
        val nodesById = scene.nodes.associateBy { it.nodeId }
        val inlineStyles = OutlineInlineStyles(
            highlightBgArgb = ColorUtils.setAlphaComponent(palette.rootFillColor, 64).toLong() and 0xFFFFFFFFL,
            highlightTextArgb = palette.titleTextColor.toLong() and 0xFFFFFFFFL,
            codeBgArgb = palette.badgeFillColor.toLong() and 0xFFFFFFFFL,
        )

        val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        val edgePath = Path()

        for (edge in scene.edges) {
            val fromBox = nodesById[edge.fromId] ?: continue
            val toBox = nodesById[edge.toId] ?: continue
            val geom = MindMapMetrics.edgeGeometry(fromBox, toBox)

            edgePath.reset()
            edgePath.moveTo(geom.startX, geom.startY)
            edgePath.cubicTo(geom.midX, geom.startY, geom.midX, geom.endY, geom.endX, geom.endY)
            edgePaint.color = palette.branchColorFor(edge.branchColorIndex)
            edgePaint.strokeWidth = if (fromBox.isRoot) 2.6f else 2.0f
            canvas.drawPath(edgePath, edgePaint)
        }

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
        val notePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = regularTypeface
        }
        val badgePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = (10.5f * effectiveFontScale).coerceAtMost(13f)
            typeface = boldTypeface
        }
        val cardRect = RectF()
        val accentRect = RectF()
        val checkRect = RectF()
        val badgeRect = RectF()
        val checkPath = Path()

        for (box in scene.nodes) {
            val branchColor = palette.branchColorFor(box.branchColorIndex)
            val corner = if (box.isRoot) 14f else 10f
            cardRect.set(box.x, box.y, box.x + box.width, box.y + box.height)

            if (box.isRoot) {
                fillPaint.color = palette.rootFillColor
                canvas.drawRoundRect(cardRect, corner, corner, fillPaint)
            } else {
                fillPaint.color = palette.cardFillColor
                canvas.drawRoundRect(cardRect, corner, corner, fillPaint)

                strokePaint.color = ColorUtils.blendARGB(palette.cardStrokeColor, branchColor, 0.35f)
                strokePaint.strokeWidth = 1.25f
                canvas.drawRoundRect(cardRect, corner, corner, strokePaint)

                // Subtle branch accent bar on the incoming edge side
                val accentWidth = 3f
                val accentX = if (box.side >= 0) box.x else box.x + box.width - accentWidth
                accentRect.set(accentX, box.y + 5f, accentX + accentWidth, box.y + box.height - 5f)
                fillPaint.color = branchColor
                canvas.drawRoundRect(accentRect, 1.5f, 1.5f, fillPaint)
            }

            val slots = computeTextSlots(box)
            val hPad = slots.hPad
            val hasTask = slots.taskOffset > 0f
            val taskOffset = slots.taskOffset
            val hasBadge = slots.badgeWidth > 0f
            val badgeWidth = slots.badgeWidth

            if (hasTask) {
                val cbSize = 14f
                val cbLeft = box.x + hPad
                val cbTop = box.y + (box.height - cbSize) / 2f
                checkRect.set(cbLeft, cbTop, cbLeft + cbSize, cbTop + cbSize)
                if (box.taskState == OutlineTaskState.Checked) {
                    fillPaint.color = branchColor
                    canvas.drawRoundRect(checkRect, 3.5f, 3.5f, fillPaint)
                    strokePaint.color = palette.rootTextColor
                    strokePaint.strokeWidth = 1.7f
                    checkPath.reset()
                    checkPath.moveTo(cbLeft + 3.2f, cbTop + 7.2f)
                    checkPath.lineTo(cbLeft + 6.0f, cbTop + 10.2f)
                    checkPath.lineTo(cbLeft + 10.8f, cbTop + 4.2f)
                    canvas.drawPath(checkPath, strokePaint)
                } else {
                    strokePaint.color = branchColor
                    strokePaint.strokeWidth = 1.5f
                    canvas.drawRoundRect(checkRect, 3.5f, 3.5f, strokePaint)
                }
            }

            val availTextWidth = availableTextWidth(box)
            val maxTextHeight = availableTextHeight(box)

            val rawTitle = box.title.ifBlank {
                if (box.isRoot) AppI18n.t("中心主题", "Central Topic")
                else AppI18n.t("空白节点", "Empty Node")
            }
            val isChecked = !box.isRoot && box.taskState == OutlineTaskState.Checked
            val baseTitleColor = when {
                box.isRoot -> palette.rootTextColor
                box.title.isBlank() -> palette.secondaryTextColor
                isChecked -> ColorUtils.setAlphaComponent(palette.titleTextColor, 148)
                else -> palette.titleTextColor
            }
            titlePaint.color = baseTitleColor
            val baseTitleSp = when {
                box.isRoot -> 16f
                box.headingLevel == 1 -> 15.5f
                box.headingLevel == 2 -> 14.5f
                box.headingLevel == 3 -> 14f
                else -> 13.5f
            }
            titlePaint.typeface = if (box.isRoot || box.headingLevel in 1..3) {
                boldTypeface
            } else {
                regularTypeface
            }
            titlePaint.isStrikeThruText = isChecked

            notePaint.color = if (box.isRoot) {
                ColorUtils.setAlphaComponent(palette.rootTextColor, 210)
            } else {
                palette.secondaryTextColor
            }

            val titleSpanned = toSpannable(OutlineInlineFormatter.formatReadOnly(rawTitle, inlineStyles))

            fun buildTitle(fitScale: Float): StaticLayout {
                titlePaint.textSize = baseTitleSp * effectiveFontScale * fitScale
                return StaticLayout.Builder
                    .obtain(titleSpanned, 0, titleSpanned.length, titlePaint, availTextWidth)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setIncludePad(false)
                    .build()
            }

            fun buildNote(fitScale: Float): StaticLayout? {
                if (box.notePreview.isBlank()) return null
                notePaint.textSize = 11.5f * effectiveFontScale * fitScale
                return StaticLayout.Builder
                    .obtain(box.notePreview, 0, box.notePreview.length, notePaint, availTextWidth)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setMaxLines(2)
                    .setEllipsize(TextUtils.TruncateAt.END)
                    .setIncludePad(false)
                    .build()
            }

            var fitScale = 1f
            val minFitScale = 0.80f
            var titleLayout = buildTitle(fitScale)
            var noteLayout = buildNote(fitScale)
            var noteGap = if (noteLayout != null) 4f * fitScale else 0f
            var totalTextHeight = titleLayout.height + noteGap + (noteLayout?.height ?: 0)

            // Guard against slight Skia TextMeasurer vs. Android StaticLayout metric drift.
            while (totalTextHeight > maxTextHeight && fitScale > minFitScale) {
                fitScale = (fitScale - 0.05f).coerceAtLeast(minFitScale)
                titleLayout = buildTitle(fitScale)
                noteLayout = buildNote(fitScale)
                noteGap = if (noteLayout != null) 4f * fitScale else 0f
                totalTextHeight = titleLayout.height + noteGap + (noteLayout?.height ?: 0)
            }

            val textLeft = box.x + hPad + taskOffset
            val textTop = (box.y + (box.height - totalTextHeight) / 2f).coerceAtLeast(box.y + 2f)

            canvas.save()
            canvas.clipRect(cardRect)
            canvas.translate(textLeft, textTop)
            titleLayout.draw(canvas)
            if (noteLayout != null) {
                canvas.translate(0f, titleLayout.height + noteGap)
                noteLayout.draw(canvas)
            }
            canvas.restore()

            if (hasBadge) {
                val badgeH = 18f
                val actualBadgeW = (badgeWidth - 6f).coerceAtLeast(22f)
                val badgeLeft = box.x + box.width - hPad - actualBadgeW
                val badgeTop = box.y + (box.height - badgeH) / 2f
                badgeRect.set(badgeLeft, badgeTop, badgeLeft + actualBadgeW, badgeTop + badgeH)
                fillPaint.color = ColorUtils.blendARGB(palette.badgeFillColor, branchColor, 0.25f)
                canvas.drawRoundRect(badgeRect, badgeH / 2f, badgeH / 2f, fillPaint)

                val badgeLabel = "+${box.hiddenDescendantCount}"
                badgePaint.color = branchColor
                val labelWidth = badgePaint.measureText(badgeLabel)
                val fm = badgePaint.fontMetrics
                val baseline = badgeTop + (badgeH - (fm.descent - fm.ascent)) / 2f - fm.ascent
                canvas.drawText(badgeLabel, badgeLeft + (actualBadgeW - labelWidth) / 2f, baseline, badgePaint)
            }
        }
    }

    private fun toSpannable(annotated: androidx.compose.ui.text.AnnotatedString): CharSequence {
        if (annotated.spanStyles.isEmpty()) return annotated.text
        val ssb = SpannableStringBuilder(annotated.text)
        for (range in annotated.spanStyles) {
            val start = range.start.coerceIn(0, ssb.length)
            val end = range.end.coerceIn(start, ssb.length)
            if (start >= end) continue
            val style = range.item
            if (style.fontWeight == FontWeight.Bold) {
                ssb.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (style.textDecoration == TextDecoration.LineThrough) {
                ssb.setSpan(StrikethroughSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (style.fontFamily == FontFamily.Monospace) {
                ssb.setSpan(TypefaceSpan("monospace"), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (style.background.alpha > 0f) {
                ssb.setSpan(
                    BackgroundColorSpan(style.background.toArgb()),
                    start,
                    end,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
            }
        }
        return ssb
    }
}
