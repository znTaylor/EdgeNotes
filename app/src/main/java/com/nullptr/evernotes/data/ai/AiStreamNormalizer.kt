package com.nullptr.evernotes.data.ai

import com.nullptr.evernotes.data.api.AiGenerationResultBoundary

/**
 * Incrementally strips `resultBoundary` markers and optional outer ```` ```markdown ```` fences
 * from a streamed AI response, while keeping a safe full-text fallback if markers were omitted.
 *
 * Ports `AiGenerationStreamNormalizer` from upstream EdgeEver (`AiDirectStream.swift`).
 */
class AiStreamNormalizer(
    private val resultBoundary: AiGenerationResultBoundary,
) {
    private var pending = ""
    private var boundaryStarted = resultBoundary.start.isEmpty()
    private var boundaryFinished = false
    private var openingLineRemoved = false
    private var wrapperResolved = false
    private var fencedMarkdown = false

    /** The result opened with the start marker but never reached the end marker. */
    val isUnterminated: Boolean
        get() = resultBoundary.start.isNotEmpty() && boundaryStarted && !boundaryFinished

    /** The end marker arrived (or no end marker was expected when boundary start/end are empty). */
    val isComplete: Boolean
        get() = boundaryFinished

    fun push(value: String): String {
        if (boundaryFinished || value.isEmpty()) return ""
        pending += value

        if (!boundaryStarted) {
            val startIndex = pending.indexOf(resultBoundary.start)
            if (startIndex < 0) return ""
            pending = pending.substring(startIndex + resultBoundary.start.length)
            boundaryStarted = true
        }

        if (!removeOpeningLine()) return ""
        if (!resolveMarkdownWrapper(finishing = false)) return ""

        if (resultBoundary.end.isNotEmpty()) {
            val endIndex = pending.indexOf(resultBoundary.end)
            if (endIndex >= 0) {
                val output = stripClosingWrapper(pending.substring(0, endIndex))
                    .replace(TRAILING_LINE_SPACES_REGEX, "")
                pending = ""
                boundaryFinished = true
                return output
            }

            val retained = resultBoundary.end.length
            if (pending.length <= retained) return ""
            val split = pending.length - retained
            val output = pending.substring(0, split)
            pending = pending.substring(split)
            return output
        }

        val output = pending
        pending = ""
        return output
    }

    fun finish(): String {
        if (boundaryFinished) return ""
        if (!boundaryStarted) {
            return normalizeFull(pending, resultBoundary)
        }
        if (resultBoundary.end.isNotEmpty() && pending.contains(resultBoundary.end)) {
            boundaryFinished = true
        }
        removeOpeningLine()
        resolveMarkdownWrapper(finishing = true)
        val withoutEnd = if (resultBoundary.end.isNotEmpty()) {
            pending.replace(resultBoundary.end, "")
        } else {
            pending
        }
        return stripClosingWrapper(withoutEnd).trimEnd()
    }

    private fun removeOpeningLine(): Boolean {
        if (openingLineRemoved) return true
        val match = OPENING_LINE_REGEX.find(pending)?.takeIf { it.range.first == 0 }
        if (match != null) {
            pending = pending.substring(match.range.last + 1)
            openingLineRemoved = true
            return true
        }
        if (ONLY_SPACES_CR_REGEX.matches(pending)) return false
        openingLineRemoved = true
        return true
    }

    private fun resolveMarkdownWrapper(finishing: Boolean): Boolean {
        if (wrapperResolved) return true
        val match = OPENING_FENCE_REGEX.find(pending)?.takeIf { it.range.first == 0 }
        if (match != null) {
            pending = pending.substring(match.range.last + 1)
            fencedMarkdown = true
            wrapperResolved = true
            return true
        }
        if (!finishing && !ANY_LINE_BREAK_REGEX.containsMatchIn(pending)) return false
        wrapperResolved = true
        return true
    }

    private fun stripClosingWrapper(value: String): String {
        if (!fencedMarkdown) return value
        return value.replace(CLOSING_FENCE_REGEX, "")
    }

    companion object {
        private val OPENING_LINE_REGEX = Regex("""^[ \t]*(?:\r\n|\r|\n)""")
        private val ONLY_SPACES_CR_REGEX = Regex("""^[ \t]*\r?$""")
        private val OPENING_FENCE_REGEX = Regex("""^```(?:markdown|md)[ \t]*(?:\r\n|\r|\n)""", RegexOption.IGNORE_CASE)
        private val ANY_LINE_BREAK_REGEX = Regex("""\r\n|\r|\n""")
        private val CLOSING_FENCE_REGEX = Regex("""(?:\r\n|\r|\n)```[ \t]*(?:\r\n|\r|\n)?$""")
        private val TRAILING_LINE_SPACES_REGEX = Regex("""[\t ]*(?:\r\n|\r|\n)?$""")
        private val FULL_FENCE_REGEX = Regex("""^```(?:markdown|md)[ \t]*\n([\s\S]*?)\n```[ \t]*$""", RegexOption.IGNORE_CASE)

        fun normalizeFull(
            value: String,
            resultBoundary: AiGenerationResultBoundary? = null,
        ): String {
            var result = value.replace("\r\n", "\n").replace("\r", "\n").trim()
            if (resultBoundary != null && resultBoundary.start.isNotEmpty()) {
                val startIndex = result.indexOf(resultBoundary.start)
                if (startIndex >= 0) {
                    val contentStart = startIndex + resultBoundary.start.length
                    val endIndex = if (resultBoundary.end.isNotEmpty()) {
                        result.indexOf(resultBoundary.end, contentStart)
                    } else {
                        -1
                    }
                    result = if (endIndex >= contentStart) {
                        result.substring(contentStart, endIndex).trim()
                    } else {
                        var cleaned = result.replace(resultBoundary.start, "")
                        if (resultBoundary.end.isNotEmpty()) {
                            cleaned = cleaned.replace(resultBoundary.end, "")
                        }
                        cleaned.trim()
                    }
                }
            }
            val match = FULL_FENCE_REGEX.matchEntire(result)
            if (match != null) {
                return match.groupValues[1].trim()
            }
            return result
        }
    }
}
