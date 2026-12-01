package com.nullptr.evernotes.ui.note

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nullptr.evernotes.data.ai.DiffKind
import com.nullptr.evernotes.data.ai.LineDiffRow
import com.nullptr.evernotes.data.ai.computeLineDiff
import com.nullptr.evernotes.i18n.tr
import com.nullptr.evernotes.ui.theme.LocalNoteFontFamily

private sealed class MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock()
    data class CodeBlock(val language: String, val code: String) : MdBlock()
    data class Blockquote(val lines: List<String>) : MdBlock()
    data class TaskItem(val checked: Boolean, val text: String) : MdBlock()
    data class BulletItem(val text: String) : MdBlock()
    data class OrderedItem(val number: String, val text: String) : MdBlock()
    data object Divider : MdBlock()
    data class Paragraph(val text: String) : MdBlock()
}

private val HEADING_REGEX = Regex("""^(#{1,6})\s+(.+?)\s*$""")
private val TASK_REGEX = Regex("""^\s*[-*+]\s+\[([ xX])]\s*(.*)$""")
private val BULLET_REGEX = Regex("""^\s*[-*+]\s+(.+)$""")
private val ORDERED_REGEX = Regex("""^\s*(\d+\.)\s+(.+)$""")
private val DIVIDER_REGEX = Regex("""^\s*(?:---+|\*\*\*+|___+)\s*$""")
private val FENCE_START_REGEX = Regex("""^\s*```(.*)$""")

