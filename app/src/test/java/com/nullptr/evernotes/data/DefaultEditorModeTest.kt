package com.nullptr.evernotes.data

import org.junit.Assert.assertEquals
import org.junit.Test

class DefaultEditorModeTest {
    @Test
    fun fromIdResolvesKnownAndUnknownIdsSafely() {
        assertEquals(DefaultEditorMode.RichText, DefaultEditorMode.fromId(null))
        assertEquals(DefaultEditorMode.RichText, DefaultEditorMode.fromId("unknown"))
        assertEquals(DefaultEditorMode.RichText, DefaultEditorMode.fromId("richtext"))
        assertEquals(DefaultEditorMode.Outliner, DefaultEditorMode.fromId("outliner"))
    }

    @Test
    fun defaultEditorModeExposesExpectedIdsAndLabels() {
        assertEquals(2, DefaultEditorMode.entries.size)
        assertEquals("richtext", DefaultEditorMode.RichText.id)
        assertEquals("富文本", DefaultEditorMode.RichText.label)
        assertEquals("outliner", DefaultEditorMode.Outliner.id)
        assertEquals("幕布大纲", DefaultEditorMode.Outliner.label)
    }
}
