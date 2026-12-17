package ru.gohasoft.wanderingtable.service

import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener
import ru.gohasoft.wanderingtable.database.repository.UserDeviceRepository

data class NewsPublishedPushNotification(
    val noteId: String,
    val ownerId: String,
    val title: String,
)

data class ParticipantJoinedPushNotification(
    val eventId: String,
    val title: String,
    val gameId: String,
    val recipientIds: List<String>,
)

@Component
class ClubActivityPushNotificationListener(
    private val devices: UserDeviceRepository,
    private val sender: PushNotificationSender,
) {
    private val logger = LoggerFactory.getLogger(javaClass)

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun onNewsPublished(event: NewsPublishedPushNotification) {
        runCatching {
            val tokens = devices.findByUserIdNot(event.ownerId).map { it.fcmToken }.distinct()
            if (tokens.isNotEmpty()) {
                sender.sendToDevices(
                    tokens,
                    mapOf(
                        "type" to "NEWS",
                        "noteId" to event.noteId,
                        "title_en" to "Club news",
                        "body_en" to event.title.take(200),
                        "title_ru" to "Новости клуба",
                        "body_ru" to event.title.take(200),
                    ),
                )
            }
        }.onFailure { logger.warn("Could not send news push for note {}", event.noteId, it) }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun onParticipantJoined(event: ParticipantJoinedPushNotification) {
        if (event.recipientIds.isEmpty()) return
        runCatching {
            val tokens = devices.findByUserIdIn(event.recipientIds).map { it.fcmToken }.distinct()
            if (tokens.isNotEmpty()) {
                val title = event.title.take(200)
                sender.sendToDevices(
                    tokens,
                    mapOf(
                        "type" to "OPPONENT_FOUND",
                        "eventType" to "REGULAR_GAME",
                        "eventId" to event.eventId,
                        "gameId" to event.gameId,
                        "title_en" to "Opponent found",
                        "body_en" to "A new player has joined “$title”.",
                        "title_ru" to "Оппонент найден",
                        "body_ru" to "К партии «$title» присоединился новый игрок.",
                    ),
                )
            }
        }.onFailure { logger.warn("Could not send opponent push for event {}", event.eventId, it) }
    }
}
