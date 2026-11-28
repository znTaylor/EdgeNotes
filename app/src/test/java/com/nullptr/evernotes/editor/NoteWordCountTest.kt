package com.nullptr.evernotes.editor

import com.nullptr.evernotes.outliner.OutlineDocument
import com.nullptr.evernotes.outliner.OutlineNode
import org.junit.Assert.assertEquals
import org.junit.Test

class NoteWordCountTest {

    @Test
    fun countsMixedCjkAndLatinAfterStrippingMarkdownSyntax() {
        val md = """
            <!-- comment ignored -->
            # 标题一
            - [x] 完成 **EdgeNotes v2.0** 的 ==设计==，包含 [链接文字](https://example.com/long-url)
            ![封面图](resource://img-1)
            > 引用 `codeSnippet` 与 it's ok
            ---
            ```kotlin
            val count = 1
            ```
        """.trimIndent()
        // CJK chars: 标,题,一,完,成,的,设,计,包,含,链,接,文,字,引,用,与 (17)
        // Latin/alphanumeric words (excluding fence marker ```kotlin): EdgeNotes, v2.0, codeSnippet, it's, ok, val, count, 1 (8) -> 25
        assertEquals(25, NoteWordCount.countMarkdown(md))
        assertEquals("0 字", NoteWordCount.formatWordCount(0))
        assertEquals("1,234 字", NoteWordCount.formatWordCount(1234))
    }

    @Test
    fun countOutlineIncludesCollapsedSubtreesAndSubNotes() {
        val doc = OutlineDocument(
            roots = listOf(
                OutlineNode(
                    id = "1",
                    text = "**根节点**",
                    note = "小字备注",
                    collapsed = true,
                    children = listOf(
                        OutlineNode(id = "2", text = "collapsed item"),
                    ),
                ),
            ),
        )
        // 3 (根节点) + 4 (小字备注) + 2 (collapsed item) = 9
        assertEquals(9, NoteWordCount.countOutline(doc))
    }

    @Test
    fun countsEmptyAndSyntaxOnlyMarkdownAsZero() {
        assertEquals(0, NoteWordCount.countMarkdown(""))
        assertEquals(0, NoteWordCount.countMarkdown("   \n\t  "))
        assertEquals(0, NoteWordCount.countMarkdown("<!-- hidden comment -->"))
        assertEquals(0, NoteWordCount.countMarkdown("---\n***\n___"))
        assertEquals(0, NoteWordCount.countMarkdown("![image alt](https://example.com/a.png)"))
        assertEquals(0, NoteWordCount.countMarkdown("```json\n```"))
        assertEquals(0, NoteWordCount.countOutline(OutlineDocument(emptyList())))
    }

    @Test
    fun stripsHtmlTildeFencesAndCountsSurrogateCjkAndKanaHangul() {
        val extB = String(Character.toChars(0x20000))
        val md = """
            <div>HTML标签</div>
            ~~~python
            foo_bar = 42
            ~~~
            あいう 한국어 $extB
        """.trimIndent()
        // CJK/Kana/Hangul/ExtB: 标,签 (2) + あ,い,う (3) + 한,국,어 (3) + extB (1) = 9
        // Latin/digits: HTML (1) + foo_bar (1) + 42 (1) = 3 -> 12
        assertEquals(12, NoteWordCount.countMarkdown(md))
    }

    @Test
    fun countOutlineIncludesRawBlockAndNestedChildren() {
        val doc = OutlineDocument(
            roots = listOf(
                OutlineNode(
                    id = "r1",
                    text = "Root",
                    rawBlock = "```sh\necho hi\n```",
                    collapsed = true,
                    children = listOf(
                        OutlineNode(
                            id = "c1",
                            text = "Child",
                            note = "备注",
                            children = listOf(
                                OutlineNode(id = "gc1", text = "孙节点"),
                            ),
                        ),
                    ),
                ),
            ),
        )
        // Root (1) + echo hi (2) + Child (1) + 备注 (2) + 孙节点 (3) = 9
        assertEquals(9, NoteWordCount.countOutline(doc))
    }

    @Test
    fun formatWordCountClampsNegativeValuesToZero() {
        assertEquals("0 字", NoteWordCount.formatWordCount(-10))
        assertEquals("999 字", NoteWordCount.formatWordCount(999))
        assertEquals("1,000,000 字", NoteWordCount.formatWordCount(1_000_000))
    }
}
