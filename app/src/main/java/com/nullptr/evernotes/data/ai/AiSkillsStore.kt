package com.nullptr.evernotes.data.ai

import android.content.Context
import com.nullptr.evernotes.data.api.EdgeJson
import com.nullptr.evernotes.i18n.AppI18n
import com.nullptr.evernotes.i18n.ResolvedLanguage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import java.io.File
import java.util.UUID

@Serializable
data class AiSkill(
    val id: String,
    val slug: String,
    val name: String,
    val description: String = "",
    val instructions: String,
    val builtIn: Boolean = false,
    val enabled: Boolean = true,
    val target: String = TARGET_BOTH,
    val defaultPrompt: String = "",
    val updatedAt: Long = 0L,
) {
    fun supportsCompanion(): Boolean = target == TARGET_BOTH || target == TARGET_COMPANION
    fun supportsNoteAi(): Boolean = target == TARGET_BOTH || target == TARGET_NOTE

    companion object {
        const val TARGET_BOTH = "both"
        const val TARGET_COMPANION = "companion"
        const val TARGET_NOTE = "note"

        fun normalizeTarget(raw: String?): String = when (raw?.trim()?.lowercase()) {
            TARGET_COMPANION -> TARGET_COMPANION
            TARGET_NOTE -> TARGET_NOTE
            else -> TARGET_BOTH
        }
    }
}

@Serializable
private data class AiSkillsSnapshot(
    val version: Int = 1,
    val skills: List<AiSkill> = emptyList(),
)

object AiSkillMarkdownCodec {
    data class ParsedSkillMarkdown(
        val name: String,
        val slug: String,
        val description: String,
        val instructions: String,
        val target: String,
        val defaultPrompt: String,
    )

    fun normalizeSlug(raw: String, fallbackPrefix: String = "skill"): String {
        val cleaned = raw.trim().lowercase()
            .replace(Regex("[^a-z0-9-]+"), "-")
            .replace(Regex("-{2,}"), "-")
            .trim('-')
            .take(32)
            .trimEnd('-')
        if (cleaned.isNotEmpty()) return cleaned
        val hash = (raw.hashCode() and 0xFFFF).toString(16).padStart(4, '0')
        val prefix = fallbackPrefix.lowercase().replace(Regex("[^a-z0-9]"), "").ifEmpty { "skill" }
        return "$prefix-$hash".take(32)
    }

    fun parseSkillMarkdown(raw: String): ParsedSkillMarkdown {
        val normalized = raw.removePrefix("\uFEFF")
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .trim()
        require(normalized.isNotEmpty()) { AppI18n.t("SKILL.md 内容不能为空", "SKILL.md content cannot be empty") }

        var parsedName = ""
        var parsedSlug = ""
        var parsedDesc = ""
        var parsedTarget = AiSkill.TARGET_BOTH
        var parsedDefaultPrompt = ""
        var body = normalized

        if (normalized.startsWith("---\n") || normalized == "---") {
            val endMarker = normalized.indexOf("\n---", startIndex = 3)
            if (endMarker > 0) {
                val fmBlock = normalized.substring(4, endMarker)
                val afterEnd = endMarker + 4
                body = if (afterEnd < normalized.length) {
                    normalized.substring(afterEnd).trimStart('\n').trim()
                } else {
                    ""
                }
                for (line in fmBlock.lineSequence()) {
                    val colon = line.indexOf(':')
                    if (colon <= 0) continue
                    val key = line.substring(0, colon).trim().lowercase()
                    val value = unquoteYaml(line.substring(colon + 1))
                    when (key) {
                        "name", "title" -> parsedName = value
                        "slug", "command" -> parsedSlug = value.removePrefix("/")
                        "description", "desc" -> parsedDesc = value
                        "target", "scope" -> parsedTarget = AiSkill.normalizeTarget(value)
                        "defaultprompt", "default_prompt", "default-prompt" -> parsedDefaultPrompt = value
                    }
                }
            }
        } else {
            val lines = normalized.lines()
            val firstNonBlank = lines.indexOfFirst { it.isNotBlank() }
            if (firstNonBlank >= 0) {
                val heading = lines[firstNonBlank].trim()
                if (heading.startsWith("# ") && !heading.startsWith("##")) {
                    val title = heading.removePrefix("# ").trim()
                    val remaining = lines.drop(firstNonBlank + 1).joinToString("\n").trim()
                    if (title.isNotEmpty() && remaining.isNotEmpty()) {
                        parsedName = title
                        body = remaining
                    }
                }
            }
        }

        val instructions = body.trim()
        require(instructions.isNotEmpty()) { AppI18n.t("技能指令正文不能为空", "Skill instructions cannot be empty") }

        val finalName = parsedName.ifBlank { parsedSlug }.ifBlank { AppI18n.t("未命名技能", "Untitled Skill") }.take(60)
        val finalSlug = normalizeSlug(parsedSlug.ifBlank { finalName })
        return ParsedSkillMarkdown(
            name = finalName,
            slug = finalSlug,
            description = parsedDesc.take(180),
            instructions = instructions,
            target = parsedTarget,
            defaultPrompt = parsedDefaultPrompt.take(400),
        )
    }

