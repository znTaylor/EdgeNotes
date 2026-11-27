package com.nullptr.evernotes.data.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LineDiffTest {

    @Test
    fun computeLineDiff_identicalTextHasZeroChanges() {
        val diff = computeLineDiff("a\nb\nc", "a\nb\nc")
        assertEquals(0, diff.addedCount)
        assertEquals(0, diff.removedCount)
        assertEquals(3, diff.rows.size)
        assertTrue(diff.rows.all { it.kind == DiffKind.Same })
    }

    @Test
    fun computeLineDiff_detectsAddedRemovedAndModifiedLines() {
        val diff = computeLineDiff(
            original = "第一行\n第二行旧\n第三行\n第四行",
            revised = "第一行\n第二行新\n插入行\n第三行\n第四行",
        )
        assertEquals(2, diff.addedCount)
        assertEquals(1, diff.removedCount)
        assertEquals(
            listOf(
                DiffKind.Same,
                DiffKind.Removed,
                DiffKind.Added,
                DiffKind.Added,
                DiffKind.Same,
                DiffKind.Same,
            ),
            diff.rows.map { it.kind },
        )
    }

    @Test
    fun computeLineDiff_handlesEmptyAndLargeInputsCleanly() {
        val fromEmpty = computeLineDiff("", "one\ntwo")
        assertEquals(2, fromEmpty.addedCount)
        assertEquals(0, fromEmpty.removedCount)

        val largeLeft = (1..700).joinToString("\n") { "old line $it" }
        val largeRight = (1..700).joinToString("\n") { "new line $it" }
        val largeDiff = computeLineDiff(largeLeft, largeRight)
        assertEquals(700, largeDiff.removedCount)
        assertEquals(700, largeDiff.addedCount)
        assertEquals(1400, largeDiff.rows.size)
    }
}
