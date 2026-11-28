package com.nullptr.evernotes.editor

/**
 * Safely replaces or appends to a uniquely matching selection inside raw Markdown text.
 */
object SelectionMarkdownReplacer {

    /**
     * Replaces or appends [replacement] at the single unique occurrence of [selectedText] in [fullMarkdown].
     * Returns `null` when inputs are blank or when the selection matches zero or multiple locations.
     */
    fun replaceUniqueSelection(
        fullMarkdown: String,
        selectedText: String,
        replacement: String,
        append: Boolean,
    ): String? {
        if (selectedText.isBlank() || replacement.isBlank()) return null

        var target = selectedText
        var matchStart = findUniqueMatchIndex(fullMarkdown, target)
        if (matchStart == MATCH_NOT_FOUND) {
            val trimmed = selectedText.trim()
            if (trimmed != selectedText) {
                target = trimmed
                matchStart = findUniqueMatchIndex(fullMarkdown, target)
            }
        }
        if (matchStart < 0) return null

        val trimmedReplacement = replacement.trim()
        val updatedSegment = if (append) {
            "$target\n\n$trimmedReplacement"
        } else {
            trimmedReplacement
        }
        return fullMarkdown.replaceRange(matchStart, matchStart + target.length, updatedSegment)
    }

    private const val MATCH_NOT_FOUND = -1
    private const val MATCH_AMBIGUOUS = -2

    private fun findUniqueMatchIndex(haystack: String, needle: String): Int {
        val first = haystack.indexOf(needle)
        if (first < 0) return MATCH_NOT_FOUND
        val second = haystack.indexOf(needle, startIndex = first + 1)
        return if (second >= 0) MATCH_AMBIGUOUS else first
    }
}
