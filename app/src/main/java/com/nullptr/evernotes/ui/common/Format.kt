package com.nullptr.evernotes.ui.common

import com.nullptr.evernotes.i18n.AppI18n
import com.nullptr.evernotes.i18n.ResolvedLanguage
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

private val SAME_YEAR_ZH = DateTimeFormatter.ofPattern("M月d日 HH:mm")
private val OTHER_YEAR_ZH = DateTimeFormatter.ofPattern("yyyy年M月d日")
private val SAME_YEAR_EN = DateTimeFormatter.ofPattern("MMM d HH:mm", Locale.US)
private val OTHER_YEAR_EN = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)
private val TIME = DateTimeFormatter.ofPattern("HH:mm")

/** "刚刚" / "Just now", "5 分钟前" / "5m ago", "今天 14:03" / "Today 14:03", etc. */
fun formatRelative(
    iso: String?,
    now: Instant = Instant.now(),
    lang: ResolvedLanguage = AppI18n.current(),
): String {
    val instant = iso?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: return ""
    val zone = ZoneId.systemDefault()
    val minutes = ChronoUnit.MINUTES.between(instant, now)
    val date = instant.atZone(zone)
    val today = now.atZone(zone).toLocalDate()
    return if (lang.isEnglish) {
        when {
            minutes in 0..0 -> "Just now"
            minutes in 1..59 -> "${minutes}m ago"
            date.toLocalDate() == today -> "Today ${TIME.format(date)}"
            date.toLocalDate() == today.minusDays(1) -> "Yesterday ${TIME.format(date)}"
            date.year == today.year -> SAME_YEAR_EN.format(date)
            else -> OTHER_YEAR_EN.format(date)
        }
    } else {
        when {
            minutes in 0..0 -> "刚刚"
            minutes in 1..59 -> "$minutes 分钟前"
            date.toLocalDate() == today -> "今天 ${TIME.format(date)}"
            date.toLocalDate() == today.minusDays(1) -> "昨天 ${TIME.format(date)}"
            date.year == today.year -> SAME_YEAR_ZH.format(date)
            else -> OTHER_YEAR_ZH.format(date)
        }
    }
}

fun displayTitle(title: String?, lang: ResolvedLanguage = AppI18n.current()): String =
    title?.trim().takeUnless { it.isNullOrEmpty() } ?: if (lang.isEnglish) "Untitled Note" else "无标题笔记"
