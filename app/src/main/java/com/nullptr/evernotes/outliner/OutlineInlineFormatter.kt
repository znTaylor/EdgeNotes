package com.nullptr.evernotes.outliner

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.em

/**
 * Theme-derived color and alpha configuration for rendering outliner inline Markdown.
 */
data class OutlineInlineStyles(
    val highlightBgArgb: Long,
    val highlightTextArgb: Long,
    val codeBgArgb: Long,
    val markerAlpha: Float = 0.35f,
)

/**
 * Inline Markdown formatter supporting `**bold**`, `==highlight==`, `~~strike~~`, and `` `code` ``.
 *
 * Read-only mode strips syntax delimiters; edit mode uses a strict 1:1 [OffsetMapping.Identity]
 * transformation so CJK IME composition never shifts cursor or composing positions.
 */
object OutlineInlineFormatter {
    private enum class InlineKind(val marker: String) {
        Code("`"),
        Bold("**"),
        Highlight("=="),
        Strike("~~"),
    }

    private sealed interface InlineNode {
        data class Text(val start: Int, val end: Int) : InlineNode
        data class Span(
            val kind: InlineKind,
            val start: Int,
            val contentStart: Int,
            val contentEnd: Int,
            val end: Int,
            val children: List<InlineNode>,
        ) : InlineNode
    }

    /**
     * Parses [text] into an [AnnotatedString] with formatting markers stripped.
     */
    fun formatReadOnly(text: String, styles: OutlineInlineStyles): AnnotatedString {
        if (text.isEmpty()) return AnnotatedString("")
        val nodes = parseNodes(text, 0, text.length)
        return buildAnnotatedString {
            fun emit(node: InlineNode) {
                when (node) {
                    is InlineNode.Text -> append(text, node.start, node.end)
                    is InlineNode.Span -> {
                        pushStyle(styleFor(node.kind, styles))
                        node.children.forEach(::emit)
                        pop()
                    }
                }
            }
            nodes.forEach(::emit)
        }
    }

    /**
     * Transforms [text] for live editing while preserving exact character indices (1:1 [OffsetMapping.Identity]).
     */
    @Suppress("DEPRECATION")
    fun buildEditTransformedText(
        text: AnnotatedString,
        styles: OutlineInlineStyles,
    ): TransformedText {
        val raw = text.text
        if (raw.isEmpty()) {
            return TransformedText(text, OffsetMapping.Identity)
        }
        val nodes = parseNodes(raw, 0, raw.length)
        val markerColor = Color(0xFF808080).copy(alpha = styles.markerAlpha.coerceIn(0f, 1f))
        val markerStyle = SpanStyle(color = markerColor, fontSize = 0.85.em)

        val annotated = buildAnnotatedString {
            append(text)
            fun applyNode(node: InlineNode) {
                if (node is InlineNode.Span) {
                    val markerLen = node.kind.marker.length
                    addStyle(markerStyle, node.start, node.start + markerLen)
                    addStyle(markerStyle, node.end - markerLen, node.end)
                    addStyle(styleFor(node.kind, styles), node.contentStart, node.contentEnd)
                    node.children.forEach(::applyNode)
                }
            }
            nodes.forEach(::applyNode)
        }
        return TransformedText(annotated, OffsetMapping.Identity)
    }

    /**
     * Returns a [VisualTransformation] backed by [buildEditTransformedText].
     */
    @Suppress("DEPRECATION")
    fun editVisualTransformation(styles: OutlineInlineStyles): VisualTransformation =
        VisualTransformation { text -> buildEditTransformedText(text, styles) }

