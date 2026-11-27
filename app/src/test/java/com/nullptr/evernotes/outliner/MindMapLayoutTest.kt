package com.nullptr.evernotes.outliner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MindMapLayoutTest {
    private val fixedMeasure: (String, String, Int, Boolean) -> MindMapTextSize = { title, note, _, _ ->
        MindMapTextSize(
            width = (title.length * 14f).coerceIn(80f, 360f),
            height = if (note.isBlank()) 44f else 68f,
        )
    }

    private fun assertZeroOverlaps(scene: MindMapScene) {
        val boxes = scene.nodes
        for (i in boxes.indices) {
            val box = boxes[i]
            assertTrue("Non-positive box size for ${box.title}", box.width > 0f && box.height > 0f)
            assertTrue(
                "Box ${box.title} out of bounds (${box.x}, ${box.y}, ${box.width}, ${box.height}) vs (${scene.boundsWidth}, ${scene.boundsHeight})",
                box.x >= 0f &&
                    box.y >= 0f &&
                    box.x + box.width <= scene.boundsWidth + 0.01f &&
                    box.y + box.height <= scene.boundsHeight + 0.01f,
            )
            for (j in i + 1 until boxes.size) {
                val a = boxes[i]
                val b = boxes[j]
                val overlapX = a.x < b.x + b.width && a.x + a.width > b.x
                val overlapY = a.y < b.y + b.height && a.y + a.height > b.y
                assertFalse("Overlap between ${a.title} and ${b.title}", overlapX && overlapY)
            }
        }
        assertTrue(scene.boundsWidth > 0f && scene.boundsHeight > 0f)
    }

    @Test
    fun bothDirectionsProduceNonOverlappingBoxesAndTrackCollapsedCounts() {
        val md = """
            - 分支一
              - 子节点 1A
              - 子节点 1B
                - 孙节点
            - 分支二
              - 子节点 2A
            - 分支三
              - 子节点 3A
        """.trimIndent()
        var seq = 0
        val doc = OutlineMarkdownCodec.parse(md) { "id_${++seq}" }
        // Collapse first root branch (with 3 descendants: 1A, 1B, Grandchild)
        val collapsedRoots = doc.roots.mapIndexed { idx, n -> if (idx == 0) n.copy(collapsed = true) else n }
        val collapsedDoc = OutlineDocument(collapsedRoots)

        val rightScene = MindMapLayout.compute("中心主题", collapsedDoc, direction = MindMapDirection.RightOnly, measureText = fixedMeasure)
        assertZeroOverlaps(rightScene)
        val branch1 = rightScene.nodes.first { it.title == "分支一" }
        assertEquals(3, branch1.hiddenDescendantCount)

        val balancedScene = MindMapLayout.compute("中心主题", collapsedDoc, direction = MindMapDirection.BalancedBothSides, measureText = fixedMeasure)
        assertZeroOverlaps(balancedScene)
        assertTrue(balancedScene.nodes.any { it.side == -1 })
        assertTrue(balancedScene.nodes.any { it.side == 1 })
    }

    @Test
    fun zoomedSubtreeUsesZoomedNodeAsRoot() {
        val doc = OutlineMarkdownCodec.parse("- 父级\n  - 子级A\n  - 子级B")
        val parentId = doc.roots[0].id
        val scene = MindMapLayout.compute("整篇标题", doc, zoomedRootId = parentId, direction = MindMapDirection.RightOnly, measureText = fixedMeasure)
        assertEquals("父级", scene.rootBox.title)
        assertEquals(3, scene.nodes.size)
        assertZeroOverlaps(scene)
    }

    @Test
    fun largeAndEmptyTreesHaveNoOverlapAndClampedExportScale() {
        val emptyDoc = OutlineMarkdownCodec.parse("")
        assertZeroOverlaps(MindMapLayout.compute("", emptyDoc, measureText = fixedMeasure))

        val largeMd = buildString {
            repeat(12) { p ->
                appendLine("- 主题$p")
                repeat(4) { c -> appendLine("  - 子项$p-$c") }
            }
        }
        val largeDoc = OutlineMarkdownCodec.parse(largeMd)
        val largeScene = MindMapLayout.compute("大图", largeDoc, direction = MindMapDirection.BalancedBothSides, measureText = fixedMeasure)
        assertTrue(largeScene.nodes.size > 50)
        assertZeroOverlaps(largeScene)

        val normalScale = MindMapExporter.computeExportScale(800f, 600f)
        assertEquals(2f, normalScale, 0.001f)
        val clampedScale = MindMapExporter.computeExportScale(5000f, 3000f)
        assertTrue(5000f * clampedScale <= 4096.5f)
    }

    @Test
    fun balancedTwoBranchesSplitOppositeSidesAndInheritBranchColors() {
        val md = """
            - 左侧或右侧甲
              - 子甲1
                - 孙甲1
            - 左侧或右侧乙
              - 子乙1
        """.trimIndent()
        var seq = 0
        val doc = OutlineMarkdownCodec.parse(md) { "n_${++seq}" }
        val scene = MindMapLayout.compute(
            rootTitle = "双分支",
            doc = doc,
            direction = MindMapDirection.BalancedBothSides,
            measureText = fixedMeasure,
        )

        assertZeroOverlaps(scene)
        val byTitle = scene.nodes.associateBy { it.title }
        val a = byTitle.getValue("左侧或右侧甲")
        val aChild = byTitle.getValue("子甲1")
        val aGrandchild = byTitle.getValue("孙甲1")
        val b = byTitle.getValue("左侧或右侧乙")
        val bChild = byTitle.getValue("子乙1")

        assertTrue(a.side != b.side)
        assertEquals(a.side, aChild.side)
        assertEquals(a.side, aGrandchild.side)
        assertEquals(a.branchColorIndex, aChild.branchColorIndex)
        assertEquals(a.branchColorIndex, aGrandchild.branchColorIndex)
        assertEquals(b.side, bChild.side)
        assertEquals(b.branchColorIndex, bChild.branchColorIndex)
        assertTrue(a.branchColorIndex != b.branchColorIndex)

        val nodeIds = scene.nodes.map { it.nodeId }.toSet()
        assertEquals(scene.nodes.size - 1, scene.edges.size)
        assertTrue(scene.edges.all { it.fromId in nodeIds && it.toId in nodeIds })
    }

    @Test
    fun rawBlocksDisplaySummaryAndPortraitExportScaleClampsHeight() {
        val md = """
            - 笔记节点
              > 这是一条备注

            ```kotlin
            println("hello")
            ```
        """.trimIndent()
        var seq = 0
        val doc = OutlineMarkdownCodec.parse(md) { "r_${++seq}" }
        val scene = MindMapLayout.compute("测试", doc, measureText = fixedMeasure)
        assertZeroOverlaps(scene)
        val noteNode = scene.nodes.first { it.title == "笔记节点" }
        assertEquals("这是一条备注", noteNode.notePreview)
        assertTrue(scene.nodes.any { it.title == "代码块" })

        val portraitScale = MindMapExporter.computeExportScale(1200f, 8192f)
        assertTrue(8192f * portraitScale <= 4096.5f)
        assertTrue(MindMapExporter.computeExportScale(0f, 0f) > 0f)
    }

    @Test
    fun exporterTextBoundsNeverTruncateTightFractionalBoxes() {
        val fractionalMeasure: (String, String, Int, Boolean) -> MindMapTextSize = { title, _, _, _ ->
            // Simulate a tight fractional single-line width/height such as 98.4dp x 21.6dp
            MindMapTextSize(
                width = if (title == "紧致标题") 98.4f else 120.7f,
                height = 21.6f,
            )
        }
        var seq = 0
        val doc = OutlineMarkdownCodec.parse("- [ ] 紧致标题\n  - 子节点") { "t_${++seq}" }
        val collapsedDoc = OutlineDocument(doc.roots.map { it.copy(collapsed = true) })
        val scene = MindMapLayout.compute("根节点", collapsedDoc, measureText = fractionalMeasure)

        val tightNode = scene.nodes.first { it.title == "紧致标题" }
        val availW = MindMapExporter.availableTextWidth(tightNode)
        val availH = MindMapExporter.availableTextHeight(tightNode)
        assertTrue("Expected availableTextWidth ($availW) >= 99 to avoid line-wrap", availW >= 99)
        assertTrue("Expected availableTextHeight ($availH) >= 21.59", availH >= 21.6f - 0.001f)

        val ceiledScene = MindMapLayout.compute("根节点", collapsedDoc) { _, _, _, _ ->
            MindMapTextSize(width = 99f, height = 22f)
        }
        val ceiledNode = ceiledScene.nodes.first { it.title == "紧致标题" }
        assertEquals(99, MindMapExporter.availableTextWidth(ceiledNode))
        assertEquals(22f, MindMapExporter.availableTextHeight(ceiledNode), 0.001f)
    }
}
