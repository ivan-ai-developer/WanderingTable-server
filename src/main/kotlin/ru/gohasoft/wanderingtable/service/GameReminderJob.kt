package ru.gohasoft.wanderingtable.service

import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import ru.gohasoft.wanderingtable.database.repository.EventParticipantRepository
import ru.gohasoft.wanderingtable.database.repository.GameEventRepository
import java.time.Instant

@Component
@ConditionalOnProperty(name = ["app.firebase.push.enabled"], havingValue = "true")
class GameReminderJob(
    private val games: GameEventRepository,
    private val participants: EventParticipantRepository,
    private val schedule: GameReminderSchedule,
    private val reminders: GameReminderService,
) {
    private val logger = LoggerFactory.getLogger(javaClass)

    @Scheduled(fixedDelayString = "\${app.push.reminders.interval-ms:60000}")
    fun sendDue() = sendDue(Instant.now())

    fun sendDue(now: Instant) {
        games.findReminderCandidateIds(now, schedule.candidateEnd(now)).forEach { eventId ->
            participants.findUserIdsByEventId(eventId).forEach { userId ->
                runCatching { reminders.send(eventId, userId, now) }
                    .onFailure { logger.warn("Could not send game reminder for event {}", eventId, it) }
            }
        }
    }
}
