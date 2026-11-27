package com.nullptr.evernotes.data.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AiSkillsTest {

    @Test
    fun markdownCodec_parsesFrontmatterAndRoundTrips() {
        val raw = """
            ---
            name: "架构评审助手"
            slug: arch-review
            description: "输出风险与架构决策"
            target: companion
            defaultPrompt: "帮我评审这篇技术方案"
            ---

            按以下维度评审架构：
            1. 可靠性与故障域
            2. 数据一致性
        """.trimIndent()

        val parsed = AiSkillMarkdownCodec.parseSkillMarkdown(raw)
        assertEquals("架构评审助手", parsed.name)
        assertEquals("arch-review", parsed.slug)
        assertEquals("输出风险与架构决策", parsed.description)
        assertEquals(AiSkill.TARGET_COMPANION, parsed.target)
        assertEquals("帮我评审这篇技术方案", parsed.defaultPrompt)
        assertTrue(parsed.instructions.contains("可靠性与故障域"))

        val skill = AiSkill(
            id = "custom:1",
            slug = parsed.slug,
            name = parsed.name,
            description = parsed.description,
            instructions = parsed.instructions,
            target = parsed.target,
            defaultPrompt = parsed.defaultPrompt,
        )
        val formatted = AiSkillMarkdownCodec.formatSkillMarkdown(skill)
        val reparsed = AiSkillMarkdownCodec.parseSkillMarkdown(formatted)
        assertEquals(parsed, reparsed)
    }

    @Test
    fun markdownCodec_supportsPlainHeadingFallbackAndRejectsBlank() {
        val plain = """
            # 日报整理

            把零散任务总结为今日完成与明日计划。
        """.trimIndent()
        val parsed = AiSkillMarkdownCodec.parseSkillMarkdown(plain)
        assertEquals("日报整理", parsed.name)
        assertTrue(parsed.slug.startsWith("skill-"))
        assertTrue(parsed.instructions.contains("今日完成"))

        val failed = runCatching {
            AiSkillMarkdownCodec.parseSkillMarkdown("---\nname: Empty\n---\n   ")
        }
        assertTrue(failed.isFailure)
    }

    @Test
    fun skillEngine_matchesSlashCommandsAndFiltersSuggestions() {
        val enabledSkill = BUILT_IN_AI_SKILLS.first { it.slug == "weekly-review" }
        val disabledSkill = enabledSkill.copy(id = "disabled", slug = "disabled-skill", enabled = false)
        val list = listOf(enabledSkill, disabledSkill)

        val match1 = AiSkillEngine.matchSlashCommand("/weekly-review 重点总结技术债", list)
        assertNotNull(match1)
        assertEquals(enabledSkill.id, match1!!.skill.id)
        assertEquals("重点总结技术债", match1.remainingMessage)

        val matchCase = AiSkillEngine.matchSlashCommand("  /WEEKLY-REVIEW ", list)
        assertNotNull(matchCase)
        assertEquals("", matchCase!!.remainingMessage)

        assertNull(AiSkillEngine.matchSlashCommand("/disabled-skill test", list))
        assertNull(AiSkillEngine.matchSlashCommand("帮我总结笔记", list))

        assertEquals(listOf(enabledSkill), AiSkillEngine.filterSlashSuggestions("/week", list))
        assertEquals(listOf(enabledSkill), AiSkillEngine.filterSlashSuggestions("/复盘", list))
        assertTrue(AiSkillEngine.filterSlashSuggestions("/weekly-review arg", list).isEmpty())
    }

    @Test
    fun skillEngine_composesInstructionsWithBudgetLimit() {
        val base = "Base companion instructions."
        assertEquals(base, AiSkillEngine.composeCompanionInstructions(base, emptyList()))

        val longSkill = BUILT_IN_AI_SKILLS.first().copy(instructions = "A".repeat(2000))
        val composed = AiSkillEngine.composeCompanionInstructions(base, listOf(longSkill), maxSkillChars = 300)
        assertTrue(composed.startsWith(base))
        assertTrue(composed.contains("<active_skills>"))
        assertTrue(composed.contains("""slug="weekly-review""""))
        assertTrue(composed.length < base.length + 700)

        val noteSys = AiSkillEngine.composeNoteAiSystem("<s>sys</s>", longSkill, maxSkillChars = 200)
        assertTrue(noteSys.contains("<active_skill"))
        assertTrue(noteSys.contains("preserving"))
        assertTrue(noteSys.length < 500)
    }

    @Test
    fun skillsStore_persistsCustomSkillsAndRestoresBuiltInsSafely() {
        val tmpDir = kotlin.io.path.createTempDirectory("edge_skills_test").toFile()
        try {
            val file = File(tmpDir, "ai_skills_v1.json")
            val store1 = AiSkillsStore(file)
            assertEquals(BUILT_IN_AI_SKILLS.size, store1.skills.value.size)

            val imported = store1.importFromMarkdown(
                """
                ---
                name: Weekly Duplicate
                slug: weekly-review
                description: Custom variant
                ---
                Custom steps here
                """.trimIndent(),
            )
            assertEquals("weekly-review-2", imported.slug)
            assertFalse(imported.builtIn)

            store1.toggleEnabled(imported.id, false)
            assertFalse(store1.skills.value.first { it.id == imported.id }.enabled)

            // Cannot delete built-in skills
            assertFalse(store1.delete(BUILT_IN_AI_SKILLS.first().id))

            // Reload from disk verifies persistence
            val store2 = AiSkillsStore(file)
            val reloaded = store2.skills.value.firstOrNull { it.id == imported.id }
            assertNotNull(reloaded)
            assertFalse(reloaded!!.enabled)

            // Restoring built-ins keeps custom skill
            store2.restoreBuiltIns()
            assertTrue(store2.skills.value.any { it.id == imported.id })
            assertEquals(BUILT_IN_AI_SKILLS.size + 1, store2.skills.value.size)

            // Deleting custom skill works
            assertTrue(store2.delete(imported.id))
            assertEquals(BUILT_IN_AI_SKILLS.size, store2.skills.value.size)
        } finally {
            tmpDir.deleteRecursively()
        }
    }
}
