package com.nullptr.evernotes.data

import android.content.Context
import com.nullptr.evernotes.i18n.AppI18n
import com.nullptr.evernotes.i18n.AppLanguage
import com.nullptr.evernotes.ui.theme.AppTheme
import com.nullptr.evernotes.ui.theme.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Default editing surface used when creating or opening a new note in edit mode. */
enum class DefaultEditorMode(val id: String, val label: String) {
    RichText("richtext", "富文本"),
    Outliner("outliner", "幕布大纲"),
    ;

    fun localizedLabel(): String = when (this) {
        RichText -> AppI18n.t("富文本", "Rich Text")
        Outliner -> AppI18n.t("幕布大纲", "Outliner")
    }

    companion object {
        fun fromId(id: String?): DefaultEditorMode =
            entries.firstOrNull { it.id == id } ?: RichText
    }
}

/** Small UI state that should survive restarts, kept per account scope. */
class UiPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("edgenotes_ui", Context.MODE_PRIVATE)

    private val _compressImages = MutableStateFlow(prefs.getBoolean(KEY_COMPRESS_IMAGES, true))
    val compressImages: StateFlow<Boolean> = _compressImages.asStateFlow()

    fun setCompressImages(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_COMPRESS_IMAGES, enabled).apply()
        _compressImages.value = enabled
    }

    private val _themeMode = MutableStateFlow(ThemeMode.fromId(prefs.getString(KEY_THEME_MODE, null)))
    val themeMode: StateFlow<ThemeMode> = _themeMode.asStateFlow()

    fun setThemeMode(mode: ThemeMode) {
        prefs.edit().putString(KEY_THEME_MODE, mode.id).apply()
        _themeMode.value = mode
    }

    private val _appTheme = MutableStateFlow(AppTheme.fromId(prefs.getString(KEY_APP_THEME, null)))
    val appTheme: StateFlow<AppTheme> = _appTheme.asStateFlow()

    fun setAppTheme(theme: AppTheme) {
        prefs.edit().putString(KEY_APP_THEME, theme.id).apply()
        _appTheme.value = theme
    }

    private val _defaultEditorMode = MutableStateFlow(
        DefaultEditorMode.fromId(prefs.getString(KEY_DEFAULT_EDITOR_MODE, null)),
    )
    val defaultEditorMode: StateFlow<DefaultEditorMode> = _defaultEditorMode.asStateFlow()

    fun setDefaultEditorMode(mode: DefaultEditorMode) {
        prefs.edit().putString(KEY_DEFAULT_EDITOR_MODE, mode.id).apply()
        _defaultEditorMode.value = mode
    }

    private val _appLanguage = MutableStateFlow(
        AppLanguage.fromId(prefs.getString(KEY_APP_LANGUAGE, null)),
    )
    val appLanguage: StateFlow<AppLanguage> = _appLanguage.asStateFlow()

    init {
        AppI18n.updatePreference(_appLanguage.value)
    }

    fun setAppLanguage(language: AppLanguage) {
        prefs.edit().putString(KEY_APP_LANGUAGE, language.id).apply()
        _appLanguage.value = language
        AppI18n.updatePreference(language)
    }

    /** Last notebook chosen in the sidebar; null means "All notes". */
    fun lastNotebookId(scope: String): String? = prefs.getString(key(scope), null)

    fun setLastNotebookId(scope: String, notebookId: String?) {
        prefs.edit().apply {
            if (notebookId == null) remove(key(scope)) else putString(key(scope), notebookId)
        }.apply()
    }

    /** Last target language code selected in the AI Assistant for this account; defaults to English. */
    fun lastAiTargetLanguage(scope: String): String =
        prefs.getString(aiLanguageKey(scope), null)?.takeIf { it.isNotBlank() } ?: "en"

    fun setLastAiTargetLanguage(scope: String, language: String) {
        prefs.edit().putString(aiLanguageKey(scope), language).apply()
    }

    private fun key(scope: String) = "last_notebook:$scope"
    private fun aiLanguageKey(scope: String) = "last_ai_target_language:$scope"

    private companion object {
        const val KEY_COMPRESS_IMAGES = "compress_images"
        const val KEY_THEME_MODE = "theme_mode"
        const val KEY_APP_THEME = "app_theme"
        const val KEY_DEFAULT_EDITOR_MODE = "default_editor_mode"
        const val KEY_APP_LANGUAGE = "app_language"
    }
}
