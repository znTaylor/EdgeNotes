package com.nullptr.evernotes.outliner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OutlineMarkdownCodecTest {
    private var seq = 0
    private fun nextId() = "n${++seq}"

    @Test
    fun parseAndSerializeRoundTripsTasksNotesHeadingsAndNesting() {
        val md = """
            - # 产品规划
              > Q3 重点目标
              > 对齐网页端
              - [ ] 完成大纲引擎
                - [x] 支持**加粗**和==高亮==
        """.trimIndent()
        val doc = OutlineMarkdownCodec.parse(md, ::nextId)
        assertEquals(1, doc.roots.size)
        val root = doc.roots.first()
        assertEquals(1, root.headingLevel)
        assertEquals("产品规划", root.text)
        assertEquals("Q3 重点目标\n对齐网页端", root.note)
        assertEquals(OutlineTaskState.Unchecked, root.children[0].taskState)
        assertEquals(OutlineTaskState.Checked, root.children[0].children[0].taskState)
        assertEquals(md, OutlineMarkdownCodec.serialize(doc))
    }

    @Test
    fun parsePreservesRawBlocksAndNestsTopLevelHeadings() {
        val md = """
            # 第一章

            正文段落

            ```kotlin
            fun hi() = 1
            ```

            | A | B |
            | --- | --- |
            | 1 | 2 |
        """.trimIndent()
        val doc = OutlineMarkdownCodec.parse(md, ::nextId)
        assertEquals(1, doc.roots.size)
        val h1 = doc.roots[0]
        assertEquals(1, h1.headingLevel)
        assertEquals(3, h1.children.size)
        assertEquals("正文段落", h1.children[0].text)
        assertNotNull(h1.children[1].rawBlock)
        assertTrue(h1.children[1].rawBlock!!.contains("fun hi() = 1"))
        assertNotNull(h1.children[2].rawBlock)
        assertTrue(OutlineMarkdownCodec.plainSummary(h1.children[1].rawBlock!!).isNotBlank())
        val out = OutlineMarkdownCodec.serialize(doc)
        assertTrue(out.contains("```kotlin\nfun hi() = 1\n```"))
        assertTrue(out.contains("| A | B |"))
    }

    @Test
    fun blankMarkdownSeedsSingleEmptyNodeAndSerializesToEmptyString() {
        val doc = OutlineMarkdownCodec.parse("   \n  ", ::nextId)
        assertEquals(1, doc.roots.size)
        assertEquals("", doc.roots[0].text)
        assertEquals("", OutlineMarkdownCodec.serialize(doc))
    }

    @Test
    fun parseHandlesCrlfAndMixedIndent() {
        val crlf = "- 顶层\r\n    - 四空格子级\r\n\t\t- Tab孙级\r\n"
        val doc = OutlineMarkdownCodec.parse(crlf, ::nextId)
        assertEquals(1, doc.roots.size)
        val child = doc.roots[0].children[0]
        assertEquals("四空格子级", child.text)
        assertFalse(child.text.contains("\r"))
        assertEquals("Tab孙级", child.children[0].text)
        assertFalse(OutlineMarkdownCodec.serialize(doc).contains("\r"))
    }

    @Test
    fun parsePreservesMathImagesAttachmentsTildeFencesAndPlainSummaries() {
        val md = """
            ~~~python
            print("hi")
            ~~~

            $$
            E = mc^2
            $$

            ![架构图](https://example.com/arch.png)

            [📎 spec.pdf](https://example.com/spec.pdf)

            | 列1 | 列2 |
            | :--- | ---: |
            | a | b |

            - 后续节点
        """.trimIndent()
        val doc = OutlineMarkdownCodec.parse(md, ::nextId)
        assertEquals(6, doc.roots.size)
        assertEquals("代码块", OutlineMarkdownCodec.plainSummary(doc.roots[0].rawBlock!!))
        assertEquals("公式块", OutlineMarkdownCodec.plainSummary(doc.roots[1].rawBlock!!))
        assertEquals("图片/附件", OutlineMarkdownCodec.plainSummary(doc.roots[2].rawBlock!!))
        assertEquals("图片/附件", OutlineMarkdownCodec.plainSummary(doc.roots[3].rawBlock!!))
        assertEquals("表格", OutlineMarkdownCodec.plainSummary(doc.roots[4].rawBlock!!))
        assertEquals("后续节点", doc.roots[5].text)

        val serialized = OutlineMarkdownCodec.serialize(doc)
        assertTrue(serialized.contains("[📎 spec.pdf](https://example.com/spec.pdf)\n\n| 列1 | 列2 |"))
        assertTrue(serialized.contains("| a | b |\n\n- 后续节点"))
    }

    @Test
    fun parseTopLevelHeadingStackAndAlternateListMarkersWithoutFalsePositives() {
        val md = """
            # 一级
            ## 二级A
            ### 三级
            * 星号子项
            + 加号子项
            ## 二级B
            1. [X] 有序已完成
            2. #tag 不是标题
            3. [1] 不是待办
            4. ```inline``` 行内代码
        """.trimIndent()
        val doc = OutlineMarkdownCodec.parse(md, ::nextId)
        assertEquals(1, doc.roots.size)
        val h1 = doc.roots[0]
        assertEquals(2, h1.children.size)
        val h2a = h1.children[0]
        assertEquals("二级A", h2a.text)
        val h3 = h2a.children[0]
        assertEquals(3, h3.headingLevel)
        assertEquals("星号子项", h3.children[0].text)
        assertEquals("加号子项", h3.children[1].text)

        val h2b = h1.children[1]
        assertEquals("二级B", h2b.text)
        assertEquals(4, h2b.children.size)
        assertEquals(OutlineTaskState.Checked, h2b.children[0].taskState)
        assertEquals("有序已完成", h2b.children[0].text)
        assertEquals(0, h2b.children[1].headingLevel)
        assertEquals("#tag 不是标题", h2b.children[1].text)
        assertEquals(OutlineTaskState.None, h2b.children[2].taskState)
        assertEquals("[1] 不是待办", h2b.children[2].text)
        assertEquals("```inline``` 行内代码", h2b.children[3].text)
    }
}
