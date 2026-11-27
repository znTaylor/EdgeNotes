package com.nullptr.evernotes.data.ai

import com.nullptr.evernotes.data.api.AiContinuationRequest
import com.nullptr.evernotes.data.api.AiGenerateBody
import com.nullptr.evernotes.data.api.AiGenerationSegment
import com.nullptr.evernotes.data.api.AiPreparedGeneration
import com.nullptr.evernotes.data.api.AiSegmentContext
import com.nullptr.evernotes.data.api.AiSegmentationRequest
import com.nullptr.evernotes.data.api.ApiException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.ceil

sealed class AiStreamEvent {
    data object Start : AiStreamEvent()
    data class TextDelta(val text: String) : AiStreamEvent()
    data class TextReset(val text: String) : AiStreamEvent()
    data class Progress(val part: Int, val parts: Int) : AiStreamEvent()
    data object UsedRelay : AiStreamEvent()
    data class Finish(
        val finishReason: String? = null,
        val truncated: Boolean = false,
        val incompleteParts: List<Int> = emptyList(),
        val inputTokens: Int? = null,
        val outputTokens: Int? = null,
    ) : AiStreamEvent()

    data class Error(val code: String?, val message: String) : AiStreamEvent()
}

enum class AiDraftIncompleteReason {
    Truncated,
    Stopped,
    Interrupted,
}

data class AiDraftCompletion(
    val finished: Boolean = false,
    val truncated: Boolean = false,
    val failed: Boolean = false,
    val stopped: Boolean = false,
    val incompleteParts: List<Int> = emptyList(),
) {
    fun track(event: AiStreamEvent): AiDraftCompletion = when (event) {
        is AiStreamEvent.Finish -> copy(
            finished = true,
            truncated = truncated || event.truncated || event.incompleteParts.isNotEmpty(),
            incompleteParts = event.incompleteParts,
        )
        is AiStreamEvent.Error -> copy(failed = true)
        else -> this
    }

    fun failed(): AiDraftCompletion = copy(failed = true)

    fun stopped(): AiDraftCompletion = copy(stopped = true)

    fun incompleteReason(): AiDraftIncompleteReason? = when {
        stopped -> AiDraftIncompleteReason.Stopped
        truncated -> AiDraftIncompleteReason.Truncated
        failed || !finished -> AiDraftIncompleteReason.Interrupted
        else -> null
    }
}

/**
 * Runs a prepared body generation to completion: either single-shot with up to 3 automatic
 * continuations when truncated, or part-by-part for segmented long notes with recursive re-splitting.
 *
 * Ports `AiLongGeneration` from upstream EdgeEver (`AiDirectStream.swift`).
 */
object AiLongGeneration {
    const val CONTINUATION_MAX_ROUNDS = 3
    const val MAX_SPLIT_DEPTH = 2
    const val CONTINUATION_TAIL_CHARS = 20_000
    const val CONTINUATION_HOLD_CHARS = 800
    const val SEGMENT_TAIL_CHARS = 600

    private val TRAILING_WHITESPACE_REGEX = Regex("""\s+$""")
    private val TRAILING_WS_AT_END_REGEX = Regex("""\s*$""")

    suspend fun run(
        input: AiGenerateBody,
        first: AiPreparedGeneration,
        prepare: suspend (AiGenerateBody) -> AiPreparedGeneration,
        stream: suspend (AiPreparedGeneration, suspend (AiStreamEvent) -> Unit) -> Unit,
        emit: suspend (AiStreamEvent) -> Unit,
    ) {
        emit(AiStreamEvent.Start)
        val segments = first.segments
        if (!segments.isNullOrEmpty()) {
            runParts(segments, input, prepare, stream, emit)
        } else {
            runSingle(first, input, prepare, stream, emit)
        }
    }

    private class StreamResult {
        var text: String = ""
        var truncated: Boolean = false
        var finishReason: String? = null
        var error: AiStreamEvent.Error? = null
        var inputTokens: Int? = null
        var outputTokens: Int? = null
    }

    private suspend fun streamOne(
        prepared: AiPreparedGeneration,
        stream: suspend (AiPreparedGeneration, suspend (AiStreamEvent) -> Unit) -> Unit,
        emit: suspend (AiStreamEvent) -> Unit,
        onText: suspend (String) -> Unit,
    ): StreamResult {
        val result = StreamResult()
        stream(prepared) { event ->
            when (event) {
                is AiStreamEvent.Start -> Unit // Runner already emits one Start for the whole run.
                is AiStreamEvent.UsedRelay -> emit(event)
                is AiStreamEvent.TextDelta -> {
                    result.text += event.text
                    onText(event.text)
                }
                is AiStreamEvent.Finish -> {
                    result.truncated = event.truncated
                    result.finishReason = event.finishReason
                    result.inputTokens = event.inputTokens
                    result.outputTokens = event.outputTokens
                }
                is AiStreamEvent.Error -> result.error = event
                else -> Unit
            }
        }
        return result
    }