    fun formatSkillMarkdown(skill: AiSkill): String = buildString {
        appendLine("---")
        appendLine("name: ${quoteYaml(skill.name)}")
        appendLine("slug: ${skill.slug}")
        if (skill.description.isNotBlank()) {
            appendLine("description: ${quoteYaml(skill.description)}")
        }
        appendLine("target: ${skill.target}")
        if (skill.defaultPrompt.isNotBlank()) {
            appendLine("defaultPrompt: ${quoteYaml(skill.defaultPrompt)}")
        }
        appendLine("---")
        appendLine()
        append(skill.instructions.trim())
    }

    private fun unquoteYaml(raw: String): String {
        val t = raw.trim()
        if (t.length >= 2) {
            if (t.startsWith('"') && t.endsWith('"')) {
                return t.substring(1, t.length - 1)
                    .replace("\\\"", "\"")
                    .replace("\\\\", "\\")
            }
            if (t.startsWith('\'') && t.endsWith('\'')) {
                return t.substring(1, t.length - 1).replace("''", "'")
            }
        }
        return t
    }

    private fun quoteYaml(raw: String): String {
        val singleLine = raw.trim().replace("\r\n", " ").replace('\n', ' ')
        return "\"" + singleLine.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
    }
}

object AiSkillEngine {
    data class SlashSkillMatch(
        val skill: AiSkill,
        val remainingMessage: String,
    )

    fun matchSlashCommand(input: String, skills: List<AiSkill>): SlashSkillMatch? {
        val trimmed = input.trim()
        if (!trimmed.startsWith("/")) return null
        val tokenEnd = trimmed.indexOfFirst { it.isWhitespace() }.let { if (it < 0) trimmed.length else it }
        val slugPart = trimmed.substring(1, tokenEnd).lowercase()
        if (slugPart.isEmpty()) return null
        val skill = skills.firstOrNull { it.enabled && it.slug.equals(slugPart, ignoreCase = true) } ?: return null
        val remaining = trimmed.substring(tokenEnd).trim()
        return SlashSkillMatch(skill = skill, remainingMessage = remaining)
    }

    fun filterSlashSuggestions(input: String, skills: List<AiSkill>): List<AiSkill> {
        if (!input.startsWith("/") || input.any { it.isWhitespace() }) return emptyList()
        val query = input.removePrefix("/").trim().lowercase()
        val enabled = skills.filter { it.enabled }
        if (query.isEmpty()) return enabled
        return enabled.filter {
            it.slug.lowercase().contains(query) ||
                it.name.lowercase().contains(query) ||
                it.description.lowercase().contains(query)
        }
    }

