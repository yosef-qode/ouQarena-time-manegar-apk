package com.timemanager.android.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The app ships both languages; these screens follow the device, like the rest. */
@Composable
fun isArabicUi(): Boolean {
    val locales = LocalConfiguration.current.locales
    return locales.size() > 0 && locales[0].language == "ar"
}

fun t(arabic: Boolean, english: String, arabicText: String): String =
    if (arabic) arabicText else english

private val ARABIC_WEEKDAYS =
    listOf("الاتنين", "التلات", "الأربع", "الخميس", "الجمعة", "السبت", "الحد")

private val ARABIC_MONTHS = listOf(
    "يناير", "فبراير", "مارس", "أبريل", "مايو", "يونيو",
    "يوليو", "أغسطس", "سبتمبر", "أكتوبر", "نوفمبر", "ديسمبر"
)

fun dayLabel(date: LocalDate, arabic: Boolean): String = if (arabic) {
    "${ARABIC_WEEKDAYS[date.dayOfWeek.value - 1]} ${date.dayOfMonth} ${ARABIC_MONTHS[date.monthValue - 1]}"
} else {
    date.format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH))
}

fun shortDayLabel(isoDay: String, arabic: Boolean): String {
    val date = runCatching { LocalDate.parse(isoDay) }.getOrNull() ?: return isoDay
    return if (arabic) "${date.dayOfMonth} ${ARABIC_MONTHS[date.monthValue - 1]}"
    else date.format(DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH))
}
