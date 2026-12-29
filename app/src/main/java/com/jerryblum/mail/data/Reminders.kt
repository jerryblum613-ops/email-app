package com.jerryblum.mail.data

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** Decides when to mention a parcel: six in the evening, the day before it is due. */
object Reminders {
    private val at = LocalTime.of(18, 0)
    private val lateNews = LocalTime.of(21, 30)

    /** The moment to remind, or null when there is nothing to say or it is too late to help. */
    fun due(o: OrderEntity, now: LocalDateTime): LocalDateTime? {
        val day = o.expectedDay?.let(LocalDate::ofEpochDay) ?: return null
        if (!o.remind || o.stage >= OrderStage.OUT_FOR_DELIVERY || o.remindedFor == o.expectedDay) return null
        val evening = day.minusDays(1).atTime(at)
        return when {
            now.isBefore(evening) -> evening
            now.isBefore(day.minusDays(1).atTime(lateNews)) -> now
            else -> null
        }
    }
}