    fun composeCompanionInstructions(
        baseInstructions: String,
        skills: List<AiSkill>,
        maxSkillChars: Int = 12_000,
    ): String {
        val valid = skills.distinctBy { it.id }.filter { it.enabled && it.instructions.isNotBlank() }
        if (valid.isEmpty()) return baseInstructions

        val sb = StringBuilder(baseInstructions.trimEnd())
        sb.append("\n\n<active_skills>\n")
        sb.append("Follow the user-activated skill workflows below when handling this turn, while strictly respecting workspace tool permissions, read/write restrictions, and citing notes using [Title](#memo=memo_id).\n")
        var remaining = maxSkillChars.coerceAtLeast(256)
        for (skill in valid) {
            if (remaining <= 0) break
            val body = skill.instructions.trim().let {
                if (it.length <= remaining) it else it.take(remaining).trimEnd() + "…"
            }
            sb.append("<skill name=\"").append(escapeAttr(skill.name))
                .append("\" slug=\"").append(escapeAttr(skill.slug)).append("\">\n")
            sb.append(body).append("\n</skill>\n")
            remaining -= body.length
        }
        sb.append("</active_skills>")
        return sb.toString()
    }

    fun composeNoteAiSystem(
        baseSystem: String,
        skill: AiSkill?,
        maxSkillChars: Int = 8_000,
    ): String {
        if (skill == null || !skill.enabled || skill.instructions.isBlank()) return baseSystem
        val body = skill.instructions.trim().let {
            if (it.length <= maxSkillChars) it else it.take(maxSkillChars).trimEnd() + "…"
        }
        return buildString {
            append(baseSystem.trimEnd())
            append("\n\n<active_skill name=\"").append(escapeAttr(skill.name))
                .append("\" slug=\"").append(escapeAttr(skill.slug)).append("\">\n")
            append("Apply the workflow and output style defined by this skill to the note content while strictly preserving any output wrapper tags specified above.\n")
            append(body)
            append("\n</active_skill>")
        }
    }

