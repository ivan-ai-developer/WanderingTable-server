package ru.gohasoft.wanderingtable.database.repository

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import ru.gohasoft.wanderingtable.database.model.GameReminderDelivery
import java.time.Instant

interface GameReminderDeliveryRepository : JpaRepository<GameReminderDelivery, String> {
    @Modifying
    @Query(
        value = """
            insert into game_reminder_deliveries (id, event_id, user_id, starts_at)
            values (:id, :eventId, :userId, :startsAt)
            on conflict (event_id, user_id, starts_at) do nothing
        """,
        nativeQuery = true,
    )
    fun claim(
        @Param("id") id: String,
        @Param("eventId") eventId: String,
        @Param("userId") userId: String,
        @Param("startsAt") startsAt: Instant,
    ): Int
}
