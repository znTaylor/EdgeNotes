package com.nullptr.evernotes.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Small UI state that should survive restarts, kept per account scope. */
class UiPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("edgenotes_ui", Context.MODE_PRIVATE)

    private val _compressImages = MutableStateFlow(prefs.getBoolean(KEY_COMPRESS_IMAGES, true))
    val compressImages: StateFlow<Boolean> = _compressImages.asStateFlow()

    fun setCompressImages(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_COMPRESS_IMAGES, enabled).apply()
        _compressImages.value = enabled
    }

    /** Last notebook chosen in the sidebar; null means "全部笔记". */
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
    }
}