    private fun escapeAttr(value: String): String = value
        .replace("&", "&amp;")
        .replace("\"", "&quot;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
}

val BUILT_IN_AI_SKILLS: List<AiSkill> = listOf(
    AiSkill(
        id = "builtin:weekly-review",
        slug = "weekly-review",
        name = "周报与复盘教练",
        description = "汇总近期笔记进展，生成结构化周报与下周行动计划",
        target = AiSkill.TARGET_BOTH,
        builtIn = true,
        defaultPrompt = "帮我汇总近一周的笔记进展，生成一份结构化周报与下周计划",
        instructions = """
            当执行周报与复盘任务时，请遵循以下结构与工作流：
            1. 若工作区工具可用且用户未指定单篇正文，先检索近 7 天创建或更新的笔记（list_memos / search_memos），阅读关键记录。
            2. 按以下结构输出中文 Markdown：
               - **本周核心成果**：提炼 3–5 项关键产出，尽量给出可验证结果与对应笔记链接。
               - **关键进展分模块**：按项目/主题归类要点，去除流水账。
               - **阻塞与复盘反思**：提炼卡点、原因及下周改进动作。
               - **下周优先级计划**：按 P0/P1 列出可执行任务（Checklist 格式）。
            3. 仅基于用户提供或工具读取到的真实内容，不要编造进度或数据。
        """.trimIndent(),
    ),
    AiSkill(
        id = "builtin:meeting-minutes",
        slug = "meeting-minutes",
        name = "会议纪要整理",
        description = "提炼会议核心结论、分工 Action Items（含负责人/截止时间）与风险",
        target = AiSkill.TARGET_BOTH,
        builtIn = true,
        defaultPrompt = "请按会议纪要规范整理当前内容，提炼结论、待办行动项与风险",
        instructions = """
            将杂乱的会议记录、口述转写或语音笔记重构为专业会议纪要：
            1. 保留准确的人名、日期、数字和决策前提，不可臆测缺失信息（若缺失用「待确认」标注）。
            2. 输出结构：
               - **一句话结论**：本次会议最核心结果。
               - **已达成共识 / 决策**（有序列表）。
               - **关键讨论要点**（按议题小标题分组）。
               - **行动项（Action Items）**：每条尽量包含 `[ ] 任务描述 · @负责人 · 截止时间`。
               - **待跟进问题与风险**。
        """.trimIndent(),
    ),
    AiSkill(
        id = "builtin:knowledge-cards",
        slug = "knowledge-cards",
        name = "费曼与闪卡学习",
        description = "用直白类比讲解难点，并生成可自测的问答闪卡",
        target = AiSkill.TARGET_BOTH,
        builtIn = true,
        defaultPrompt = "请用费曼学习法讲解当前笔记核心概念，并生成 5–8 张复习问答闪卡",
        instructions = """
            用费曼学习法帮助用户真正掌握并记忆笔记里的知识：
            1. **通俗拆解**：用日常类比解释抽象或专业概念，指出最容易混淆的误区。
            2. **核心知识框架**：3–6 个关键概念及它们之间的因果/依赖关系。
            3. **主动回忆闪卡**：产出 5–8 组高质量 Q&A 闪卡（使用 Markdown 加粗「Q：...」与折叠或紧凑「A：...」）。
        """.trimIndent(),
    ),
    AiSkill(
        id = "builtin:workspace-organizer",
        slug = "workspace-organizer",
        name = "笔记库整理顾问",
        description = "跨笔记盘点分类、建议标签与合并重复/零散记录",
        target = AiSkill.TARGET_COMPANION,
        builtIn = true,
        defaultPrompt = "帮我盘点最近未分类和缺少标签的笔记，给出归类与标签整理方案",
        instructions = """
            担任个人知识库架构师，利用 EdgeEver 工具帮用户整理工作区：
            1. 先调用 list_notebooks、list_tags 和 list_memos 了解现有分类结构、inbox（等待分类）积压及无标签笔记。
            2. 优先复用现有笔记本和已有标签体系，避免碎片化新建过多标签。
            3. 若「允许整理」已开启且用户明确要求整理，可以直接执行移动/加标签操作并给出改动清单；若用户先询问建议或仅读模式，给出清晰、可直接确认的整理清单与理由，并在引用笔记时附上 [标题](#memo=...) 链接。
        """.trimIndent(),
    ),
    AiSkill(
        id = "builtin:visual-thinking",
        slug = "visual-thinking",
        name = "思维导图与可视化",
        description = "将复杂主题拆解并直接生成可编辑思维导图、流程图或对比表格笔记",
        target = AiSkill.TARGET_COMPANION,
        builtIn = true,
        defaultPrompt = "请把当前主题拆解为清晰层级，并直接调用工具生成可编辑的思维导图或结构化表格笔记",
        instructions = """
            将文字、想法或笔记主题转化为 EdgeEver 可编辑可视化笔记：
            1. 层级知识、脑暴归类 -> 优先调用 create_diagram_memo（mindmap / flowchart）。
            2. 多维度对比、追踪清单、结构化参数 -> 调用 create_table_memo。
            3. 信息概览卡片 -> 调用 create_infographic_memo。
            4. 节点标题简洁精炼，保证每层分支逻辑互斥且清晰，创建成功后返回可点击的 [标题](#memo=...) 链接。
        """.trimIndent(),
    ),
    AiSkill(
        id = "builtin:deep-editor",
        slug = "deep-editor",
        name = "深度润色与结构重构",
        description = "梳理长文逻辑层级、消冗提纯，保持作者原意与关键细节不失真",
        target = AiSkill.TARGET_BOTH,
        builtIn = true,
        defaultPrompt = "请优化当前笔记的逻辑结构、标题层级和表达精炼度，保留原始事实与语气",
        instructions = """
            对文本进行资深编辑级别的深度梳理与润色：
            1. 检查段落逻辑顺序，必要时补充清晰的二级/三级标题与列表排版。
            2. 删除重复废话和空洞修饰，改用主动语态与精准动词。
            3. 严格保留原有事实、数值、专有名词、链接和代码块，不要擅自删改核心观点或编造案例。
        """.trimIndent(),
    ),
)

private data class BuiltInSkillTranslation(
    val name: String,
    val description: String,
    val defaultPrompt: String,
    val instructions: String,
)

private val EN_BUILT_IN_SKILL_TRANSLATIONS: Map<String, BuiltInSkillTranslation> = mapOf(
    "builtin:weekly-review" to BuiltInSkillTranslation(
        name = "Weekly Report & Review Coach",
        description = "Summarize recent notes into a structured weekly report and next-week action plan",
        defaultPrompt = "Summarize my notes from the past week into a structured weekly report and next-week plan",
        instructions = """
            Follow this structure and workflow when preparing a weekly report and retrospective:
            1. If workspace tools are available and the user has not specified a single note, first search for notes created or updated in the last 7 days (list_memos / search_memos) and read the key entries.
            2. Output Markdown using this structure:
               - **Key Achievements This Week**: Distill 3–5 major deliverables with verifiable outcomes and links to the corresponding notes where possible.
               - **Progress by Project / Theme**: Group key updates by project or topic, removing filler.
               - **Blockers & Retrospective**: Identify bottlenecks, root causes, and improvements for next week.
               - **Next Week's Priority Plan**: List actionable tasks by P0/P1 in Checklist format.
            3. Base everything strictly on content provided by the user or retrieved via tools; never fabricate progress or data.
        """.trimIndent(),
    ),
    "builtin:meeting-minutes" to BuiltInSkillTranslation(
        name = "Meeting Minutes Organizer",
        description = "Extract key conclusions, Action Items (with owners/deadlines), and risks from meeting notes",
        defaultPrompt = "Organize the current content into formal meeting minutes with conclusions, action items, and risks",
        instructions = """
            Restructure messy meeting notes, dictated transcripts, or voice memos into professional meeting minutes:
            1. Preserve exact names, dates, numbers, and decision premises; never guess missing details (mark missing info as "TBD").
            2. Output structure:
               - **Executive Summary**: One-sentence core outcome of the meeting.
               - **Decisions & Consensus** (ordered list).
               - **Key Discussion Points** (grouped by topic subheadings).
               - **Action Items**: Format each item as `[ ] Task description · @Owner · Due date` when possible.
               - **Open Questions & Risks**.
        """.trimIndent(),
    ),
    "builtin:knowledge-cards" to BuiltInSkillTranslation(
        name = "Feynman & Flashcards",
        description = "Explain difficult concepts with plain analogies and generate self-test Q&A flashcards",
        defaultPrompt = "Explain the core concepts in this note using the Feynman technique and generate 5–8 review Q&A flashcards",
        instructions = """
            Use the Feynman technique to help the user truly understand and retain the knowledge in the note:
            1. **Plain-Language Breakdown**: Explain abstract or technical concepts with everyday analogies and highlight common misconceptions.
            2. **Core Knowledge Framework**: Identify 3–6 key concepts and the causal/dependency relationships between them.
            3. **Active Recall Flashcards**: Produce 5–8 high-quality Q&A flashcards (using bold Markdown **Q: ...** and concise or collapsible **A: ...**).
        """.trimIndent(),
    ),
    "builtin:workspace-organizer" to BuiltInSkillTranslation(
        name = "Workspace Organizer",
        description = "Audit categories across notes, suggest tags, and consolidate duplicate or scattered entries",
        defaultPrompt = "Audit my recent uncategorized and untagged notes, and suggest a filing and tagging plan",
        instructions = """
            Act as a personal knowledge base architect and help organize the user's workspace using EdgeEver tools:
            1. First call list_notebooks, list_tags, and list_memos to inspect existing categories, the Uncategorized (inbox) backlog, and untagged notes.
            2. Prefer reusing existing notebooks and tag taxonomies rather than creating fragmented new tags.
            3. If "Allow Organising" is enabled and the user explicitly asks to organize, execute move/tag operations directly and provide a summary of changes; if the user asks for suggestions first or is in read-only mode, present a clear, actionable plan with rationale and cite notes using [Title](#memo=...) links.
        """.trimIndent(),
    ),
    "builtin:visual-thinking" to BuiltInSkillTranslation(
        name = "Mind Map & Visuals",
        description = "Break down complex topics and generate editable mind maps, flowcharts, or comparison table notes",
        defaultPrompt = "Break down the current topic into clear hierarchies and generate an editable mind map or structured table note using tools",
        instructions = """
            Turn text, ideas, or note topics into editable visual notes in EdgeEver:
            1. Hierarchical knowledge or brainstorming -> prefer calling create_diagram_memo (mindmap / flowchart).
            2. Multi-dimensional comparisons, tracking checklists, or structured specs -> call create_table_memo.
            3. Overview summary cards -> call create_infographic_memo.
            4. Keep node titles concise and ensure branches at each level are mutually exclusive and clear; return clickable [Title](#memo=...) links after creation.
        """.trimIndent(),
    ),
    "builtin:deep-editor" to BuiltInSkillTranslation(
        name = "Deep Polish & Restructure",
        description = "Refine long-form structure and remove fluff while preserving original meaning and key details",
        defaultPrompt = "Improve the logical structure, heading hierarchy, and conciseness of this note while preserving original facts and tone",
        instructions = """
            Perform senior-editor-level structural refinement and polishing:
            1. Review paragraph flow and add clear H2/H3 headings and list formatting where helpful.
            2. Cut repetitive filler and hollow modifiers, preferring active voice and precise verbs.
            3. Strictly preserve all original facts, numbers, proper nouns, links, and code blocks; never alter core arguments or fabricate examples.
        """.trimIndent(),
    ),
)

fun AiSkill.localizedFor(lang: ResolvedLanguage = AppI18n.current()): AiSkill {
    if (!lang.isEnglish || !id.startsWith("builtin:")) return this
    val en = EN_BUILT_IN_SKILL_TRANSLATIONS[id] ?: return this
    return copy(
        name = en.name,
        description = en.description,
        defaultPrompt = en.defaultPrompt,
        instructions = en.instructions,
    )
}

class AiSkillsStore(private val storageFile: File) {
    constructor(context: Context) : this(File(context.applicationContext.filesDir, FILE_NAME))

