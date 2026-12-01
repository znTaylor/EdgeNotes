package com.nullptr.evernotes.outliner

import com.nullptr.evernotes.i18n.AppI18n
import java.util.UUID

/**
 * Bidirectional CommonMark/GFM Markdown codec for [OutlineDocument].
 *
 * Preserves nested lists, task checkboxes, H1-H3 headings, indented blockquote notes,
 * top-level heading hierarchy, and raw complex Markdown blocks (fenced code, GFM tables,
 * math blocks, standalone images/attachments).
 */
object OutlineMarkdownCodec {
    private val fenceRegex = Regex("""^(`{3,}|~{3,})(.*)$""")
    private val headingRegex = Regex("""^(#{1,3})(?:\s+(.*)|$)$""")
    private val unorderedListRegex = Regex("""^[-*+](?:\s+(.*)|$)$""")
    private val orderedListRegex = Regex("""^\d{1,9}\.(?:\s+(.*)|$)$""")
    private val taskPrefixRegex = Regex("""^\[([ xX])\](?:\s+(.*)|$)$""")
    private val tableSeparatorRegex = Regex(
        """^(?:\|?\s*:?-{1,}:?\s*(?:\|\s*:?-{1,}:?\s*)+\|?|\|\s*:?-{1,}:?\s*\|)\s*$""",
    )
    private val imageLineRegex = Regex("""^!\[[^\]]*\]\([^)]+\)$""")
    private val attachmentLineRegex = Regex("""^\[(?:📎|Attachment:|附件[:：])[^\]]*\]\([^)]+\)$""")

    private class MutableNode(
        val id: String,
        var text: String = "",
        val noteLines: MutableList<String> = mutableListOf(),
        var headingLevel: Int = 0,
        var taskState: OutlineTaskState = OutlineTaskState.None,
        var rawBlock: String? = null,
        val children: MutableList<MutableNode> = mutableListOf(),
    ) {
        fun toImmutable(): OutlineNode = OutlineNode(
            id = id,
            text = text,
            note = noteLines.joinToString("\n"),
            headingLevel = headingLevel,
            taskState = taskState,
            rawBlock = rawBlock,
            children = children.map { it.toImmutable() },
        )
    }

