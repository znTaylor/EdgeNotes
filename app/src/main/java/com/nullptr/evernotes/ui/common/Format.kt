package com.nullptr.evernotes.ui.common

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

private val SAME_YEAR = DateTimeFormatter.ofPattern("M月d日 HH:mm")
private val OTHER_YEAR = DateTimeFormatter.ofPattern("yyyy年M月d日")
private val TIME = DateTimeFormatter.ofPattern("HH:mm")

/** "刚刚", "5 分钟前", "今天 14:03", "3月2日 09:10", "2024年3月2日". */
fun formatRelative(iso: String?, now: Instant = Instant.now()): String {
    val instant = iso?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: return ""
    val zone = ZoneId.systemDefault()
    val minutes = ChronoUnit.MINUTES.between(instant, now)
    val date = instant.atZone(zone)
    val today = now.atZone(zone).toLocalDate()
    return when {
        minutes in 0..0 -> "刚刚"
        minutes in 1..59 -> "$minutes 分钟前"
        date.toLocalDate() == today -> "今天 ${TIME.format(date)}"
        date.toLocalDate() == today.minusDays(1) -> "昨天 ${TIME.format(date)}"
        date.year == today.year -> SAME_YEAR.format(date)
        else -> OTHER_YEAR.format(date)
    }
}

fun displayTitle(title: String?): String = title?.trim().takeUnless { it.isNullOrEmpty() } ?: "无标题笔记"