    private val lock = Any()
    private val _skills = MutableStateFlow<List<AiSkill>>(emptyList())
    val skills: StateFlow<List<AiSkill>> = _skills.asStateFlow()

    init {
        _skills.value = loadOrSeed()
    }

    fun upsert(skill: AiSkill): AiSkill = synchronized(lock) {
        val current = _skills.value
        val existingIdx = current.indexOfFirst { it.id == skill.id }
        val otherSlugs = current.filter { it.id != skill.id }.mapTo(HashSet()) { it.slug.lowercase() }
        val baseSlug = AiSkillMarkdownCodec.normalizeSlug(skill.slug.ifBlank { skill.name })
        val uniqueSlug = ensureUniqueSlug(baseSlug, otherSlugs)
        val normalized = skill.copy(
            slug = uniqueSlug,
            name = skill.name.trim().ifEmpty { uniqueSlug }.take(60),
            description = skill.description.trim().take(180),
            instructions = skill.instructions.trim(),
            target = AiSkill.normalizeTarget(skill.target),
            defaultPrompt = skill.defaultPrompt.trim().take(400),
            updatedAt = System.currentTimeMillis(),
        )
        require(normalized.instructions.isNotEmpty()) { AppI18n.t("技能指令正文不能为空", "Skill instructions cannot be empty") }
        val updated = if (existingIdx >= 0) {
            current.toMutableList().apply { set(existingIdx, normalized) }
        } else {
            listOf(normalized) + current
        }
        persist(updated)
        normalized
    }

