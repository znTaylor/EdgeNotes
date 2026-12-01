package com.nullptr.evernotes.editor

import com.nullptr.evernotes.i18n.AppI18n

/**
 * Decides whether to load the editor from TipTap JSON or from Markdown.
 * Port of apps/ios/EdgeEver/Editor/TipTapContentSource.swift so both clients
 * render the same note the same way.
 */
object EditorContentSource {
    enum class Mode(val wire: String) { Viewer("viewer"), Editor("editor") }

    data class Decision(val useJson: Boolean, val payload: String)

    private const val EMPTY_STUB = """{"type":"doc","content":[{"type":"paragraph"}]}"""
    private val DIAGRAM = "<!-- edgeever-diagram-v1:"
    private val TABLE = "<!-- edgeever-table-v1:"
    private val POSTER = "<!-- edgeever-poster-v1:"
    private val INFOGRAPHIC = "<!-- edgeever-infographic-v1:"

    /** Notes whose source is a structured document the rich text editor must not rewrite. */
    fun blocksRichTextEdit(markdown: String): String? = when {
        markdown.contains(POSTER) -> AppI18n.t("海报", "Posters")
        markdown.contains(INFOGRAPHIC) -> AppI18n.t("信息图", "Infographics")
        markdown.contains(TABLE) -> AppI18n.t("多维表格", "Databases")
        markdown.contains(DIAGRAM) -> AppI18n.t("可视化图表", "Visual diagrams")
        else -> null
    }

    fun resolve(mode: Mode, documentJson: String, markdown: String): Decision {
        val json = documentJson.trim()
        val mdTrim = markdown.trim()
        val jsonUsable = json.isNotEmpty() && json != EMPTY_STUB

        if (mode == Mode.Viewer) {
            if (markdown.contains(DIAGRAM)) return Decision(false, markdown)
            if (markdown.contains(TABLE)) return Decision(false, stripMarker(markdown, "edgeever-table-v1"))
            if (markdown.contains(POSTER)) return Decision(false, stripMarker(markdown, "edgeever-poster-v1"))
            if (markdown.contains(INFOGRAPHIC)) return Decision(false, stripMarker(markdown, "edgeever-infographic-v1"))
            if (jsonUsable) {
                if (jsonHasImageWidth(json)) return Decision(true, documentJson)
                if (mdTrim.isNotEmpty() && markdownIsStructurallyRicher(markdown, json)) return Decision(false, markdown)
                return Decision(true, documentJson)
            }
            if (mdTrim.isNotEmpty()) return Decision(false, markdown)
        }

        if (mode == Mode.Editor && mdTrim.isNotEmpty() && markdownIsStructurallyRicher(markdown, json)) {
            return Decision(false, markdown)
        }
        return if (jsonUsable) Decision(true, documentJson) else Decision(false, markdown)
    }

    private fun stripMarker(markdown: String, name: String) =
        markdown.replace(Regex("<!--\\s*$name:[\\s\\S]*?-->"), "").trim()

    private fun jsonHasImageWidth(json: String) = Regex("\"width\"\\s*:\\s*\\d+").containsMatchIn(json)

    private fun jsonHasType(json: String, type: String) =
        json.contains("\"type\":\"$type\"") || json.contains("\"type\": \"$type\"")

    fun markdownIsStructurallyRicher(markdown: String, json: String): Boolean {
        val mdMath = Regex("(?s)(?<!\\\\)\\$\\$.*?(?<!\\\\)\\$\\$|(?<!\\\\)\\$(?!\\$|\\d)[^\\n$]+?(?<!\\\\)\\$").containsMatchIn(markdown)
        if (mdMath && !jsonHasType(json, "inlineMath") && !jsonHasType(json, "blockMath")) return true
        val mdTasks = Regex("(?m)^\\s*[-*+]\\s+\\[[ xX]]\\s*").containsMatchIn(markdown)
        if (mdTasks && !jsonHasType(json, "taskList")) return true
        val md = structureScore(markdown)
        return md >= 2 && md > jsonStructureScore(json)
    }

    private fun structureScore(markdown: String): Int {
        var score = 0
        if (markdown.contains("```")) score += 3
        if (Regex("(?m)^#{1,6}\\s+\\S").containsMatchIn(markdown)) score += 3
        if (markdown.contains("|") && markdown.contains("\n")) score += 2
        if (Regex("(?m)^(\\s*[-*+]|\\s*\\d+\\.)\\s+\\S").containsMatchIn(markdown)) score += 2
        if (Regex("(?m)^>\\s+\\S").containsMatchIn(markdown)) score += 1
        if (markdown.contains("**") || markdown.contains("__")) score += 1
        if (markdown.contains("![")) score += 1
        if (markdown.contains("$$")) score += 3
        return score
    }

    private fun jsonStructureScore(json: String): Int {
        if (json.isEmpty()) return 0
        var score = 0
        if (json.contains("\"heading\"")) score += 3
        if (json.contains("\"table\"") || json.contains("\"tableRow\"")) score += 2
        if (json.contains("\"codeBlock\"")) score += 3
        if (json.contains("\"bulletList\"") || json.contains("\"orderedList\"") || json.contains("\"taskList\"")) score += 2
        if (json.contains("\"blockquote\"")) score += 1
        if (json.contains("\"bold\"") || json.contains("\"italic\"")) score += 1
        if (jsonHasType(json, "image")) score += 1
        if (json.contains("\"inlineMath\"") || json.contains("\"blockMath\"")) score += 3
        return score
    }
}
