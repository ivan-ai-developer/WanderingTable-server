package ru.gohasoft.wanderingtable.service

import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Component
class GameReminderSchedule(
    @param:Value("\${app.push.reminders.zone:Europe/Moscow}") zone: String,
) {
    private val zoneId = ZoneId.of(zone)
    private val noon = LocalTime.NOON
    private val displayFormat = DateTimeFormatter.ofPattern("dd.MM HH:mm")

    fun dueAt(startsAt: Instant): Instant =
        startsAt.atZone(zoneId).toLocalDate().minusDays(1).atTime(noon).atZone(zoneId).toInstant()

    /** Before noon only today's games are overdue; after noon tomorrow's games are due too. */
    fun candidateEnd(now: Instant): Instant {
        val localNow = now.atZone(zoneId)
        val days = if (localNow.toLocalTime().isBefore(noon)) 1L else 2L
        return localNow.toLocalDate().plusDays(days).atStartOfDay(zoneId).toInstant()
    }

    fun displayStart(startsAt: Instant): String = displayFormat.format(startsAt.atZone(zoneId))
}
