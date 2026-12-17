package ru.gohasoft.wanderingtable.database.model

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint
import java.time.Instant

/** The unique key also serializes reminders sent by different server instances. */
@Entity
@Table(
    name = "game_reminder_deliveries",
    uniqueConstraints = [
        UniqueConstraint(
            name = "uk_game_reminder_event_user_start",
            columnNames = ["event_id", "user_id", "starts_at"],
        ),
    ],
)
data class GameReminderDelivery(
    @Id val id: String = ObjectId.get().value,
    @Column(name = "event_id", nullable = false) val eventId: String,
    @Column(name = "user_id", nullable = false) val userId: String,
    @Column(name = "starts_at", nullable = false) val startsAt: Instant,
)
