package com.nullptr.evernotes.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SelectionMarkdownReplacerTest {

    @Test
    fun replacesAndAppendsUniqueMatch() {
        val source = "第一段。\n\n这是一句需要润色的原话。\n\n结尾。"
        assertEquals(
            "第一段。\n\n润色后的表达。\n\n结尾。",
            SelectionMarkdownReplacer.replaceUniqueSelection(source, "这是一句需要润色的原话。", "润色后的表达。", append = false),
        )
        assertEquals(
            "第一段。\n\n这是一句需要润色的原话。\n\n补充说明。\n\n结尾。",
            SelectionMarkdownReplacer.replaceUniqueSelection(source, "这是一句需要润色的原话。", "补充说明。", append = true),
        )
    }

    @Test
    fun replaceUniqueSelectionRejectsMissingAndAmbiguousMatches() {
        val dup = "重复文本\n\n中间段落\n\n重复文本"
        assertNull(SelectionMarkdownReplacer.replaceUniqueSelection(dup, "重复文本", "新文本", append = false))
        assertNull(SelectionMarkdownReplacer.replaceUniqueSelection("abc", "不存在", "新文本", append = false))
        assertNull(SelectionMarkdownReplacer.replaceUniqueSelection("abc", "   ", "新文本", append = false))
        assertNull(SelectionMarkdownReplacer.replaceUniqueSelection("abc", "abc", "  ", append = false))
    }

    @Test
    fun fallsBackToTrimmedSelectionOnlyWhenExactMatchIsAbsent() {
        val source = "开头\n\n目标句子\n\n结尾"
        assertEquals(
            "开头\n\n新句子\n\n结尾",
            SelectionMarkdownReplacer.replaceUniqueSelection(source, "  目标句子 \n", "  新句子  ", append = false),
        )

        val dup = "目标句子\n\n目标句子"
        assertNull(SelectionMarkdownReplacer.replaceUniqueSelection(dup, "  目标句子  ", "新句子", append = false))
    }

    @Test
    fun preservesDollarSignsAndBackslashesInReplacement() {
        val source = "Price: old"
        assertEquals(
            "Price: $1 \\0",
            SelectionMarkdownReplacer.replaceUniqueSelection(source, "old", "$1 \\0", append = false),
        )
    }
}