@Composable
fun AiMarkdownPreview(
    markdown: String,
    modifier: Modifier = Modifier,
) {
    val noteFamily = LocalNoteFontFamily.current
    val blocks = remember(markdown) { parseMarkdownBlocks(markdown) }
    val codeBg = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.65f)
    val primaryColor = MaterialTheme.colorScheme.primary
    val quoteBarColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
    val mutedColor = MaterialTheme.colorScheme.onSurfaceVariant

    SelectionContainer(modifier = modifier) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            for (block in blocks) {
                when (block) {
                    is MdBlock.Heading -> {
                        val size = when (block.level) {
                            1 -> 20.sp
                            2 -> 18.sp
                            3 -> 16.sp
                            else -> 15.sp
                        }
                        Text(
                            text = formatInlineMarkdown(block.text, primaryColor, codeBg),
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontSize = size,
                                fontWeight = FontWeight.Bold,
                                fontFamily = noteFamily,
                                lineHeight = size * 1.35f,
                            ),
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }

                    is MdBlock.CodeBlock -> {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = codeBg,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.padding(12.dp)) {
                                if (block.language.isNotBlank()) {
                                    Text(
                                        text = block.language,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = mutedColor,
                                        modifier = Modifier.padding(bottom = 6.dp),
                                    )
                                }
                                Text(
                                    text = block.code,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.5.sp,
                                    lineHeight = 18.sp,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                )
                            }
                        }
                    }

                    is MdBlock.Blockquote -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(IntrinsicSize.Min),
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .fillMaxHeight()
                                    .background(quoteBarColor, RoundedCornerShape(2.dp)),
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                for (line in block.lines) {
                                    Text(
                                        text = formatInlineMarkdown(line, primaryColor, codeBg),
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontFamily = noteFamily,
                                            color = mutedColor,
                                            lineHeight = 22.sp,
                                        ),
                                    )
                                }
                            }
                        }
                    }

                    is MdBlock.TaskItem -> {
                        Row(
                            verticalAlignment = Alignment.Top,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(
                                imageVector = if (block.checked) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                                contentDescription = null,
                                tint = if (block.checked) primaryColor else mutedColor,
                                modifier = Modifier
                                    .padding(top = 3.dp)
                                    .size(18.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = formatInlineMarkdown(block.text, primaryColor, codeBg),
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontFamily = noteFamily,
                                    lineHeight = 22.sp,
                                    textDecoration = if (block.checked) TextDecoration.LineThrough else TextDecoration.None,
                                    color = if (block.checked) mutedColor else MaterialTheme.colorScheme.onSurface,
                                ),
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    is MdBlock.BulletItem -> {
                        Row(
                            verticalAlignment = Alignment.Top,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = "•",
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    color = primaryColor,
                                ),
                                modifier = Modifier.padding(start = 4.dp, end = 8.dp),
                            )
                            Text(
                                text = formatInlineMarkdown(block.text, primaryColor, codeBg),
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontFamily = noteFamily,
                                    lineHeight = 22.sp,
                                ),
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    is MdBlock.OrderedItem -> {
                        Row(
                            verticalAlignment = Alignment.Top,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = block.number,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontWeight = FontWeight.SemiBold,
                                    color = primaryColor,
                                ),
                                modifier = Modifier.padding(end = 8.dp),
                            )
                            Text(
                                text = formatInlineMarkdown(block.text, primaryColor, codeBg),
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontFamily = noteFamily,
                                    lineHeight = 22.sp,
                                ),
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    is MdBlock.Divider -> {
                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    }

                    is MdBlock.Paragraph -> {
                        Text(
                            text = formatInlineMarkdown(block.text, primaryColor, codeBg),
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontFamily = noteFamily,
                                lineHeight = 23.sp,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

private sealed class DiffChunk {
    data class Row(val row: LineDiffRow) : DiffChunk()
    data class Collapsed(val id: Int, val rows: List<LineDiffRow>) : DiffChunk()
}

@Composable
fun AiDiffPreview(
    original: String,
    revised: String,
    modifier: Modifier = Modifier,
) {
    val isDark = com.nullptr.evernotes.ui.theme.LocalDarkTheme.current
    val diff = remember(original, revised) { computeLineDiff(original, revised) }
    val chunks = remember(diff) { buildDiffChunks(diff.rows) }
    val expandedChunks = remember(original, revised) { mutableStateMapOf<Int, Boolean>() }

    val addedBg = Color(0xFF16A34A).copy(alpha = if (isDark) 0.22f else 0.12f)
    val addedText = if (isDark) Color(0xFF86EFAC) else Color(0xFF15803D)
    val removedBg = Color(0xFFDC2626).copy(alpha = if (isDark) 0.22f else 0.12f)
    val removedText = if (isDark) Color(0xFFFCA5A5) else Color(0xFFB91C1C)

    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (diff.addedCount == 0 && diff.removedCount == 0) {
                DiffCountPill(
                    text = tr("内容无行级差异", "No line-level differences"),
                    bg = MaterialTheme.colorScheme.surfaceContainerHighest,
                    fg = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                if (diff.addedCount > 0) {
                    DiffCountPill(
                        text = tr("+${diff.addedCount} 行新增", "+${diff.addedCount} added"),
                        bg = addedBg,
                        fg = addedText,
                    )
                }
                if (diff.removedCount > 0) {
                    DiffCountPill(
                        text = tr("-${diff.removedCount} 行删除", "-${diff.removedCount} removed"),
                        bg = removedBg,
                        fg = removedText,
                    )
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLowest,
            tonalElevation = 1.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            SelectionContainer {
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    for (chunk in chunks) {
                        when (chunk) {
                            is DiffChunk.Row -> DiffLineItem(
                                row = chunk.row,
                                addedBg = addedBg,
                                addedText = addedText,
                                removedBg = removedBg,
                                removedText = removedText,
                            )
                            is DiffChunk.Collapsed -> {
                                val expanded = expandedChunks[chunk.id] == true
                                if (expanded) {
                                    for (row in chunk.rows) {
                                        DiffLineItem(
                                            row = row,
                                            addedBg = addedBg,
                                            addedText = addedText,
                                            removedBg = removedBg,
                                            removedText = removedText,
                                        )
                                    }
                                } else {
                                    Text(
                                        text = tr(
                                            "⋯ 展开未修改的 ${chunk.rows.size} 行 ⋯",
                                            "⋯ Show ${chunk.rows.size} unchanged lines ⋯",
                                        ),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { expandedChunks[chunk.id] = true }
                                            .padding(horizontal = 12.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiffCountPill(text: String, bg: Color, fg: Color) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = bg,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun DiffLineItem(
    row: LineDiffRow,
    addedBg: Color,
    addedText: Color,
    removedBg: Color,
    removedText: Color,
) {
    val bg = when (row.kind) {
        DiffKind.Added -> addedBg
        DiffKind.Removed -> removedBg
        DiffKind.Same -> Color.Transparent
    }
    val marker = when (row.kind) {
        DiffKind.Added -> "+"
        DiffKind.Removed -> "-"
        DiffKind.Same -> " "
    }
    val markerColor = when (row.kind) {
        DiffKind.Added -> addedText
        DiffKind.Removed -> removedText
        DiffKind.Same -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
    }
    val lineNum = (row.newLine ?: row.oldLine)?.toString() ?: ""

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        Text(
            text = lineNum.padStart(3),
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
            modifier = Modifier.width(28.dp),
        )
        Text(
            text = marker,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            color = markerColor,
            modifier = Modifier.width(14.dp),
        )
        Text(
            text = row.text,
            style = MaterialTheme.typography.bodySmall.copy(
                fontFamily = LocalNoteFontFamily.current,
                lineHeight = 19.sp,
                color = when (row.kind) {
                    DiffKind.Removed -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f)
                    else -> MaterialTheme.colorScheme.onSurface
                },
            ),
            modifier = Modifier.weight(1f),
        )
    }
}

private fun buildDiffChunks(rows: List<LineDiffRow>): List<DiffChunk> {
    if (rows.size <= 14 || rows.all { it.kind == DiffKind.Same }) {
        return rows.map { DiffChunk.Row(it) }
    }
    val out = mutableListOf<DiffChunk>()
    var i = 0
    var chunkId = 0
    while (i < rows.size) {
        if (rows[i].kind != DiffKind.Same) {
            out += DiffChunk.Row(rows[i])
            i++
            continue
        }
        val start = i
        while (i < rows.size && rows[i].kind == DiffKind.Same) i++
        val count = i - start
        if (count > 8) {
            out += DiffChunk.Row(rows[start])
            out += DiffChunk.Row(rows[start + 1])
            out += DiffChunk.Collapsed(chunkId++, rows.subList(start + 2, i - 2))
            out += DiffChunk.Row(rows[i - 2])
            out += DiffChunk.Row(rows[i - 1])
        } else {
            for (k in start until i) out += DiffChunk.Row(rows[k])
        }
    }
    return out
}

private fun parseMarkdownBlocks(markdown: String): List<MdBlock> {
    val lines = markdown.replace("\r\n", "\n").replace("\r", "\n").lines()
    val blocks = mutableListOf<MdBlock>()
    var i = 0

    while (i < lines.size) {
        val line = lines[i]
        if (line.isBlank()) {
            i++
            continue
        }

        val fenceMatch = FENCE_START_REGEX.matchEntire(line)
        if (fenceMatch != null) {
            val lang = fenceMatch.groupValues[1].trim()
            val codeLines = mutableListOf<String>()
            i++
            while (i < lines.size && !lines[i].trimStart().startsWith("```")) {
                codeLines += lines[i]
                i++
            }
            if (i < lines.size) i++
            blocks += MdBlock.CodeBlock(lang, codeLines.joinToString("\n"))
            continue
        }

        val headingMatch = HEADING_REGEX.matchEntire(line)
        if (headingMatch != null) {
            blocks += MdBlock.Heading(headingMatch.groupValues[1].length, headingMatch.groupValues[2])
            i++
            continue
        }

        if (DIVIDER_REGEX.matches(line)) {
            blocks += MdBlock.Divider
            i++
            continue
        }

        if (line.trimStart().startsWith(">")) {
            val quoteLines = mutableListOf<String>()
            while (i < lines.size && lines[i].trimStart().startsWith(">")) {
                quoteLines += lines[i].trimStart().removePrefix(">").trimStart()
                i++
            }
            blocks += MdBlock.Blockquote(quoteLines)
            continue
        }

        val taskMatch = TASK_REGEX.matchEntire(line)
        if (taskMatch != null) {
            val checked = taskMatch.groupValues[1].equals("x", ignoreCase = true)
            blocks += MdBlock.TaskItem(checked, taskMatch.groupValues[2])
            i++
            continue
        }

        val bulletMatch = BULLET_REGEX.matchEntire(line)
        if (bulletMatch != null) {
            blocks += MdBlock.BulletItem(bulletMatch.groupValues[1])
            i++
            continue
        }

        val orderedMatch = ORDERED_REGEX.matchEntire(line)
        if (orderedMatch != null) {
            blocks += MdBlock.OrderedItem(orderedMatch.groupValues[1], orderedMatch.groupValues[2])
            i++
            continue
        }

        val paraLines = mutableListOf<String>()
        while (i < lines.size) {
            val next = lines[i]
            if (next.isBlank() ||
                FENCE_START_REGEX.matches(next) ||
                HEADING_REGEX.matches(next) ||
                DIVIDER_REGEX.matches(next) ||
                next.trimStart().startsWith(">") ||
                TASK_REGEX.matches(next) ||
                BULLET_REGEX.matches(next) ||
                ORDERED_REGEX.matches(next)
            ) {
                break
            }
            paraLines += next
            i++
        }
        if (paraLines.isNotEmpty()) {
            blocks += MdBlock.Paragraph(paraLines.joinToString("\n"))
        } else {
            i++
        }
    }

    return blocks
}

private fun formatInlineMarkdown(
    text: String,
    linkColor: Color,
    codeBg: Color,
): AnnotatedString = buildAnnotatedString {
    var i = 0
    val len = text.length
    while (i < len) {
        if (text[i] == '`') {
            val end = text.indexOf('`', i + 1)
            if (end > i + 1) {
                pushStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg, fontSize = 13.sp))
                append(text.substring(i + 1, end))
                pop()
                i = end + 1
                continue
            }
        }
        if ((text.startsWith("**", i) || text.startsWith("__", i)) && i + 2 < len) {
            val marker = text.substring(i, i + 2)
            val end = text.indexOf(marker, i + 2)
            if (end > i + 2) {
                pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                append(text.substring(i + 2, end))
                pop()
                i = end + 2
                continue
            }
        }
        if (text.startsWith("~~", i) && i + 2 < len) {
            val end = text.indexOf("~~", i + 2)
            if (end > i + 2) {
                pushStyle(SpanStyle(textDecoration = TextDecoration.LineThrough))
                append(text.substring(i + 2, end))
                pop()
                i = end + 2
                continue
            }
        }
        if (text[i] == '*' && i + 1 < len && text[i + 1] != ' ') {
            val end = text.indexOf('*', i + 1)
            if (end > i + 1 && !text.startsWith("**", end)) {
                pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                append(text.substring(i + 1, end))
                pop()
                i = end + 1
                continue
            }
        }
        if (text[i] == '[') {
            val closeBracket = text.indexOf(']', i + 1)
            if (closeBracket > i + 1 && closeBracket + 1 < len && text[closeBracket + 1] == '(') {
                val closeParen = text.indexOf(')', closeBracket + 2)
                if (closeParen > closeBracket + 2) {
                    val label = text.substring(i + 1, closeBracket)
                    pushStyle(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))
                    append(label)
                    pop()
                    i = closeParen + 1
                    continue
                }
            }
        }
        append(text[i])
        i++
    }
}
