package com.nullptr.evernotes.data.ai

import com.nullptr.evernotes.data.api.AiGenerationResultBoundary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiStreamNormalizerTest {

    @Test
    fun chunkedBoundaryAndMarkdownFence_stripsWrapperIncrementally() {
        val boundary = AiGenerationResultBoundary("<edgeever-result-abc>", "</edgeever-result-abc>")
        val normalizer = AiStreamNormalizer(boundary)

        val chunks = listOf(
            "好的，下面是整理结果：\n",
            "<edgeever-result",
            "-abc>\n",
            "```markdown\n",
            "# 标题\n",
            "\n正文第一段。",
            "正文第二句。\n",
            "```\n</edgeever",
            "-result-abc>\n附注：已完成。",
        )
        val out = buildString {
            for (c in chunks) append(normalizer.push(c))
            append(normalizer.finish())
        }

        assertEquals("# 标题\n\n正文第一段。正文第二句。", out)
        assertTrue(normalizer.isComplete)
        assertFalse(normalizer.isUnterminated)
    }

    @Test
    fun unterminatedStartWithoutEnd_marksUnterminatedAndRetainsContent() {
        val boundary = AiGenerationResultBoundary("<start>", "</end>")
        val normalizer = AiStreamNormalizer(boundary)

        val out = buildString {
            append(normalizer.push("<start>\n第一行\n第二行半截"))
            append(normalizer.finish())
        }

        assertEquals("第一行\n第二行半截", out)
        assertFalse(normalizer.isComplete)
        assertTrue(normalizer.isUnterminated)
    }

    @Test
    fun missingMarkers_fallsBackToFullNormalizationAndFenceStrip() {
        val boundary = AiGenerationResultBoundary("<edgeever-start>", "</edgeever-end>")
        val normalizer = AiStreamNormalizer(boundary)

        val out = buildString {
            append(normalizer.push("```md\n## 小结\n- 要点一\n```"))
            append(normalizer.finish())
        }

        assertEquals("## 小结\n- 要点一", out)
        assertFalse(normalizer.isComplete)
        assertFalse(normalizer.isUnterminated)
    }
}
