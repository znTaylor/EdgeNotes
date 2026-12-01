package com.nullptr.evernotes.editor

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NoteEditorBridgeHelperTest {

    @Test
    fun parseEditorSelectionStateNormalizesNegativeAndEmptyPayloads() {
        val selected = parseEditorSelectionState(
            buildJsonObject {
                put("hasSelection", true)
                put("charCount", 18)
            },
        )
        assertEquals(EditorSelectionState(hasSelection = true, charCount = 18), selected)

        val inconsistentZero = parseEditorSelectionState(
            buildJsonObject {
                put("hasSelection", true)
                put("charCount", 0)
            },
        )
        assertEquals(EditorSelectionState(hasSelection = false, charCount = 0), inconsistentZero)

        val negativeCount = parseEditorSelectionState(
            buildJsonObject {
                put("hasSelection", true)
                put("charCount", -3)
            },
        )
        assertEquals(EditorSelectionState(hasSelection = false, charCount = 0), negativeCount)

        val deselectedPositive = parseEditorSelectionState(
            buildJsonObject {
                put("hasSelection", false)
                put("charCount", 12)
            },
        )
        assertEquals(EditorSelectionState(hasSelection = false, charCount = 0), deselectedPositive)

        val malformed = parseEditorSelectionState(
            buildJsonObject {
                put("hasSelection", buildJsonObject { put("nested", true) })
                put("charCount", "not-a-number")
            },
        )
        assertEquals(EditorSelectionState(hasSelection = false, charCount = 0), malformed)

        val empty = parseEditorSelectionState(buildJsonObject {})
        assertEquals(EditorSelectionState(hasSelection = false, charCount = 0), empty)
    }

    @Test
    fun parseCapturedEditorSelectionSupportsEditorAndDomFallbackPayloads() {
        val editorEval = "\"{\\\"from\\\":4,\\\"to\\\":12,\\\"markdown\\\":\\\"**hello**\\\",\\\"text\\\":\\\"hello\\\"}\""
        assertEquals(
            AiEditorSelection(from = 4, to = 12, markdown = "**hello**", text = "hello"),
            parseCapturedEditorSelection(editorEval),
        )

        val viewerFallbackEval = "\"{\\\"from\\\":-1,\\\"to\\\":-1,\\\"markdown\\\":\\\"阅读选中\\\",\\\"text\\\":\\\"阅读选中\\\"}\""
        assertEquals(
            AiEditorSelection(from = -1, to = -1, markdown = "阅读选中", text = "阅读选中"),
            parseCapturedEditorSelection(viewerFallbackEval),
        )

        val blankEval = "\"{\\\"from\\\":-1,\\\"to\\\":-1,\\\"markdown\\\":\\\"   \\\",\\\"text\\\":\\\"   \\\"}\""
        assertNull(parseCapturedEditorSelection(blankEval))
        assertNull(parseCapturedEditorSelection("null"))
        assertNull(parseCapturedEditorSelection(null))
        assertNull(parseCapturedEditorSelection("not-json"))
    }

    @Test
    fun parseApplyFromViewerSnapshotHandlesEncodedAndNullResults() {
        val appliedEval = "\"{\\\"applied\\\":true,\\\"md\\\":\\\"new md\\\",\\\"json\\\":\\\"{\\\\\\\"type\\\\\\\":\\\\\\\"doc\\\\\\\"}\\\"}\""
        assertEquals(
            "new md" to """{"type":"doc"}""",
            parseApplyFromViewerSnapshot(appliedEval),
        )

        val notAppliedEval = "\"{\\\"applied\\\":false,\\\"md\\\":\\\"old\\\",\\\"json\\\":\\\"{}\\\"}\""
        assertNull(parseApplyFromViewerSnapshot(notAppliedEval))
        assertNull(parseApplyFromViewerSnapshot("null"))
        assertNull(parseApplyFromViewerSnapshot(null))
        assertNull(parseApplyFromViewerSnapshot("\"{}\""))
    }

    @Test
    fun buildConfigureOptionsJsonMatchesBridgeContract() {
        val opts = buildConfigureOptionsJson(
            mode = EditorContentSource.Mode.Editor,
            dark = true,
            placeholder = "开始输入…",
        )
        assertEquals(JsonPrimitive("editor"), opts["mode"]?.jsonPrimitive)
        assertEquals(JsonPrimitive("zh-CN"), opts["locale"]?.jsonPrimitive)
        assertEquals(JsonPrimitive("dark"), opts["theme"]?.jsonPrimitive)
        assertEquals(JsonPrimitive("开始输入…"), opts["placeholder"]?.jsonPrimitive)

        val viewerOpts = buildConfigureOptionsJson(
            mode = EditorContentSource.Mode.Viewer,
            dark = false,
            placeholder = "",
        )
        assertEquals(JsonPrimitive("viewer"), viewerOpts["mode"]?.jsonPrimitive)
        assertEquals(JsonPrimitive("light"), viewerOpts["theme"]?.jsonPrimitive)
    }

    @Test
    fun resolveAskAiMenuSyncOpDeduplicatesAndRespectsCapability() {
        assertEquals(
            AskAiMenuSyncOp.Add,
            resolveAskAiMenuSyncOp(canAskAi = true, itemExists = false),
        )
        assertEquals(
            AskAiMenuSyncOp.None,
            resolveAskAiMenuSyncOp(canAskAi = true, itemExists = true, itemVisible = true, itemEnabled = true),
        )
        assertEquals(
            AskAiMenuSyncOp.Reveal,
            resolveAskAiMenuSyncOp(canAskAi = true, itemExists = true, itemVisible = false, itemEnabled = true),
        )
        assertEquals(
            AskAiMenuSyncOp.Reveal,
            resolveAskAiMenuSyncOp(canAskAi = true, itemExists = true, itemVisible = true, itemEnabled = false),
        )
        assertEquals(
            AskAiMenuSyncOp.Remove,
            resolveAskAiMenuSyncOp(canAskAi = false, itemExists = true),
        )
        assertEquals(
            AskAiMenuSyncOp.None,
            resolveAskAiMenuSyncOp(canAskAi = false, itemExists = false),
        )
    }

    @Test
    fun parseSelectionStateCapturedAndResolveLiveOrLatchedFallbackWork() {
        val capturedPayload = buildJsonObject {
            put("hasSelection", true)
            put("charCount", 4)
            put("capturedJson", """{"from":2,"to":8,"markdown":"选中片段","text":"选中片段"}""")
        }
        val parsed = parseSelectionStateCaptured(capturedPayload)
        assertEquals(
            AiEditorSelection(from = 2, to = 8, markdown = "选中片段", text = "选中片段"),
            parsed,
        )
        assertNull(parseSelectionStateCaptured(buildJsonObject { put("hasSelection", true) }))

        val live = AiEditorSelection(from = 1, to = 5, markdown = "实时", text = "实时")
        assertEquals(
            live,
            resolveLiveOrLatchedSelection(live = live, latched = parsed, latchedAtMs = 1_000L, nowMs = 2_000L, ttlMs = 3_000L),
        )
        assertEquals(
            parsed,
            resolveLiveOrLatchedSelection(live = null, latched = parsed, latchedAtMs = 1_000L, nowMs = 3_500L, ttlMs = 3_000L),
        )
        assertNull(
            resolveLiveOrLatchedSelection(live = null, latched = parsed, latchedAtMs = 1_000L, nowMs = 5_000L, ttlMs = 3_000L),
        )
    }

    @Test
    fun taskListLayoutFixCssAndShimResetParagraphTopMarginAndAlignCheckbox() {
        val css = NoteEditorView.TASK_LIST_LAYOUT_FIX_CSS
        org.junit.Assert.assertTrue(css.contains("li[data-checked]>div>p"))
        org.junit.Assert.assertTrue(css.contains("""li[data-type="taskItem"]>div>p"""))
        org.junit.Assert.assertTrue(css.contains(""".edgeever-card-body ul[data-type="taskList"] li>div>p"""))
        org.junit.Assert.assertTrue(css.contains("margin-top:0;margin-bottom:0;"))
        org.junit.Assert.assertTrue(css.contains(">label"))
        org.junit.Assert.assertTrue(css.contains("height:1.5em;height:1lh;margin:0;"))
        org.junit.Assert.assertTrue(css.contains("margin-top:6px;"))

        val shim = NoteEditorView.SHIM
        org.junit.Assert.assertTrue(shim.contains("edgenotes-layout-fix"))
        org.junit.Assert.assertTrue(shim.contains("DOMContentLoaded"))
    }
}
