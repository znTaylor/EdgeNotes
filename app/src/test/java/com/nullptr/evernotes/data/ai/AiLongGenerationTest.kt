package com.nullptr.evernotes.data.ai

import com.nullptr.evernotes.data.api.AiGenerateBody
import com.nullptr.evernotes.data.api.AiGenerationResultBoundary
import com.nullptr.evernotes.data.api.AiGenerationSegment
import com.nullptr.evernotes.data.api.AiPreparedGeneration
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiLongGenerationTest {

    @Test
    fun joinContinuation_deduplicatesOverlapAndPreservesBoundaryWhitespace() {
        assertEquals(
            "Greetings, hello world from Android",
            AiLongGeneration.joinContinuation("Greetings, hello world from", "hello world from Android"),
        )
        assertEquals(
            "第一部分写完，然后紧接着这里准备继续写补充细节",
            AiLongGeneration.joinContinuation("第一部分写完，然后紧接着这里准备继续写", "然后紧接着这里准备继续写补充细节"),
        )
        // Short overlaps under the 12-char threshold are intentionally preserved
        assertEquals(
            "End.\nNext paragraph",
            AiLongGeneration.joinContinuation("End.\n", "   Next paragraph"),
        )
    }

    @Test
    fun estimateTokensAndPlausibility_matchSharedHeuristics() {
        assertTrue(AiLongGeneration.estimateTokens("中文测试") >= 4)
        assertTrue(AiLongGeneration.isSegmentResultPlausible("短文本", "OK"))

        val longSource = "这是一段足够长的测试中文内容。".repeat(30) // > 200 tokens
        assertFalse(AiLongGeneration.isSegmentResultPlausible(longSource, "太短了"))
        assertTrue(AiLongGeneration.isSegmentResultPlausible(longSource, "翻译后的足够长内容。".repeat(25)))
    }

    @Test
    fun draftCompletion_tracksFinishedTruncatedStoppedAndInterrupted() {
        var c = AiDraftCompletion()
        assertEquals(AiDraftIncompleteReason.Interrupted, c.incompleteReason())

        c = c.track(AiStreamEvent.Finish(finishReason = "stop", truncated = false))
        assertNull(c.incompleteReason())

        val trunc = AiDraftCompletion().track(AiStreamEvent.Finish(finishReason = "length", truncated = true))
        assertEquals(AiDraftIncompleteReason.Truncated, trunc.incompleteReason())

        val partTrunc = AiDraftCompletion().track(AiStreamEvent.Finish(truncated = false, incompleteParts = listOf(2)))
        assertEquals(AiDraftIncompleteReason.Truncated, partTrunc.incompleteReason())

        val stopped = AiDraftCompletion().stopped()
        assertEquals(AiDraftIncompleteReason.Stopped, stopped.incompleteReason())
    }

    @Test
    fun runSingle_continuesWhenTruncatedAndDeduplicatesSeam() = runBlocking {
        val boundary = AiGenerationResultBoundary("<s>", "</s>")
        val firstPrepared = AiPreparedGeneration(
            provider = "openai-compatible",
            baseUrl = "https://api.example.com/v1",
            apiKey = "k",
            modelId = "m",
            system = "s",
            prompt = "p",
            resultBoundary = boundary,
            longGeneration = true,
        )
        val prepareCalls = mutableListOf<AiGenerateBody>()
        val emitted = mutableListOf<AiStreamEvent>()

        AiLongGeneration.run(
            input = AiGenerateBody(action = "improve-writing", contentMarkdown = "原稿"),
            first = firstPrepared,
            prepare = { req ->
                prepareCalls += req
                firstPrepared.copy(prompt = "continue-${req.continuation?.round}")
            },
            stream = { req, emit ->
                emit(AiStreamEvent.Start)
                if (req.prompt == "p") {
                    emit(AiStreamEvent.TextDelta("第一部分写完，然后紧接着这里准备继续输出"))
                    emit(AiStreamEvent.Finish(finishReason = "length", truncated = true))
                } else {
                    emit(AiStreamEvent.TextDelta("然后紧接着这里准备继续输出第二部分结尾。"))
                    emit(AiStreamEvent.Finish(finishReason = "stop", truncated = false))
                }
            },
            emit = { emitted += it },
        )

        assertEquals(1, prepareCalls.size)
        assertEquals(1, prepareCalls[0].continuation?.round)
        val finalText = emitted.filterIsInstance<AiStreamEvent.TextDelta>().joinToString("") { it.text }
        assertEquals("第一部分写完，然后紧接着这里准备继续输出第二部分结尾。", finalText)
        val finish = emitted.filterIsInstance<AiStreamEvent.Finish>().single()
        assertFalse(finish.truncated)
    }

    @Test
    fun runParts_processesSegmentsAndPreservesSourceForIncompletePart() = runBlocking {
        val boundary = AiGenerationResultBoundary("<s>", "</s>")
        val segments = listOf(
            AiGenerationSegment(markdown = "```kotlin\nval codeOnly = 1\n```\n\n", passthrough = true),
            AiGenerationSegment(markdown = "第二段正文内容。", headingPath = listOf("章节二")),
            AiGenerationSegment(markdown = "第三段始终超长截断的正文内容。", headingPath = listOf("章节三")),
        )
        val firstPrepared = AiPreparedGeneration(
            provider = "openai-compatible",
            baseUrl = "https://api.example.com/v1",
            apiKey = "k",
            modelId = "m",
            system = "s",
            prompt = "p",
            resultBoundary = boundary,
            segments = segments,
            longGeneration = true,
        )
        val emitted = mutableListOf<AiStreamEvent>()

        AiLongGeneration.run(
            input = AiGenerateBody(action = "translate", targetLanguage = "en", contentMarkdown = "all"),
            first = firstPrepared,
            prepare = { req ->
                firstPrepared.copy(segments = null, prompt = req.contentMarkdown)
            },
            stream = { req, emit ->
                emit(AiStreamEvent.Start)
                if (req.prompt.contains("第二段")) {
                    emit(AiStreamEvent.TextDelta("Second paragraph body."))
                    emit(AiStreamEvent.Finish(finishReason = "stop", truncated = false))
                } else {
                    emit(AiStreamEvent.TextDelta("Truncated half"))
                    emit(AiStreamEvent.Finish(finishReason = "length", truncated = true))
                }
            },
            emit = { emitted += it },
        )

        val finalReset = emitted.filterIsInstance<AiStreamEvent.TextReset>().last().text
        assertTrue(finalReset.contains("val codeOnly = 1"))
        assertTrue(finalReset.contains("Second paragraph body."))
        assertTrue(finalReset.contains("第三段始终超长截断的正文内容。"))
        val finish = emitted.filterIsInstance<AiStreamEvent.Finish>().single()
        assertTrue(finish.truncated)
        assertEquals(listOf(3), finish.incompleteParts)
    }
}
