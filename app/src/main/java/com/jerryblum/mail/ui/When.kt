package com.jerryblum.mail.ui

import android.content.Context
import android.text.format.DateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** Times as people say them. */
object When {
    private fun at(ms: Long): LocalDateTime = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDateTime()
    fun clock(context: Context, t: LocalTime): String =
        t.format(DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(context)) "H:mm" else "h:mm a", Locale.getDefault()))

    private fun date(d: LocalDate, today: LocalDate) =
        d.format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(Locale.getDefault(), if (d.year == today.year) "dMMM" else "dMMMyyyy")))

    fun short(context: Context, ms: Long, today: LocalDate = LocalDate.now()): String {
        val t = at(ms); val d = t.toLocalDate()
        return when {
            d == today -> clock(context, t.toLocalTime())
            d.isAfter(today.minusDays(6)) && d.isBefore(today) -> d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault())
            else -> date(d, today)
        }
    }

    fun full(context: Context, ms: Long, today: LocalDate = LocalDate.now()): String {
        val t = at(ms); val d = t.toLocalDate()
        val day = when (d) { today -> "Today"; today.minusDays(1) -> "Yesterday"; else -> date(d, today) }
        return "$day, ${clock(context, t.toLocalTime())}"
    }

    fun day(d: LocalDate, today: LocalDate = LocalDate.now()): String = when {
        d == today -> "Today"
        d == today.plusDays(1) -> "Tomorrow"
        d.isAfter(today) && d.isBefore(today.plusDays(7)) -> d.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())
        else -> date(d, today)
    }

    fun greeting(hour: Int = LocalTime.now().hour) = when (hour) {
        in 5..11 -> "Good morning"
        in 12..17 -> "Good afternoon"
        else -> "Good evening"
    }

    fun size(bytes: Long) = when {
        bytes < 1_000 -> "$bytes B"
        bytes < 1_000_000 -> "${bytes / 1_000} KB"
        else -> String.format(Locale.getDefault(), "%.1f MB", bytes / 1_000_000.0)
    }
}