    /**
     * Wraps the clamped selection `[selectionStart, selectionEnd)` in [text] with [marker],
     * or inserts a pair of [marker] tokens at the cursor when collapsed.
     */
    fun wrapMarker(
        text: String,
        selectionStart: Int,
        selectionEnd: Int,
        marker: String,
    ): Pair<String, Pair<Int, Int>> {
        val clampedA = selectionStart.coerceIn(0, text.length)
        val clampedB = selectionEnd.coerceIn(0, text.length)
        val start = minOf(clampedA, clampedB)
        val end = maxOf(clampedA, clampedB)
        if (marker.isEmpty()) {
            return text to (start to end)
        }
        return if (start < end) {
            val wrapped = text.substring(0, start) +
                marker +
                text.substring(start, end) +
                marker +
                text.substring(end)
            wrapped to (start to (end + marker.length * 2))
        } else {
            val inserted = text.substring(0, start) +
                marker +
                marker +
                text.substring(start)
            val caret = start + marker.length
            inserted to (caret to caret)
        }
    }

    private fun styleFor(kind: InlineKind, styles: OutlineInlineStyles): SpanStyle = when (kind) {
        InlineKind.Code -> SpanStyle(
            fontFamily = FontFamily.Monospace,
            background = Color(styles.codeBgArgb),
        )
        InlineKind.Bold -> SpanStyle(
            fontWeight = FontWeight.Bold,
        )
        InlineKind.Highlight -> SpanStyle(
            background = Color(styles.highlightBgArgb),
            color = Color(styles.highlightTextArgb),
        )
        InlineKind.Strike -> SpanStyle(
            textDecoration = TextDecoration.LineThrough,
        )
    }

    private fun parseNodes(text: String, start: Int, end: Int): List<InlineNode> {
        val result = mutableListOf<InlineNode>()
        var i = start
        var literalStart = start

        fun flushLiteral(upTo: Int) {
            if (upTo > literalStart) {
                result.add(InlineNode.Text(literalStart, upTo))
            }
        }

        while (i < end) {
            if (text[i] == '`') {
                val close = text.indexOf('`', i + 1)
                if (close in (i + 1) until end) {
                    if (close == i + 1) {
                        // Empty `` pair stays literal
                        i += 2
                        continue
                    }
                    flushLiteral(i)
                    result.add(
                        InlineNode.Span(
                            kind = InlineKind.Code,
                            start = i,
                            contentStart = i + 1,
                            contentEnd = close,
                            end = close + 1,
                            children = listOf(InlineNode.Text(i + 1, close)),
                        ),
                    )
                    i = close + 1
                    literalStart = i
                    continue
                }
            }

            val kind = matchDoubleMarker(text, i, end)
            if (kind != null) {
                val marker = kind.marker
                val contentStart = i + marker.length
                val close = findClosingDoubleMarker(text, marker, contentStart, end)
                if (close >= 0) {
                    if (close == contentStart) {
                        // Empty marker pair (e.g. **** or ====) stays literal
                        i = close + marker.length
                        continue
                    }
                    flushLiteral(i)
                    result.add(
                        InlineNode.Span(
                            kind = kind,
                            start = i,
                            contentStart = contentStart,
                            contentEnd = close,
                            end = close + marker.length,
                            children = parseNodes(text, contentStart, close),
                        ),
                    )
                    i = close + marker.length
                    literalStart = i
                    continue
                }
            }

            i++
        }

        flushLiteral(end)
        return result
    }

    private fun matchDoubleMarker(text: String, index: Int, end: Int): InlineKind? {
        if (index + 2 >= end) return null
        val c0 = text[index]
        val c1 = text[index + 1]
        return when {
            c0 == '*' && c1 == '*' -> InlineKind.Bold
            c0 == '=' && c1 == '=' -> InlineKind.Highlight
            c0 == '~' && c1 == '~' -> InlineKind.Strike
            else -> null
        }
    }

    private fun findClosingDoubleMarker(
        text: String,
        marker: String,
        from: Int,
        end: Int,
    ): Int {
        var j = from
        while (j + 1 < end) {
            if (text[j] == '`') {
                val codeClose = text.indexOf('`', j + 1)
                if (codeClose in (j + 1) until end && codeClose > j + 1) {
                    j = codeClose + 1
                    continue
                }
            }
            if (text[j] == marker[0] && text[j + 1] == marker[1]) {
                return j
            }
            j++
        }
        return -1
    }
}