    /**
     * Parses [markdown] into an [OutlineDocument], seeding a single empty root node if blank.
     */
    fun parse(
        markdown: String,
        idGenerator: () -> String = { UUID.randomUUID().toString() },
    ): OutlineDocument {
        val normalized = markdown.replace("\r\n", "\n").replace("\r", "\n")
        val lines = normalized.split("\n")

        val roots = mutableListOf<MutableNode>()
        val headingStack = mutableListOf<MutableNode>()
        val listStack = mutableListOf<Pair<Int, MutableNode>>()
        var lastNoteTarget: Pair<Int, MutableNode>? = null

        fun attachByIndent(indent: Int, node: MutableNode) {
            while (listStack.isNotEmpty() && listStack.last().first >= indent) {
                listStack.removeAt(listStack.lastIndex)
            }
            when {
                listStack.isNotEmpty() -> listStack.last().second.children.add(node)
                headingStack.isNotEmpty() -> headingStack.last().children.add(node)
                else -> roots.add(node)
            }
        }

        var index = 0
        while (index < lines.size) {
            val rawLine = lines[index]
            val (indent, trimmedStart) = measureIndent(rawLine)

            if (trimmedStart.isBlank()) {
                lastNoteTarget = null
                index++
                continue
            }

            // 1. Fenced code block (``` or ~~~)
            val fenceOpening = matchFenceOpening(trimmedStart)
            if (fenceOpening != null) {
                val (fenceChar, fenceLen) = fenceOpening
                val blockLines = mutableListOf(stripIndentColumns(rawLine, indent))
                index++
                while (index < lines.size) {
                    val bodyRaw = lines[index]
                    val (_, bodyTrimmed) = measureIndent(bodyRaw)
                    blockLines.add(stripIndentColumns(bodyRaw, indent))
                    index++
                    if (isFenceClosing(bodyTrimmed, fenceChar, fenceLen)) {
                        break
                    }
                }
                val node = MutableNode(
                    id = idGenerator(),
                    rawBlock = blockLines.joinToString("\n"),
                )
                attachByIndent(indent, node)
                lastNoteTarget = null
                continue
            }

            // 2. Display math block ($$...$$)
            if (trimmedStart.startsWith("$$")) {
                val blockLines = mutableListOf(stripIndentColumns(rawLine, indent))
                val trimmedEnd = trimmedStart.trimEnd()
                index++
                if (!(trimmedEnd.length >= 4 && trimmedEnd.endsWith("$$"))) {
                    while (index < lines.size) {
                        val bodyRaw = lines[index]
                        val (_, bodyTrimmed) = measureIndent(bodyRaw)
                        blockLines.add(stripIndentColumns(bodyRaw, indent))
                        index++
                        if (bodyTrimmed.trimEnd().endsWith("$$")) {
                            break
                        }
                    }
                }
                val node = MutableNode(
                    id = idGenerator(),
                    rawBlock = blockLines.joinToString("\n"),
                )
                attachByIndent(indent, node)
                lastNoteTarget = null
                continue
            }

            // 3. Indented blockquote note directly following a node
            if (trimmedStart.startsWith(">")) {
                val target = lastNoteTarget
                if (target != null && indent > target.first) {
                    val afterGt = trimmedStart.drop(1)
                    val noteLine = if (afterGt.startsWith(" ")) afterGt.drop(1) else afterGt
                    target.second.noteLines.add(noteLine)
                    index++
                    continue
                }
                val node = MutableNode(
                    id = idGenerator(),
                    text = trimmedStart.trimEnd(),
                )
                attachByIndent(indent, node)
                lastNoteTarget = null
                index++
                continue
            }

            // 4. Top-level ATX headings (# / ## / ###)
            val headingMatch = headingRegex.matchEntire(trimmedStart)
            if (headingMatch != null && (listStack.isEmpty() || indent <= listStack.last().first)) {
                val level = headingMatch.groupValues[1].length
                val headingText = headingMatch.groupValues[2].trimEnd()
                listStack.clear()
                while (headingStack.isNotEmpty() && headingStack.last().headingLevel >= level) {
                    headingStack.removeAt(headingStack.lastIndex)
                }
                val node = MutableNode(
                    id = idGenerator(),
                    text = headingText,
                    headingLevel = level,
                )
                if (headingStack.isNotEmpty()) {
                    headingStack.last().children.add(node)
                } else {
                    roots.add(node)
                }
                headingStack.add(node)
                lastNoteTarget = indent to node
                index++
                continue
            }

            // 5. List item (- / * / + / 1.)
            val listContent = extractListContent(trimmedStart)
            if (listContent != null) {
                val node = parseListItemNode(idGenerator(), listContent)
                attachByIndent(indent, node)
                listStack.add(indent to node)
                lastNoteTarget = indent to node
                index++
                continue
            }

            // 6. GFM pipe table
            if (isTableStart(lines, index)) {
                val tableLines = mutableListOf(
                    stripIndentColumns(lines[index], indent),
                    stripIndentColumns(lines[index + 1], indent),
                )
                index += 2
                while (index < lines.size) {
                    val nextRaw = lines[index]
                    val (_, nextTrimmed) = measureIndent(nextRaw)
                    if (nextTrimmed.isBlank() ||
                        !nextTrimmed.contains('|') ||
                        startsSpecialBlock(lines, index)
                    ) {
                        break
                    }
                    tableLines.add(stripIndentColumns(nextRaw, indent))
                    index++
                }
                val node = MutableNode(
                    id = idGenerator(),
                    rawBlock = tableLines.joinToString("\n"),
                )
                attachByIndent(indent, node)
                lastNoteTarget = null
                continue
            }

            // 7. Standalone image or attachment line
            val trimmedBoth = trimmedStart.trim()
            if (isStandaloneMediaLine(trimmedBoth)) {
                val node = MutableNode(
                    id = idGenerator(),
                    rawBlock = trimmedBoth,
                )
                attachByIndent(indent, node)
                lastNoteTarget = null
                index++
                continue
            }

            // 8. Plain paragraph (wrap consecutive plain lines into one level-0 node)
            val paragraphParts = mutableListOf(trimmedStart.trim())
            index++
            while (index < lines.size) {
                val (_, nextTrimmed) = measureIndent(lines[index])
                if (nextTrimmed.isBlank() || startsSpecialBlock(lines, index)) {
                    break
                }
                paragraphParts.add(nextTrimmed.trim())
                index++
            }
            val node = MutableNode(
                id = idGenerator(),
                text = paragraphParts.joinToString(" "),
            )
            attachByIndent(indent, node)
            lastNoteTarget = indent to node
        }

        if (roots.isEmpty()) {
            roots.add(MutableNode(id = idGenerator()))
        }
        return OutlineDocument(roots.map { it.toImmutable() })
    }

