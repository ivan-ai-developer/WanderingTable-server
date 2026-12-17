package ru.gohasoft.wanderingtable.service

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import ru.gohasoft.wanderingtable.database.model.ObjectId
import ru.gohasoft.wanderingtable.database.model.event.EventStatus
import ru.gohasoft.wanderingtable.database.model.event.RegularGame
import ru.gohasoft.wanderingtable.database.repository.EventParticipantRepository
import ru.gohasoft.wanderingtable.database.repository.EventRepository
import ru.gohasoft.wanderingtable.database.repository.GameEventRepository
import ru.gohasoft.wanderingtable.database.repository.GameReminderDeliveryRepository
import ru.gohasoft.wanderingtable.database.repository.UserDeviceRepository
import java.time.Instant
import kotlin.jvm.optionals.getOrNull

@Service
class GameReminderService(
    private val events: EventRepository,
    private val games: GameEventRepository,
    private val participants: EventParticipantRepository,
    private val devices: UserDeviceRepository,
    private val deliveries: GameReminderDeliveryRepository,
    private val schedule: GameReminderSchedule,
    private val sender: PushNotificationSender,
) {
    /** An unsuccessful FCM call rolls the claim back so the next scheduler tick can retry it. */
    @Transactional
    fun send(eventId: String, userId: String, now: Instant) {
        if (events.lockForReminder(eventId) == null) return
        val event = games.findById(eventId).getOrNull() as? RegularGame ?: return
        if (event.status != EventStatus.PLANNED || !event.startsAt.isAfter(now)) return
        if (schedule.dueAt(event.startsAt).isAfter(now)) return
        if (!participants.existsByEventIdAndUserId(eventId, userId)) return
        val tokens = devices.findByUserId(userId).map { it.fcmToken }.distinct()
        if (tokens.isEmpty()) return
        if (deliveries.claim(ObjectId.get().value, eventId, userId, event.startsAt) == 0) return

        val title = event.title.take(200)
        val starts = schedule.displayStart(event.startsAt)
        sender.sendToDevices(
            tokens,
            mapOf(
                "type" to "SESSION_REMINDER",
                "eventType" to "REGULAR_GAME",
                "eventId" to eventId,
                "gameId" to event.gameId.value,
                "startsAt" to event.startsAt.toString(),
                "title_en" to "Game reminder",
                "body_en" to "Your game “$title” starts $starts.",
                "title_ru" to "Напоминание о партии",
                "body_ru" to "Партия «$title» начнётся $starts.",
            ),
        )
    }
}
