package com.nullptr.evernotes.i18n

import com.nullptr.evernotes.data.DefaultEditorMode
import com.nullptr.evernotes.data.LocalWorkspaceRules
import com.nullptr.evernotes.data.ai.BUILT_IN_AI_SKILLS
import com.nullptr.evernotes.data.ai.localizedFor
import com.nullptr.evernotes.editor.EditorContentSource
import com.nullptr.evernotes.editor.NoteWordCount
import com.nullptr.evernotes.editor.buildConfigureOptionsJson
import com.nullptr.evernotes.ui.common.displayTitle
import com.nullptr.evernotes.ui.common.formatRelative
import com.nullptr.evernotes.ui.theme.AppTheme
import com.nullptr.evernotes.ui.theme.NoteFont
import com.nullptr.evernotes.ui.theme.ThemeMode
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.util.Locale

class AppLanguageTest {

    @Test
    fun appLanguageFromIdAndResolveLanguageWorkAcrossLocales() {
        assertEquals(AppLanguage.System, AppLanguage.fromId(null))
        assertEquals(AppLanguage.System, AppLanguage.fromId("unknown"))
        assertEquals(AppLanguage.Zh, AppLanguage.fromId("zh"))
        assertEquals(AppLanguage.En, AppLanguage.fromId("en"))

        assertEquals(ResolvedLanguage.En, resolveLanguage(AppLanguage.System, Locale.US))
        assertEquals(ResolvedLanguage.En, resolveLanguage(AppLanguage.System, Locale.UK))
        assertEquals(ResolvedLanguage.En, resolveLanguage(AppLanguage.System, Locale.JAPAN))
        assertEquals(ResolvedLanguage.Zh, resolveLanguage(AppLanguage.System, Locale.SIMPLIFIED_CHINESE))
        assertEquals(ResolvedLanguage.Zh, resolveLanguage(AppLanguage.System, Locale.TRADITIONAL_CHINESE))

        assertEquals(ResolvedLanguage.Zh, resolveLanguage(AppLanguage.Zh, Locale.US))
        assertEquals(ResolvedLanguage.En, resolveLanguage(AppLanguage.En, Locale.SIMPLIFIED_CHINESE))
    }

    @Test
    fun appI18nAndAllLocalizedHelpersSwitchCleanlyBetweenEnglishAndChinese() {
        val cjkRegex = Regex("[\\u4e00-\\u9fff]")
        val now = Instant.parse("2026-12-01T12:00:00Z")
        val inbox = LocalWorkspaceRules.createInboxNotebook("2026-12-01T12:00:00Z")

        try {
            AppI18n.overrideForTest(ResolvedLanguage.En)

            assertTrue(AppI18n.isEn)
            assertEquals("en-US", AppI18n.apiLocale)
            assertEquals("Ask AI", AppI18n.t("询问 AI", "Ask AI"))

            assertEquals("0 words", NoteWordCount.formatWordCount(0))
            assertEquals("1 word", NoteWordCount.formatWordCount(1))
            assertEquals("1,234 words", NoteWordCount.formatWordCount(1234))

            assertEquals("Just now", formatRelative("2026-12-01T12:00:00Z", now))
            assertEquals("5m ago", formatRelative("2026-12-01T11:55:00Z", now))
            assertEquals("Untitled Note", displayTitle("   "))

            val enOpts = buildConfigureOptionsJson(
                mode = EditorContentSource.Mode.Editor,
                dark = false,
                placeholder = "Start typing…",
            )
            assertEquals(JsonPrimitive("en-US"), enOpts["locale"]?.jsonPrimitive)

            assertEquals("Uncategorized", LocalWorkspaceRules.displayNotebookName(inbox))
            assertEquals("Rich Text", DefaultEditorMode.RichText.localizedLabel())
            assertEquals("Outliner", DefaultEditorMode.Outliner.localizedLabel())
            assertEquals("System Font", NoteFont.System.localizedLabel())
            assertEquals("LXGW WenKai", NoteFont.WenKai.localizedLabel())
            assertEquals("System", ThemeMode.System.localizedLabel())
            assertEquals("Emerald", AppTheme.Emerald.localizedLabel())

            assertFalse(BUILT_IN_AI_SKILLS.isEmpty())
            for (skill in BUILT_IN_AI_SKILLS) {
                val localized = skill.localizedFor(ResolvedLanguage.En)
                assertFalse("Skill name still contains CJK: ${localized.name}", cjkRegex.containsMatchIn(localized.name))
                assertFalse("Skill desc still contains CJK: ${localized.description}", cjkRegex.containsMatchIn(localized.description))
                assertFalse("Skill prompt still contains CJK: ${localized.defaultPrompt}", cjkRegex.containsMatchIn(localized.defaultPrompt))
                assertFalse("Skill instructions still contain CJK: ${localized.instructions}", cjkRegex.containsMatchIn(localized.instructions))
            }

            AppI18n.overrideForTest(ResolvedLanguage.Zh)

            assertFalse(AppI18n.isEn)
            assertEquals("zh-CN", AppI18n.apiLocale)
            assertEquals("询问 AI", AppI18n.t("询问 AI", "Ask AI"))
            assertEquals("0 字", NoteWordCount.formatWordCount(0))
            assertEquals("1,234 字", NoteWordCount.formatWordCount(1234))
            assertEquals("刚刚", formatRelative("2026-12-01T12:00:00Z", now))
            assertEquals("5 分钟前", formatRelative("2026-12-01T11:55:00Z", now))
            assertEquals("无标题笔记", displayTitle(""))
            assertEquals("等待分类", LocalWorkspaceRules.displayNotebookName(inbox))
            assertEquals("富文本", DefaultEditorMode.RichText.localizedLabel())
            assertEquals("系统字体", NoteFont.System.localizedLabel())
            assertEquals("翡翠经典", AppTheme.Emerald.localizedLabel())
        } finally {
            AppI18n.overrideForTest(null)
        }
    }
}