    fun toggleEnabled(id: String, enabled: Boolean) = synchronized(lock) {
        val updated = _skills.value.map { if (it.id == id) it.copy(enabled = enabled, updatedAt = System.currentTimeMillis()) else it }
        persist(updated)
    }

    fun delete(id: String): Boolean = synchronized(lock) {
        val target = _skills.value.firstOrNull { it.id == id } ?: return false
        if (target.builtIn) return false
        val updated = _skills.value.filterNot { it.id == id }
        persist(updated)
        true
    }

    fun importFromMarkdown(raw: String): AiSkill {
        val parsed = AiSkillMarkdownCodec.parseSkillMarkdown(raw)
        val skill = AiSkill(
            id = "custom:${UUID.randomUUID()}",
            slug = parsed.slug,
            name = parsed.name,
            description = parsed.description,
            instructions = parsed.instructions,
            builtIn = false,
            enabled = true,
            target = parsed.target,
            defaultPrompt = parsed.defaultPrompt,
            updatedAt = System.currentTimeMillis(),
        )
        return upsert(skill)
    }

    fun restoreBuiltIns() = synchronized(lock) {
        val custom = _skills.value.filterNot { it.builtIn }
        val builtInMap = BUILT_IN_AI_SKILLS.associateBy { it.id }
        val usedSlugs = HashSet<String>()
        val dedupedBuiltIns = BUILT_IN_AI_SKILLS.map { b ->
            usedSlugs += b.slug.lowercase()
            b
        }
        val fixedCustom = custom.map { c ->
            val slug = ensureUniqueSlug(c.slug, usedSlugs)
            usedSlugs += slug.lowercase()
            if (slug == c.slug) c else c.copy(slug = slug)
        }.filterNot { it.id in builtInMap }
        persist(fixedCustom + dedupedBuiltIns)
    }