    /**
     * Serializes [doc] back into canonical 2-space indented Markdown.
     */
    fun serialize(doc: OutlineDocument): String {
        if (doc.roots.isEmpty()) return ""
        if (doc.roots.size == 1 && isSingleEmptyNode(doc.roots.first())) {
            return ""
        }

        val sb = StringBuilder()
        var hasOutput = false
        var lastWasRawBlock = false

        fun appendNormalLine(line: String) {
            if (hasOutput) {
                sb.append(if (lastWasRawBlock) "\n\n" else "\n")
            }
            sb.append(line)
            hasOutput = true
            lastWasRawBlock = false
        }

        fun appendRawBlock(raw: String) {
            val cleaned = raw.trim('\n')
            if (cleaned.isEmpty()) return
            if (hasOutput) {
                sb.append("\n\n")
            }
            sb.append(cleaned)
            hasOutput = true
            lastWasRawBlock = true
        }

        fun visit(node: OutlineNode, depth: Int) {
            val raw = node.rawBlock
            if (raw != null) {
                appendRawBlock(raw)
            } else {
                val indent = "  ".repeat(depth)
                val taskPrefix = when (node.taskState) {
                    OutlineTaskState.None -> ""
                    OutlineTaskState.Unchecked -> "[ ] "
                    OutlineTaskState.Checked -> "[x] "
                }
                val level = node.headingLevel.coerceIn(0, 3)
                val headingPrefix = if (level > 0) "${"#".repeat(level)} " else ""
                appendNormalLine("$indent- $taskPrefix$headingPrefix${node.text}")

                if (node.note.isNotEmpty()) {
                    val noteIndent = "  ".repeat(depth + 1)
                    val normalizedNote = node.note.replace("\r\n", "\n").replace("\r", "\n")
                    for (noteLine in normalizedNote.split("\n")) {
                        if (noteLine.isEmpty()) {
                            appendNormalLine("$noteIndent>")
                        } else {
                            appendNormalLine("$noteIndent> $noteLine")
                        }
                    }
                }
            }

            for (child in node.children) {
                visit(child, depth + 1)
            }
        }

        for (root in doc.roots) {
            visit(root, 0)
        }
        return sb.toString()
    }

