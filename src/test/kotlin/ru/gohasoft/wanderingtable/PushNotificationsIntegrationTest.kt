package ru.gohasoft.wanderingtable

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import ru.gohasoft.wanderingtable.database.model.ObjectId
import ru.gohasoft.wanderingtable.database.model.Role
import ru.gohasoft.wanderingtable.database.model.UserDevice
import ru.gohasoft.wanderingtable.database.repository.EventParticipantRepository
import ru.gohasoft.wanderingtable.database.repository.GameEventRepository
import ru.gohasoft.wanderingtable.database.repository.GameReminderDeliveryRepository
import ru.gohasoft.wanderingtable.database.repository.UserDeviceRepository
import ru.gohasoft.wanderingtable.service.GameReminderJob
import ru.gohasoft.wanderingtable.service.GameReminderSchedule
import ru.gohasoft.wanderingtable.service.GameReminderService
import ru.gohasoft.wanderingtable.service.PushNotificationSender
import ru.gohasoft.wanderingtable.support.ClubFixtures
import ru.gohasoft.wanderingtable.support.runConcurrently
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.CopyOnWriteArrayList

class PushNotificationsIntegrationTest : ClubFixtures() {
    data class SentPush(val tokens: List<String>, val data: Map<String, String>)

    class RecordingPushSender : PushNotificationSender {
        val sent = CopyOnWriteArrayList<SentPush>()
        var failNext = false

        override fun sendToDevices(tokens: List<String>, data: Map<String, String>) {
            if (failNext) {
                failNext = false
                error("Temporary test FCM failure")
            }
            sent += SentPush(tokens.toList(), data.toMap())
        }
    }

    @TestConfiguration
    class PushTestConfig {
        @Bean
        @Primary
        fun recordingPushSender() = RecordingPushSender()
    }

    @Autowired private lateinit var sender: RecordingPushSender
    @Autowired private lateinit var devices: UserDeviceRepository
    @Autowired private lateinit var games: GameEventRepository
    @Autowired private lateinit var participants: EventParticipantRepository
    @Autowired private lateinit var deliveries: GameReminderDeliveryRepository
    @Autowired private lateinit var reminders: GameReminderService
    @Autowired private lateinit var schedule: GameReminderSchedule
    @Autowired private lateinit var transactionManager: PlatformTransactionManager

    private val startsAt = LocalDate.now(ZoneId.of("Europe/Moscow")).plusDays(2)
        .atTime(18, 0).atZone(ZoneId.of("Europe/Moscow")).toInstant()

    private fun job() = GameReminderJob(games, participants, schedule, reminders)

    @BeforeEach
    fun clearPushes() {
        sender.sent.clear()
        sender.failNext = false
    }

    private fun addDevice(userId: String, token: String) {
        devices.save(UserDevice(userId = ObjectId(userId), fcmToken = token))
    }

    @Test
    fun `news is sent to other members only on first publication`() {
        val author = registerWithRoles("author@example.com", Role.NEWS_CREATOR)
        val reader = registerWithRoles("reader@example.com")
        addDevice(author.id, "author-token")
        addDevice(reader.id, "reader-token")

        val created = postJson("/notes", mapOf("title" to "Club evening", "content" to "News"), author.accessToken)
        assertThat(created.response.status).isEqualTo(200)
        val push = sender.sent.single()
        assertThat(push.tokens).containsExactly("reader-token")
        assertThat(push.data).containsEntry("type", "NEWS")
            .containsEntry("noteId", created.readField("id"))
            .containsEntry("body_ru", "Club evening")

        val updated = postJson(
            "/notes",
            mapOf("id" to created.readField("id"), "title" to "Updated", "content" to "Updated news"),
            author.accessToken,
        )
        assertThat(updated.response.status).isEqualTo(200)
        assertThat(sender.sent).hasSize(1)
    }

    @Test
    fun `rolled back publication sends no push`() {
        val author = registerWithRoles("rollback-author@example.com", Role.NEWS_CREATOR)
        val reader = registerWithRoles("rollback-reader@example.com")
        addDevice(reader.id, "reader-token")

        TransactionTemplate(transactionManager).executeWithoutResult { transaction ->
            val result = postJson(
                "/notes", mapOf("title" to "Uncommitted", "content" to "News"), author.accessToken,
            )
            assertThat(result.response.status).isEqualTo(200)
            transaction.setRollbackOnly()
        }
        assertThat(sender.sent).isEmpty()
    }

