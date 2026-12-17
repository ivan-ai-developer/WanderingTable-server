package ru.gohasoft.wanderingtable.service

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant

class GameReminderScheduleTest {
    private val schedule = GameReminderSchedule("Europe/Moscow")

    @Test
    fun `reminder is at noon on the previous calendar day, irrespective of game time`() {
        assertThat(schedule.dueAt(Instant.parse("2026-11-20T15:00:00Z")))
            .isEqualTo(Instant.parse("2026-11-19T09:00:00Z"))
        assertThat(schedule.dueAt(Instant.parse("2026-11-19T21:30:00Z")))
            .isEqualTo(Instant.parse("2026-11-19T09:00:00Z"))
    }

    @Test
    fun `tomorrow enters the candidate window exactly at local noon`() {
        assertThat(schedule.candidateEnd(Instant.parse("2026-11-19T08:59:59Z")))
            .isEqualTo(Instant.parse("2026-11-19T21:00:00Z"))
        assertThat(schedule.candidateEnd(Instant.parse("2026-11-19T09:00:00Z")))
            .isEqualTo(Instant.parse("2026-11-20T21:00:00Z"))
    }
}
