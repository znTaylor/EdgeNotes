package com.nullptr.evernotes.data.ai

enum class DiffKind {
    Same,
    Removed,
    Added,
}

data class LineDiffRow(
    val kind: DiffKind,
    val oldLine: Int?,
    val newLine: Int?,
    val text: String,
)

data class LineDiffResult(
    val rows: List<LineDiffRow>,
    val addedCount: Int,
    val removedCount: Int,
)

/**
 * Computes a clean unified line-level diff for comparing original note content with an AI draft.
 * Trims common prefix/suffix lines first and bounds DP table size to stay responsive on very large notes.
 */
fun computeLineDiff(original: String, revised: String): LineDiffResult {
    val left = splitLines(original)
    val right = splitLines(revised)

    var prefix = 0
    while (prefix < left.size && prefix < right.size && left[prefix] == right[prefix]) {
        prefix++
    }

    var leftEnd = left.size
    var rightEnd = right.size
    while (leftEnd > prefix && rightEnd > prefix && left[leftEnd - 1] == right[rightEnd - 1]) {
        leftEnd--
        rightEnd--
    }

    val rows = mutableListOf<LineDiffRow>()
    var added = 0
    var removed = 0

    for (i in 0 until prefix) {
        rows += LineDiffRow(DiffKind.Same, oldLine = i + 1, newLine = i + 1, text = left[i])
    }

    val midLeft = left.subList(prefix, leftEnd)
    val midRight = right.subList(prefix, rightEnd)
    val m = midLeft.size
    val n = midRight.size

    if (m.toLong() * n.toLong() <= 250_000L && (m > 0 || n > 0)) {
        val cols = n + 1
        val dp = IntArray((m + 1) * cols)
        for (i in m - 1 downTo 0) {
            val rowOffset = i * cols
            val nextRowOffset = (i + 1) * cols
            for (j in n - 1 downTo 0) {
                dp[rowOffset + j] = if (midLeft[i] == midRight[j]) {
                    1 + dp[nextRowOffset + j + 1]
                } else {
                    maxOf(dp[nextRowOffset + j], dp[rowOffset + j + 1])
                }
            }
        }

        var i = 0
        var j = 0
        while (i < m && j < n) {
            if (midLeft[i] == midRight[j]) {
                rows += LineDiffRow(DiffKind.Same, oldLine = prefix + i + 1, newLine = prefix + j + 1, text = midLeft[i])
                i++
                j++
            } else if (dp[(i + 1) * cols + j] >= dp[i * cols + j + 1]) {
                rows += LineDiffRow(DiffKind.Removed, oldLine = prefix + i + 1, newLine = null, text = midLeft[i])
                removed++
                i++
            } else {
                rows += LineDiffRow(DiffKind.Added, oldLine = null, newLine = prefix + j + 1, text = midRight[j])
                added++
                j++
            }
        }
        while (i < m) {
            rows += LineDiffRow(DiffKind.Removed, oldLine = prefix + i + 1, newLine = null, text = midLeft[i])
            removed++
            i++
        }
        while (j < n) {
            rows += LineDiffRow(DiffKind.Added, oldLine = null, newLine = prefix + j + 1, text = midRight[j])
            added++
            j++
        }
    } else if (m > 0 || n > 0) {
        // Large-note fallback: show removed lines then added lines for the differing middle region.
        for (i in 0 until m) {
            rows += LineDiffRow(DiffKind.Removed, oldLine = prefix + i + 1, newLine = null, text = midLeft[i])
            removed++
        }
        for (j in 0 until n) {
            rows += LineDiffRow(DiffKind.Added, oldLine = null, newLine = prefix + j + 1, text = midRight[j])
            added++
        }
    }

    val tailCount = left.size - leftEnd
    for (k in 0 until tailCount) {
        val oldIdx = leftEnd + k
        val newIdx = rightEnd + k
        rows += LineDiffRow(DiffKind.Same, oldLine = oldIdx + 1, newLine = newIdx + 1, text = left[oldIdx])
    }

    return LineDiffResult(rows = rows, addedCount = added, removedCount = removed)
}

private fun splitLines(text: String): List<String> {
    if (text.isEmpty()) return emptyList()
    return text.replace("\r\n", "\n").replace("\r", "\n").split('\n')
}
