package com.nullptr.evernotes.ui.theme

import android.content.Context
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import com.nullptr.evernotes.i18n.AppI18n
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File

/** Font used for note titles, excerpts and note bodies. App chrome always uses the system font. */
enum class NoteFont(val id: String, val label: String) {
    System("system", "系统字体"),
    WenKai("wenkai", "霞鹜文楷");

    fun localizedLabel(): String = when (this) {
        System -> AppI18n.t("系统字体", "System Font")
        WenKai -> AppI18n.t("霞鹜文楷", "LXGW WenKai")
    }

    companion object {
        fun fromId(id: String?) = entries.firstOrNull { it.id == id } ?: System
    }
}

/**
 * Owns the note font preference and the bundled LXGW WenKai file.
 *
 * The 26 MB TTF ships compressed inside the APK. On first use it is copied to app storage
 * once, so both Android text (Typeface from a file is memory-mapped) and the editor WebView
 * (streamed from the file) can use it without holding the whole font in memory.
 */
class NoteFonts(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("edgenotes_ui", Context.MODE_PRIVATE)
    private val file = File(appContext.filesDir, "fonts/$WENKAI_FILE")

    private val _selected = MutableStateFlow(NoteFont.fromId(prefs.getString(KEY, null)))
    val selected: StateFlow<NoteFont> = _selected.asStateFlow()

    /** Compose family for the selected font; null until the font file is ready. */
    private val _family = MutableStateFlow<FontFamily?>(null)
    val family: StateFlow<FontFamily?> = _family.asStateFlow()

    fun select(font: NoteFont) {
        prefs.edit().putString(KEY, font.id).apply()
        _selected.value = font
    }

    /** Prepares the font file for the current selection. Safe to call repeatedly. */
    suspend fun prepare() {
        _family.value = when (_selected.value) {
            NoteFont.System -> null
            NoteFont.WenKai -> FontFamily(Font(wenkaiFile()))
        }
    }

    /** The extracted WenKai file, copying it out of the APK on first call. */
    suspend fun wenkaiFile(): File = withContext(Dispatchers.IO) { ensureExtracted() }

    /** Blocking variant for the WebView's IO thread. */
    fun wenkaiFileBlocking(): File = synchronized(this) { ensureExtracted() }

    private fun ensureExtracted(): File = synchronized(this) {
        if (file.isFile && file.length() == WENKAI_BYTES) return file
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "$WENKAI_FILE.tmp")
        appContext.assets.open("fonts/$WENKAI_FILE").use { input -> tmp.outputStream().use { input.copyTo(it) } }
        check(tmp.length() == WENKAI_BYTES) { "Bundled font is incomplete" }
        tmp.renameTo(file)
        file
    }

    private companion object {
        const val KEY = "note_font"
        const val WENKAI_FILE = "LXGWWenKai-Regular.ttf"
        // LXGW WenKai v1.530 Regular, sha256 2d73eea94ad808999d90c0000c239a84a33b09d4bc6ab6c5b8bbf1eda8a7fc8b
        const val WENKAI_BYTES = 25_928_940L
    }
}

/** Font family for note text; null means the system default. */
val LocalNoteFontFamily = staticCompositionLocalOf<FontFamily?> { null }
