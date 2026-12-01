package com.nullptr.evernotes.i18n

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import java.util.Locale

enum class AppLanguage(val id: String) {
    System("system"),
    Zh("zh"),
    En("en"),
    ;

    companion object {
        fun fromId(id: String?): AppLanguage = entries.firstOrNull { it.id == id } ?: System
    }
}

enum class ResolvedLanguage(val apiLocale: String) {
    Zh("zh-CN"),
    En("en-US"),
    ;

    val isEnglish: Boolean get() = this == En
    val isChinese: Boolean get() = this == Zh
}

fun resolveLanguage(
    preference: AppLanguage,
    systemLocale: Locale = Locale.getDefault(),
): ResolvedLanguage = when (preference) {
    AppLanguage.Zh -> ResolvedLanguage.Zh
    AppLanguage.En -> ResolvedLanguage.En
    AppLanguage.System -> if (systemLocale.language.equals("zh", ignoreCase = true)) {
        ResolvedLanguage.Zh
    } else {
        ResolvedLanguage.En
    }
}

object AppI18n {
    @Volatile
    private var currentPreference: AppLanguage = AppLanguage.System

    @Volatile
    private var currentSystemLocale: Locale? = null

    @Volatile
    private var testOverride: ResolvedLanguage? = null

    fun updatePreference(preference: AppLanguage) {
        currentPreference = preference
    }

    fun updateSystemLocale(locale: Locale) {
        currentSystemLocale = locale
    }

    fun current(systemLocale: Locale = currentSystemLocale ?: Locale.getDefault()): ResolvedLanguage =
        testOverride ?: resolveLanguage(currentPreference, systemLocale)

    val isEn: Boolean
        get() = current().isEnglish

    val apiLocale: String
        get() = current().apiLocale

    fun t(zh: String, en: String): String = if (isEn) en else zh

    fun overrideForTest(lang: ResolvedLanguage?) {
        testOverride = lang
    }
}

val LocalAppLanguage = staticCompositionLocalOf { ResolvedLanguage.Zh }

@Composable
fun tr(zh: String, en: String): String =
    if (LocalAppLanguage.current.isEnglish) en else zh
