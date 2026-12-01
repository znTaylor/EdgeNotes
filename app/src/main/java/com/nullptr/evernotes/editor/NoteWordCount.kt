package com.nullptr.evernotes.editor

import com.nullptr.evernotes.i18n.AppI18n
import com.nullptr.evernotes.i18n.ResolvedLanguage
import com.nullptr.evernotes.outliner.OutlineDocument
import com.nullptr.evernotes.outliner.OutlineNode
import java.text.NumberFormat
import java.util.Locale

/**
 * Counts words in Markdown and Outline documents using CJK character + Latin token rules.
 */
object NoteWordCount {

    private val htmlCommentRegex = Regex("""<!--[\s\S]*?-->""")
    private val fenceLineRegex = Regex("""(?m)^[ \t]{0,3}(?:`{3,}|~{3,})[^\n]*$""")
    private val imageRegex = Regex("""!\[[^\]]*\]\([^)]*\)""")
    private val linkRegex = Regex("""\[([^\]]*)\]\([^)]*\)""")
    private val htmlTagRegex = Regex("""<[^>]+>""")
    private val thematicBreakRegex = Regex("""(?m)^[ \t]{0,3}(?:(?:-[ \t]*){3,}|(?:\*[ \t]*){3,}|(?:_[ \t]*){3,})$""")
    private val blockquotePrefixRegex = Regex("""(?m)^[ \t]{0,3}(?:>[ \t]?)+""")
    private val headingPrefixRegex = Regex("""(?m)^[ \t]{0,3}#{1,6}[ \t]+""")
    private val unorderedListPrefixRegex = Regex("""(?m)^[ \t]*[-*+][ \t]+(?:\[[xX ]\][ \t]+)?""")
    private val orderedListPrefixRegex = Regex("""(?m)^[ \t]*\d+[.)][ \t]+(?:\[[xX ]\][ \t]+)?""")
    private val inlineEmphasisRegex = Regex("""[*~`]+|==|(?<![A-Za-z0-9])_+|_+(?![A-Za-z0-9])""")
    private val latinWordRegex = Regex("""[A-Za-z0-9]+(?:['’_.-][A-Za-z0-9]+)*""")

    /**
     * Strips Markdown/HTML formatting syntax and counts CJK characters plus Latin/alphanumeric words.
     */
    fun countMarkdown(markdown: String): Int {
        if (markdown.isBlank()) return 0

        var cleaned = htmlCommentRegex.replace(markdown, " ")
        cleaned = fenceLineRegex.replace(cleaned, "")
        cleaned = imageRegex.replace(cleaned, " ")
        cleaned = linkRegex.replace(cleaned) { it.groupValues[1] }
        cleaned = htmlTagRegex.replace(cleaned, " ")
        cleaned = thematicBreakRegex.replace(cleaned, "")
        cleaned = blockquotePrefixRegex.replace(cleaned, "")
        cleaned = headingPrefixRegex.replace(cleaned, "")
        cleaned = unorderedListPrefixRegex.replace(cleaned, "")
        cleaned = orderedListPrefixRegex.replace(cleaned, "")
        cleaned = inlineEmphasisRegex.replace(cleaned, "")

        val cjkCount = countCjkCodePoints(cleaned)
        val latinCount = latinWordRegex.findAll(cleaned).count()
        return cjkCount + latinCount
    }

    /**
     * Counts words across every node in [doc], including collapsed subtrees, notes, and raw blocks.
     */
    fun countOutline(doc: OutlineDocument): Int {
        if (doc.roots.isEmpty()) return 0

        var total = 0
        val stack = ArrayDeque<OutlineNode>(doc.roots.size)
        doc.roots.forEach { stack.addLast(it) }
        while (stack.isNotEmpty()) {
            val node = stack.removeLast()
            total += countMarkdown(node.text)
            total += countMarkdown(node.note)
            val raw = node.rawBlock
            if (raw != null) {
                total += countMarkdown(raw)
            }
            for (child in node.children) {
                stack.addLast(child)
            }
        }
        return total
    }

    /**
     * Formats [count] with US thousands separators and a localized unit suffix (e.g., `"1,234 字"` or `"1,234 words"`).
     */
    fun formatWordCount(
        count: Int,
        lang: ResolvedLanguage = AppI18n.current(),
    ): String {
        val safeCount = count.coerceAtLeast(0)
        val formatted = NumberFormat.getIntegerInstance(Locale.US).format(safeCount)
        return if (lang.isEnglish) {
            if (safeCount == 1) "$formatted word" else "$formatted words"
        } else {
            "$formatted 字"
        }
    }

    private fun countCjkCodePoints(text: String): Int {
        var count = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            if (isCjkCodePoint(cp)) {
                count++
            }
            i += Character.charCount(cp)
        }
        return count
    }

    private fun isCjkCodePoint(cp: Int): Boolean {
        return cp in 0x4E00..0x9FFF ||
            cp in 0x3400..0x4DBF ||
            cp in 0xF900..0xFAFF ||
            cp in 0x3040..0x30FF ||
            cp in 0xAC00..0xD7AF ||
            cp in 0x20000..0x2EBEF
    }
}
