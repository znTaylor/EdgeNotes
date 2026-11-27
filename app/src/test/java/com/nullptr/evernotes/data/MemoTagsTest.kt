package com.nullptr.evernotes.data

import com.nullptr.evernotes.data.api.Notebook
import com.nullptr.evernotes.data.api.isInbox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoTagsTest {

    @Test
    fun normalize_trimsStripsHashDeduplicatesCaseInsensitivelyAndCapsAt24() {
        val raw = listOf("  #Work ", "work", "WORK", "Project Alpha", "", "   ", "#") +
            (1..30).map { "tag-$it" }
        val normalized = MemoTags.normalize(raw)

        assertEquals(MemoTags.MAX_TAGS_PER_MEMO, normalized.size)
        assertEquals("Work", normalized[0])
        assertEquals("Project Alpha", normalized[1])
        assertEquals("tag-1", normalized[2])
        assertEquals("tag-22", normalized.last())
    }

    @Test
    fun parseInput_splitsMultipleDelimitersPreservingSpacesWithinTag() {
        val parsed = MemoTags.parseInput("#读书笔记, Project Alpha，工作；总结、idea\n#读书笔记")
        assertEquals(listOf("读书笔记", "Project Alpha", "工作", "总结", "idea"), parsed)
    }

    @Test
    fun hasExactTag_matchesUpstreamParityRules() {
        assertTrue(MemoTags.hasExactTag(listOf("Project Alpha", "Work"), "project alpha"))
        assertTrue(MemoTags.hasExactTag(listOf("Project Alpha", "Work"), " project alpha "))
        assertFalse(MemoTags.hasExactTag(listOf("Project Alpha", "Work"), "project"))
        assertFalse(MemoTags.hasExactTag(listOf("Homework"), "work"))
        assertFalse(MemoTags.hasExactTag(listOf("demo-extra"), "demo"))
        assertTrue(MemoTags.hasExactTag(listOf("Work"), "   "))
    }

    @Test
    fun extractTagsFromMemoJson_readsTagsAndIgnoresCorruptJson() {
        val json = """{"id":"m1","tags":["Android","Kotlin"],"extra":123}"""
        assertEquals(listOf("Android", "Kotlin"), MemoTags.extractTagsFromMemoJson(json))
        assertEquals(emptyList<String>(), MemoTags.extractTagsFromMemoJson("not-json"))
    }

    @Test
    fun aggregateTags_countsUniqueMemosAndTracksLatestUpdate() {
        val rows = listOf(
            "2026-11-26T10:00:00Z" to listOf("Kotlin", "Android", "Kotlin"),
            "2026-11-27T08:00:00Z" to listOf("kotlin", "Compose"),
            "2026-11-25T09:00:00Z" to listOf("Android"),
        )
        val summaries = MemoTags.aggregateTags(rows)

        assertEquals(listOf("Android", "Compose", "Kotlin", "kotlin"), summaries.map { it.name })
        val android = summaries.first { it.name == "Android" }
        assertEquals(2, android.memoCount)
        assertEquals("2026-11-26T10:00:00Z", android.updatedAt)

        val kotlinUpper = summaries.first { it.name == "Kotlin" }
        assertEquals(1, kotlinUpper.memoCount)
    }

    @Test
    fun formatRevisionActor_formatsAllPrefixes() {
        assertEquals("用户", MemoTags.formatRevisionActor("user:u_123"))
        assertEquals("助手", MemoTags.formatRevisionActor("agent:ai"))
        assertEquals("系统", MemoTags.formatRevisionActor(""))
        assertEquals("mcp", MemoTags.formatRevisionActor("mcp"))
    }

    @Test
    fun notebookIsInbox_detectsCanonicalInboxIdentities() {
        assertTrue(Notebook(id = "nb_1", name = "等待分类", slug = "inbox").isInbox())
        assertTrue(Notebook(id = "nb_inbox", name = "Inbox").isInbox())
        assertTrue(Notebook(id = "ws_abc_inbox", name = "收件箱").isInbox())
        assertFalse(Notebook(id = "nb_work", name = "工作", slug = "work").isInbox())
    }
}