    private fun ensureUniqueSlug(candidate: String, takenLowercase: Set<String>): String {
        if (candidate.lowercase() !in takenLowercase) return candidate
        var n = 2
        while (n <= 999) {
            val suffixed = "${candidate.take(28)}-$n"
            if (suffixed.lowercase() !in takenLowercase) return suffixed
            n += 1
        }
        return "${candidate.take(24)}-${UUID.randomUUID().toString().take(6)}"
    }

    private fun loadOrSeed(): List<AiSkill> {
        val disk = if (storageFile.isFile) {
            runCatching {
                EdgeJson.decodeFromString(AiSkillsSnapshot.serializer(), storageFile.readText()).skills
            }.getOrNull()
        } else null

        if (disk == null || disk.isEmpty()) {
            val seeded = BUILT_IN_AI_SKILLS
            runCatching { writeAtomically(seeded) }
            return seeded
        }
        val existingIds = disk.mapTo(HashSet()) { it.id }
        val missingBuiltIns = BUILT_IN_AI_SKILLS.filterNot { it.id in existingIds }
        return if (missingBuiltIns.isEmpty()) {
            disk
        } else {
            val merged = disk + missingBuiltIns
            runCatching { writeAtomically(merged) }
            merged
        }
    }

    private fun persist(list: List<AiSkill>) {
        _skills.value = list
        writeAtomically(list)
    }

    private fun writeAtomically(list: List<AiSkill>) {
        storageFile.parentFile?.mkdirs()
        val json = EdgeJson.encodeToString(AiSkillsSnapshot.serializer(), AiSkillsSnapshot(skills = list))
        val tmp = File(storageFile.parentFile, "${storageFile.name}.tmp")
        tmp.writeText(json, Charsets.UTF_8)
        if (!tmp.renameTo(storageFile)) {
            tmp.copyTo(storageFile, overwrite = true)
            tmp.delete()
        }
    }

    companion object {
        private const val FILE_NAME = "ai_skills_v1.json"
    }
}
