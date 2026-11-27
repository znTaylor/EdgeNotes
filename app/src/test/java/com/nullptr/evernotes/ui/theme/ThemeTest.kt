package com.nullptr.evernotes.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeTest {

    @Test
    fun themeEnums_parseIdsAndFilterDynamicByApiLevel() {
        assertEquals(ThemeMode.System, ThemeMode.fromId(null))
        assertEquals(ThemeMode.System, ThemeMode.fromId("unknown"))
        assertEquals(ThemeMode.Light, ThemeMode.fromId("light"))
        assertEquals(ThemeMode.Dark, ThemeMode.fromId("dark"))

        assertEquals(AppTheme.Emerald, AppTheme.fromId(null))
        assertEquals(AppTheme.Emerald, AppTheme.fromId("unknown"))
        assertEquals(AppTheme.Paper, AppTheme.fromId("paper"))
        assertEquals(AppTheme.Ink, AppTheme.fromId("ink"))

        val api30 = AppTheme.availableEntries(sdkInt = 30)
        assertFalse(AppTheme.Dynamic in api30)
        assertEquals(6, api30.size)

        val api31 = AppTheme.availableEntries(sdkInt = 31)
        assertTrue(AppTheme.Dynamic in api31)
        assertEquals(7, api31.size)
    }

    @Test
    fun resolveDarkTheme_respectsModeAndSystemFallback() {
        assertTrue(resolveDarkTheme(ThemeMode.System, systemDark = true))
        assertFalse(resolveDarkTheme(ThemeMode.System, systemDark = false))
        assertFalse(resolveDarkTheme(ThemeMode.Light, systemDark = true))
        assertTrue(resolveDarkTheme(ThemeMode.Dark, systemDark = false))
    }

    @Test
    fun curatedThemes_provideDistinctLightAndDarkPalettes() {
        val curated = AppTheme.entries.filter { it != AppTheme.Dynamic }
        val lightBackgrounds = curated.map { staticColorSchemeFor(it, dark = false).background.toCssHex() }.toSet()
        val darkBackgrounds = curated.map { staticColorSchemeFor(it, dark = true).background.toCssHex() }.toSet()

        assertEquals(curated.size, lightBackgrounds.size)
        assertEquals(curated.size, darkBackgrounds.size)

        assertEquals("#1fb574", staticColorSchemeFor(AppTheme.Emerald, dark = false).primary.toCssHex())
        assertEquals("#faf6ee", staticColorSchemeFor(AppTheme.Paper, dark = false).background.toCssHex())
        assertEquals("#000000", staticColorSchemeFor(AppTheme.Ink, dark = true).background.toCssHex())

        curated.forEach { theme ->
            val light = staticColorSchemeFor(theme, dark = false)
            val dark = staticColorSchemeFor(theme, dark = true)
            assertNotEquals(light.background, dark.background)
            assertNotEquals(light.onBackground, light.background)
            assertNotEquals(dark.onBackground, dark.background)
        }
    }

    @Test
    fun editorThemeSpec_generatesCompleteCssWithExpectedColors() {
        val paperDark = staticColorSchemeFor(AppTheme.Paper, dark = true).toEditorThemeSpec(dark = true)
        val css = paperDark.toCss()

        assertTrue(paperDark.dark)
        assertEquals("#1b1713", paperDark.bg)
        assertTrue(css.contains("""html[data-theme="dark"]"""))
        assertTrue(css.contains("--text: #efe7dc;"))
        assertTrue(css.contains("--toolbar-bg:"))
        assertTrue(css.contains("--toolbar-active-bg:"))
        assertTrue(css.contains("caret-color: #e4b179;"))
        assertTrue(css.contains("background: #1b1713 !important;"))
        assertTrue(css.contains("edgeever-attachment-link"))
    }
}
