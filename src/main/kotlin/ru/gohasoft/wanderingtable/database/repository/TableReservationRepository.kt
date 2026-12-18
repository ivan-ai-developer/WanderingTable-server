package ru.gohasoft.wanderingtable.database.repository

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import ru.gohasoft.wanderingtable.database.model.TableReservation
import java.time.Instant

interface TableReservationRepository : JpaRepository<TableReservation, String> {
    fun findByEventId(eventId: String): List<TableReservation>
    fun deleteByTableId(tableId: String)

    // Half-open intervals allow back-to-back bookings.
    @Query("""
        select r from TableReservation r where r.tableId in :ids
          and (r.endsAt is null or r.endsAt > :start)
          and (r.startsAt < :endTime or :openEnded = true)
        order by r.startsAt, r.id
    """)
    fun overlapping(
        @Param("ids") ids: Collection<String>,
        @Param("start") start: Instant,
        @Param("endTime") endTime: Instant,
        @Param("openEnded") openEnded: Boolean,
    ): List<TableReservation>
}