    /**
     * Returns a concise localized label describing a preserved [rawBlock].
     */
    fun plainSummary(rawBlock: String): String {
        val trimmed = rawBlock.replace("\r\n", "\n").replace("\r", "\n").trim()
        if (trimmed.isEmpty()) return AppI18n.t("Markdown 块", "Markdown block")
        if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) return AppI18n.t("代码块", "Code block")
        if (trimmed.startsWith("$$")) return AppI18n.t("公式块", "Math block")
        if (isStandaloneMediaLine(trimmed)) return AppI18n.t("图片/附件", "Image / Attachment")
        val lines = trimmed.split("\n")
        if (lines.size >= 2 && lines[0].contains('|') && tableSeparatorRegex.matches(lines[1].trim())) {
            return AppI18n.t("表格", "Table")
        }
        return lines.first().trim().take(40).ifEmpty { AppI18n.t("Markdown 块", "Markdown block") }
    }

    private fun isSingleEmptyNode(node: OutlineNode): Boolean {
        return node.text.isEmpty() &&
            node.note.isEmpty() &&
            node.headingLevel == 0 &&
            node.taskState == OutlineTaskState.None &&
            node.rawBlock == null &&
            node.children.isEmpty()
    }

    private fun measureIndent(line: String): Pair<Int, String> {
        var indent = 0
        var i = 0
        while (i < line.length) {
            when (line[i]) {
                ' ' -> indent += 1
                '\t' -> indent += 4
                else -> break
            }
            i++
        }
        return indent to line.substring(i)
    }

    private fun stripIndentColumns(line: String, maxColumns: Int): String {
        if (maxColumns <= 0) return line
        var remaining = maxColumns
        var i = 0
        while (i < line.length && remaining > 0) {
            when (line[i]) {
                ' ' -> {
                    remaining -= 1
                    i++
                }
                '\t' -> {
                    if (remaining >= 4) {
                        remaining -= 4
                        i++
                    } else {
                        val leftoverSpaces = " ".repeat(4 - remaining)
                        return leftoverSpaces + line.substring(i + 1)
                    }
                }
                else -> break
            }
        }
        return line.substring(i)
    }

    private fun matchFenceOpening(trimmedStart: String): Pair<Char, Int>? {
        val match = fenceRegex.matchEntire(trimmedStart) ?: return null
        val fence = match.groupValues[1]
        val info = match.groupValues[2]
        val fenceChar = fence.first()
        if (fenceChar == '`' && info.contains('`')) return null
        return fenceChar to fence.length
    }

    private fun isFenceClosing(trimmedStart: String, fenceChar: Char, minLength: Int): Boolean {
        val trimmed = trimmedStart.trim()
        if (trimmed.length < minLength) return false
        return trimmed.all { it == fenceChar }
    }

    private fun extractListContent(trimmedStart: String): String? {
        unorderedListRegex.matchEntire(trimmedStart)?.let { return it.groupValues[1] }
        orderedListRegex.matchEntire(trimmedStart)?.let { return it.groupValues[1] }
        return null
    }

    private fun parseListItemNode(id: String, content: String): MutableNode {
        var remaining = content
        var taskState = OutlineTaskState.None
        taskPrefixRegex.matchEntire(remaining)?.let { match ->
            taskState = if (match.groupValues[1] == " ") {
                OutlineTaskState.Unchecked
            } else {
                OutlineTaskState.Checked
            }
            remaining = match.groupValues[2]
        }

        var headingLevel = 0
        headingRegex.matchEntire(remaining)?.let { match ->
            headingLevel = match.groupValues[1].length
            remaining = match.groupValues[2]
        }

        return MutableNode(
            id = id,
            text = remaining.trimEnd(),
            headingLevel = headingLevel,
            taskState = taskState,
        )
    }

    private fun isTableStart(lines: List<String>, index: Int): Boolean {
        if (index + 1 >= lines.size) return false
        val (_, firstTrimmed) = measureIndent(lines[index])
        if (!firstTrimmed.contains('|')) return false
        val (_, secondTrimmed) = measureIndent(lines[index + 1])
        return tableSeparatorRegex.matches(secondTrimmed)
    }

    private fun isStandaloneMediaLine(trimmedLine: String): Boolean {
        return imageLineRegex.matches(trimmedLine) || attachmentLineRegex.matches(trimmedLine)
    }

    private fun startsSpecialBlock(lines: List<String>, index: Int): Boolean {
        val (_, trimmedStart) = measureIndent(lines[index])
        if (matchFenceOpening(trimmedStart) != null) return true
        if (trimmedStart.startsWith("$$")) return true
        if (trimmedStart.startsWith(">")) return true
        if (headingRegex.matches(trimmedStart)) return true
        if (extractListContent(trimmedStart) != null) return true
        if (isTableStart(lines, index)) return true
        if (isStandaloneMediaLine(trimmedStart.trim())) return true
        return false
    }
}
