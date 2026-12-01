package com.nullptr.evernotes.data

import com.nullptr.evernotes.data.api.EdgeJson
import com.nullptr.evernotes.data.api.TagSummary
import com.nullptr.evernotes.i18n.AppI18n
import kotlinx.serialization.Serializable

/**
 * Pure tag normalization, exact matching, local aggregation, and revision actor formatting
 * matching EdgeEver upstream semantics.
 */
object MemoTags {
    const val MAX_TAGS_PER_MEMO = 24

    @Serializable
    private data class TagsEnvelope(val tags: List<String> = emptyList())

    fun normalize(tags: Iterable<String>): List<String> {
        val seen = HashSet<String>()
        val result = mutableListOf<String>()
        for (raw in tags) {
            val cleaned = raw.trim().trimStart('#').trim()
            if (cleaned.isEmpty()) continue
            val key = cleaned.lowercase()
            if (!seen.add(key)) continue
            result += cleaned
            if (result.size >= MAX_TAGS_PER_MEMO) break
        }
        return result
    }

    fun parseInput(raw: String): List<String> =
        normalize(raw.split(',', '，', '、', ';', '；', '\n'))

    fun hasExactTag(tags: List<String>, target: String): Boolean {
        val normalized = target.trim().lowercase()
        if (normalized.isEmpty()) return true
        return tags.any { it.trim().lowercase() == normalized }
    }

    fun extractTagsFromMemoJson(dataJson: String): List<String> =
        runCatching { EdgeJson.decodeFromString(TagsEnvelope.serializer(), dataJson).tags }
            .getOrDefault(emptyList())

    /**
     * Aggregates `(updatedAt, tags)` pairs into sorted [TagSummary] counts,
     * deduplicating duplicate casings within each memo.
     */
    fun aggregateTags(rows: List<Pair<String, List<String>>>): List<TagSummary> {
        val counts = LinkedHashMap<String, Int>()
        val latestUpdate = HashMap<String, String>()
        for ((updatedAt, tags) in rows) {
            val uniqueForMemo = LinkedHashSet<String>()
            for (raw in tags) {
                val clean = raw.trim()
                if (clean.isNotEmpty()) uniqueForMemo += clean
            }
            for (tag in uniqueForMemo) {
                counts[tag] = (counts[tag] ?: 0) + 1
                val prev = latestUpdate[tag]
                if (prev == null || updatedAt > prev) {
                    latestUpdate[tag] = updatedAt
                }
            }
        }
        return counts.entries
            .map { (name, count) ->
                TagSummary(
                    name = name,
                    memoCount = count,
                    updatedAt = latestUpdate[name],
                )
            }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }

    fun formatRevisionActor(createdBy: String): String = when {
        createdBy.startsWith("user:") -> AppI18n.t("用户", "User")
        createdBy.startsWith("agent:") -> AppI18n.t("助手", "Assistant")
        createdBy.isBlank() -> AppI18n.t("系统", "System")
        else -> createdBy
    }
}