    private fun baseRequest(input: AiGenerateBody, modify: (AiGenerateBody) -> AiGenerateBody): AiGenerateBody =
        modify(input.copy(segmentation = null, segment = null, continuation = null))

    private suspend fun runSingle(
        first: AiPreparedGeneration,
        input: AiGenerateBody,
        prepare: suspend (AiGenerateBody) -> AiPreparedGeneration,
        stream: suspend (AiPreparedGeneration, suspend (AiStreamEvent) -> Unit) -> Unit,
        emit: suspend (AiStreamEvent) -> Unit,
    ) {
        var draftText = ""
        var result = streamOne(first, stream, emit) { delta ->
            draftText += delta
            emit(AiStreamEvent.TextDelta(delta))
        }
        result.error?.let {
            emit(it)
            return
        }

        val canContinue = first.longGeneration == true
        var round = 1
        while (canContinue && result.truncated && round <= CONTINUATION_MAX_ROUNDS) {
            currentCoroutineContext().ensureActive()
            val previousTail = draftText.takeLast(CONTINUATION_TAIL_CHARS)
            if (previousTail.isEmpty()) break
            val next = try {
                prepare(
                    baseRequest(input) {
                        it.copy(continuation = AiContinuationRequest(round = round, previousOutput = previousTail))
                    },
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // No room left in the context window: keep draft as truncated/incomplete.
                break
            }

            val before = draftText
            var held = ""
            var seamJoined = false

            suspend fun release(final: Boolean) {
                if (seamJoined) return
                if (!final && held.length < CONTINUATION_HOLD_CHARS) return
                seamJoined = true
                val merged = joinContinuation(before, held)
                val added = merged.drop(before.length)
                if (final && added.isBlank()) return
                draftText = merged
                if (added.isNotEmpty()) emit(AiStreamEvent.TextDelta(added))
            }

            result = streamOne(next, stream, emit) { chunk ->
                if (seamJoined) {
                    draftText += chunk
                    emit(AiStreamEvent.TextDelta(chunk))
                } else {
                    held += chunk
                    release(final = false)
                }
            }
            release(final = true)
            result.error?.let {
                emit(it)
                return
            }
            if (draftText.drop(before.length).isBlank()) {
                result.truncated = true
                break
            }
            round += 1
        }

        emit(
            AiStreamEvent.Finish(
                finishReason = result.finishReason,
                truncated = result.truncated,
                inputTokens = result.inputTokens,
                outputTokens = result.outputTokens,
            ),
        )
    }

    private suspend fun runParts(
        segments: List<AiGenerationSegment>,
        input: AiGenerateBody,
        prepare: suspend (AiGenerateBody) -> AiPreparedGeneration,
        stream: suspend (AiPreparedGeneration, suspend (AiStreamEvent) -> Unit) -> Unit,
        emit: suspend (AiStreamEvent) -> Unit,
    ) {
        val done = mutableListOf<String>()
        val incomplete = sortedSetOf<Int>()
        var previousSource = ""
        var previousOutput = ""

        suspend fun runPart(
            segment: AiGenerationSegment,
            partNumber: Int,
            index: Int,
            count: Int,
            depth: Int,
        ): Boolean {
            if (segment.passthrough) {
                done += joinSegmentResult(segment, segment.markdown)
                return true
            }
            currentCoroutineContext().ensureActive()
            val prefix = done.joinToString("")
            val prepared: AiPreparedGeneration? = try {
                prepare(
                    baseRequest(input) {
                        it.copy(
                            contentMarkdown = segment.markdown,
                            segment = AiSegmentContext(
                                index = index,
                                count = count,
                                headingPath = segment.headingPath.takeLast(6),
                                previousSourceTail = previousSource.takeIf { s -> s.isNotEmpty() }?.let(::segmentTail),
                                previousOutputTail = previousOutput.takeIf { s -> s.isNotEmpty() }?.let(::segmentTail),
                            ),
                        )
                    },
                )
            } catch (e: ApiException) {
                if (e.code == "ai_input_too_long") null else throw e
            }

            var result: StreamResult? = null
            if (prepared != null) {
                emit(AiStreamEvent.TextReset(prefix))
                val streamed = streamOne(prepared, stream, emit) { chunk ->
                    emit(AiStreamEvent.TextDelta(chunk))
                }
                streamed.error?.let { err ->
                    emit(AiStreamEvent.TextReset(prefix + streamed.text))
                    emit(err)
                    return false
                }
                result = streamed
            }

            if (result != null &&
                !result.truncated &&
                result.text.isNotBlank() &&
                isSegmentResultPlausible(segment.markdown, result.text)
            ) {
                done += joinSegmentResult(segment, result.text)
                previousSource = segment.markdown
                previousOutput = result.text
                emit(AiStreamEvent.TextReset(joinSegments(done)))
                return true
            }

            if (depth < MAX_SPLIT_DEPTH) {
                val smaller: AiPreparedGeneration? = try {
                    prepare(
                        baseRequest(input) {
                            it.copy(
                                contentMarkdown = segment.markdown,
                                segmentation = AiSegmentationRequest(depth = depth + 1),
                            )
                        },
                    )
                } catch (e: ApiException) {
                    if (e.code == "ai_input_too_long") null else throw e
                }
                val children = smaller?.segments
                if (!children.isNullOrEmpty() && children.size > 1) {
                    for (child in children) {
                        val nested = child.copy(headingPath = segment.headingPath + child.headingPath)
                        if (!runPart(nested, partNumber, index, count, depth + 1)) return false
                    }
                    return true
                }
            }

            incomplete += partNumber
            done += joinSegmentResult(segment, segment.markdown)
            emit(AiStreamEvent.TextReset(joinSegments(done)))
            return true
        }

        for ((index, segment) in segments.withIndex()) {
            emit(AiStreamEvent.Progress(part = index + 1, parts = segments.size))
            if (!runPart(segment, partNumber = index + 1, index = index, count = segments.size, depth = 0)) {
                return
            }
        }
        val incompleteList = incomplete.toList()
        emit(AiStreamEvent.TextReset(joinSegments(done)))
        emit(
            AiStreamEvent.Finish(
                truncated = incompleteList.isNotEmpty(),
                incompleteParts = incompleteList,
            ),
        )
    }

    /** Same rough token estimate as `estimateAiTokens` in upstream `packages/shared`. */
    fun estimateTokens(text: String): Int {
        var cjk = 0
        var other = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val step = Character.charCount(cp)
            when (cp) {
                in 0x3040..0x30FF,
                in 0x3400..0x4DBF,
                in 0x4E00..0x9FFF,
                in 0xAC00..0xD7AF,
                in 0xF900..0xFAFF,
                in 0xFF00..0xFFEF -> cjk += 1
                else -> other += if (cp > 0xFFFF) 2 else 1
            }
            i += step
        }
        return ceil((cjk + other / 3.0) * 1.1).toInt()
    }

