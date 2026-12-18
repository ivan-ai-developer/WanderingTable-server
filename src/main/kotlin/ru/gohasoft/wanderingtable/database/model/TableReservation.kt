package ru.gohasoft.wanderingtable.database.model

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Index
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(
    name = "table_reservations",
    indexes = [
        Index(name = "idx_reservation_table_start", columnList = "table_id, starts_at"),
        Index(name = "idx_reservation_event", columnList = "event_id"),
    ]
)
class TableReservation(
    @Column(name = "table_id", nullable = false)
    val tableId: String,
    @Column(name = "event_id", nullable = false)
    val eventId: String,
    @Column(name = "starts_at", nullable = false)
    val startsAt: Instant,
    @Column(name = "ends_at")
    var endsAt: Instant?,
) {
    @Id
    val id: String = ObjectId.get().value
}
