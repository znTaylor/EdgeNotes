package com.nullptr.evernotes.outliner

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OutlineInlineFormatterTest {
    private val styles = OutlineInlineStyles(
        highlightBgArgb = 0x44FFE066,
        highlightTextArgb = 0xFF1A1A1A,
        codeBgArgb = 0x22888888,
    )

    @Test
    fun formatReadOnlyStripsMarkersAndAppliesSpans() {
        val formatted = OutlineInlineFormatter.formatReadOnly("普通 **加粗** ==高亮== ~~删除~~ `code`", styles)
        assertEquals("普通 加粗 高亮 删除 code", formatted.text)
        assertTrue(formatted.spanStyles.size >= 4)
        assertTrue(formatted.spanStyles.any { it.item.fontWeight == FontWeight.Bold })
        assertTrue(formatted.spanStyles.any { it.item.background == Color(styles.highlightBgArgb) })
        assertTrue(formatted.spanStyles.any { it.item.textDecoration == TextDecoration.LineThrough })
        assertTrue(formatted.spanStyles.any { it.item.fontFamily == FontFamily.Monospace })
    }

    @Test
    fun wrapMarkerWrapsSelectionOrInsertsPairAtCursor() {
        val (wrapped, sel) = OutlineInlineFormatter.wrapMarker("hello world", 6, 11, "**")
        assertEquals("hello **world**", wrapped)
        assertEquals(6 to 15, sel)

        val (inserted, cursor) = OutlineInlineFormatter.wrapMarker("ab", 1, 1, "==")
        assertEquals("a====b", inserted)
        assertEquals(3 to 3, cursor)
    }

    @Test
    fun editTransformationPreservesExactOneToOneOffsets() {
        val inputs = listOf(
            "",
            "**未闭合中文输入法组合态",
            "==嵌套**混合== ~~test~~ `c` **b**",
            "前缀****空标记",
        )
        for (raw in inputs) {
            val transformed = OutlineInlineFormatter.buildEditTransformedText(AnnotatedString(raw), styles)
            assertEquals(raw.length, transformed.text.length)
            for (i in 0..raw.length) {
                assertEquals(i, transformed.offsetMapping.originalToTransformed(i))
                assertEquals(i, transformed.offsetMapping.transformedToOriginal(i))
            }
        }
    }

    @Test
    fun editTransformationDimsMarkersAndStylesContent() {
        val raw = "**粗体** ==重点=="
        val transformed = OutlineInlineFormatter.buildEditTransformedText(AnnotatedString(raw), styles)
        assertEquals(raw, transformed.text.text)
        assertTrue(transformed.text.spanStyles.any { it.item.fontWeight == FontWeight.Bold && it.start == 2 && it.end == 4 })
        assertTrue(transformed.text.spanStyles.any { it.item.background == Color(styles.highlightBgArgb) && it.start == 9 && it.end == 11 })
        assertTrue(transformed.text.spanStyles.any { it.start == 0 && it.end == 2 })
        assertTrue(transformed.text.spanStyles.any { it.start == 4 && it.end == 6 })
    }

    @Test
    fun formatReadOnlyKeepsUnclosedAndEmptyMarkersLiteral() {
        val raw = "**** ==== `` **未闭合"
        val formatted = OutlineInlineFormatter.formatReadOnly(raw, styles)
        assertEquals(raw, formatted.text)
        assertEquals(0, formatted.spanStyles.size)
    }

    @Test
    fun wrapMarkerClampsReversedAndOutOfBoundsIndices() {
        val (wrapped, sel) = OutlineInlineFormatter.wrapMarker("abc", 99, 1, "**")
        assertEquals("a**bc**", wrapped)
        assertEquals(1 to 7, sel)
    }
}