    fun isSegmentResultPlausible(source: String, result: String): Boolean {
        val sourceTokens = estimateTokens(source)
        if (sourceTokens < 200) return true
        return estimateTokens(result).toDouble() >= sourceTokens.toDouble() * 0.25
    }

    fun segmentTail(text: String): String {
        val trimmed = text.replace(TRAILING_WHITESPACE_REGEX, "")
        return if (trimmed.length <= SEGMENT_TAIL_CHARS) trimmed else trimmed.takeLast(SEGMENT_TAIL_CHARS)
    }

    fun joinSegmentResult(segment: AiGenerationSegment, result: String): String {
        val separator = TRAILING_WS_AT_END_REGEX.find(segment.markdown)?.value.orEmpty()
        return result.trim() + separator.ifEmpty { "\n\n" }
    }

    fun joinSegments(parts: List<String>): String =
        parts.joinToString("").replace(TRAILING_WHITESPACE_REGEX, "")

    /** Appends a continuation, stripping text repeated from the end of [previous]. */
    fun joinContinuation(previous: String, next: String): String {
        val head = next.dropWhile { it.isWhitespace() }
        val limit = minOf(800, previous.length, head.length)
        if (limit >= 12) {
            for (len in limit downTo 12) {
                if (previous.endsWith(head.substring(0, len))) {
                    return previous + head.substring(len)
                }
            }
        }
        val endsWithSpace = previous.lastOrNull()?.isWhitespace() ?: true
        val startsWithSpace = next.firstOrNull()?.isWhitespace() ?: false
        return if (endsWithSpace || !startsWithSpace) {
            previous + next.dropWhile { it == ' ' || it == '\t' }
        } else {
            previous + next
        }
    }
}