    @Test
    fun `join informs existing players and a rejected duplicate sends no extra push`() {
        val game = createGame()
        val creator = registerWithRoles("join-creator@example.com")
        val player = registerWithRoles("join-player@example.com")
        val bystander = registerWithRoles("join-bystander@example.com")
        val event = createRegularGame(game, creator, startsAt = startsAt)
        addDevice(creator.id, "creator-token")
        addDevice(player.id, "player-token")
        addDevice(bystander.id, "bystander-token")
        sender.sent.clear()

        assertThat(postJson("/events/$event/join", emptyMap<String, String>(), player.accessToken).response.status)
            .isEqualTo(200)
        val push = sender.sent.single()
        assertThat(push.tokens).containsExactly("creator-token")
        assertThat(push.data).containsEntry("type", "OPPONENT_FOUND")
            .containsEntry("eventId", event).containsEntry("gameId", game)
        assertThat(postJson("/events/$event/join", emptyMap<String, String>(), player.accessToken).response.status)
            .isEqualTo(409)
        assertThat(sender.sent).hasSize(1)
    }

    @Test
    fun `reminder is sent at noon to participants and is retained across scheduler restarts`() {
        val game = createGame()
        val creator = registerWithRoles("noon-creator@example.com")
        val player = registerWithRoles("noon-player@example.com")
        val event = createRegularGame(game, creator, startsAt = startsAt)
        postJson("/events/$event/join", emptyMap<String, String>(), player.accessToken)
        addDevice(creator.id, "creator-token")
        addDevice(creator.id, "creator-tablet")
        addDevice(player.id, "player-token")
        sender.sent.clear()

        val dueAt = schedule.dueAt(startsAt)
        job().sendDue(dueAt.minusSeconds(1))
        assertThat(sender.sent).isEmpty()
        job().sendDue(dueAt)
        assertThat(sender.sent).hasSize(2)
        assertThat(sender.sent.flatMap { it.tokens })
            .containsExactlyInAnyOrder("creator-token", "creator-tablet", "player-token")
        assertThat(sender.sent.all { it.data["type"] == "SESSION_REMINDER" }).isTrue()
        assertThat(sender.sent.all { it.data["startsAt"] == startsAt.toString() }).isTrue()
        assertThat(deliveries.count()).isEqualTo(2)

        job().sendDue(dueAt.plusSeconds(60))
        assertThat(sender.sent).hasSize(2)
    }

    @Test
    fun `late join and late device registration receive reminders without resending to others`() {
        val game = createGame()
        val creator = registerWithRoles("late-creator@example.com")
        val player = registerWithRoles("late-player@example.com")
        val event = createRegularGame(game, creator, startsAt = startsAt)
        val dueAt = schedule.dueAt(startsAt)
        job().sendDue(dueAt)
        assertThat(deliveries.count()).isZero()

        addDevice(creator.id, "creator-token")
        job().sendDue(dueAt.plusSeconds(60))
        assertThat(sender.sent).hasSize(1)
        postJson("/events/$event/join", emptyMap<String, String>(), player.accessToken)
        addDevice(player.id, "player-token")
        sender.sent.clear()

        job().sendDue(dueAt.plusSeconds(120))
        assertThat(sender.sent.single().tokens).containsExactly("player-token")
        assertThat(deliveries.count()).isEqualTo(2)
    }

    @Test
    fun `cancelled games and games whose start time has passed are excluded from reminders`() {
        val game = createGame()
        val creator = registerWithRoles("cancel-creator@example.com")
        val event = createRegularGame(game, creator, startsAt = startsAt)
        addDevice(creator.id, "creator-token")
        assertThat(deleteJson("/events/$event", creator.accessToken).response.status).isEqualTo(200)
        job().sendDue(schedule.dueAt(startsAt))
        reminders.send(event, creator.id, schedule.dueAt(startsAt))
        assertThat(sender.sent).isEmpty()

        val next = createRegularGame(game, creator, startsAt = startsAt)
        sender.sent.clear()
        job().sendDue(startsAt)
        reminders.send(next, creator.id, startsAt)
        assertThat(sender.sent).isEmpty()
    }

    @Test
    fun `concurrent senders claim a participant reminder once`() {
        val game = createGame()
        val creator = registerWithRoles("concurrent-creator@example.com")
        val event = createRegularGame(game, creator, startsAt = startsAt)
        addDevice(creator.id, "creator-token")
        sender.sent.clear()

        runConcurrently(6) { reminders.send(event, creator.id, schedule.dueAt(startsAt)) }
        assertThat(sender.sent).hasSize(1)
        assertThat(deliveries.count()).isEqualTo(1)
    }

    @Test
    fun `failed delivery rolls back the claim and is retried`() {
        val game = createGame()
        val creator = registerWithRoles("retry-creator@example.com")
        val event = createRegularGame(game, creator, startsAt = startsAt)
        addDevice(creator.id, "creator-token")
        sender.sent.clear()
        sender.failNext = true

        assertThatThrownBy { reminders.send(event, creator.id, schedule.dueAt(startsAt)) }
            .isInstanceOf(IllegalStateException::class.java)
        assertThat(deliveries.count()).isZero()

        job().sendDue(schedule.dueAt(startsAt).plusSeconds(60))
        assertThat(sender.sent).hasSize(1)
        assertThat(deliveries.count()).isEqualTo(1)
    }
}
