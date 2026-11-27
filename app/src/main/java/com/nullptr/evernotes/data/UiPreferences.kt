package com.nullptr.evernotes.data

import android.content.Context

/** Small UI state that should survive restarts, kept per account scope. */
class UiPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("edgenotes_ui", Context.MODE_PRIVATE)

    /** Last notebook chosen in the sidebar; null means "全部笔记". */
    fun lastNotebookId(scope: String): String? = prefs.getString(key(scope), null)

    fun setLastNotebookId(scope: String, notebookId: String?) {
        prefs.edit().apply {
            if (notebookId == null) remove(key(scope)) else putString(key(scope), notebookId)
        }.apply()
    }

    private fun key(scope: String) = "last_notebook:$scope"
}
