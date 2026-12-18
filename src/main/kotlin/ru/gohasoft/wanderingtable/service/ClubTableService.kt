package ru.gohasoft.wanderingtable.service

import org.springframework.http.HttpStatus
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.server.ResponseStatusException
import ru.gohasoft.wanderingtable.controllers.dto.ClubTableResponse
import ru.gohasoft.wanderingtable.controllers.dto.toTableResponse
import ru.gohasoft.wanderingtable.database.model.ClubTable
import ru.gohasoft.wanderingtable.database.model.MaintenanceEvent
import ru.gohasoft.wanderingtable.database.model.TableReservation
import ru.gohasoft.wanderingtable.database.model.event.Event
import ru.gohasoft.wanderingtable.database.model.event.EventStatus
import ru.gohasoft.wanderingtable.database.model.event.GameEvent
import ru.gohasoft.wanderingtable.database.model.event.League
import ru.gohasoft.wanderingtable.database.model.event.TournamentEvent
import ru.gohasoft.wanderingtable.database.repository.ClubTableRepository
import ru.gohasoft.wanderingtable.database.repository.EventRepository
import ru.gohasoft.wanderingtable.database.repository.TableReservationRepository
import java.time.Instant
import java.time.temporal.ChronoUnit

@Service
@Transactional
class ClubTableService(
    private val tables: ClubTableRepository,
    private val events: EventRepository,
    private val reservations: TableReservationRepository,
) {
    @Transactional(readOnly = true)
    fun list(freeOnly: Boolean, startsAt: Instant?, endsAt: Instant?): List<ClubTableResponse> {
        val now = now()
        val start = startsAt ?: now
        validate(start, endsAt)
        val all = tables.findAllByOrderByNameAscIdAsc()
        val ids = all.map { it.id }
        val schedule = overlaps(ids, start, endsAt).groupBy { it.tableId }
        if (freeOnly) return all.filterNot { it.id in schedule }.map { it.toTableResponse(canDelete = false) }
        val reserved = overlaps(ids, now, null).mapTo(mutableSetOf()) { it.tableId }
        val eventIds = schedule.values.flatten().map { it.eventId }.toSet() - MaintenanceEvent.ID
        val titles = events.findAllById(eventIds).associate { it.id.value to it.title }
        return all.map { it.toTableResponse(schedule[it.id].orEmpty(), titles, it.id !in reserved) }
    }

    @Transactional(readOnly = true)
    fun forEvent(event: Event): List<ClubTableResponse> {
        val now = now()
        val assigned = reservations.findByEventId(event.id.value)
            .filter { event.status == EventStatus.FINISHED || it.endsAt?.isAfter(now) != false }
            .associateBy { it.tableId }
        return tables.findAllById(assigned.keys).sortedBy { it.name }.map {
            it.toTableResponse(listOf(assigned.getValue(it.id)), mapOf(event.id.value to event.title))
        }
    }

    @PreAuthorize("hasRole('CLUB_MANAGER')")
    fun create(name: String, description: String) =
        tables.save(ClubTable(name.trim(), description.trim())).toTableResponse()

    @PreAuthorize("hasRole('CLUB_MANAGER')")
    fun delete(id: String) {
        val table = lock(id)
        if (overlaps(listOf(id), now(), null).isNotEmpty()) conflict()
        reservations.deleteByTableId(id)
        tables.delete(table)
    }

    @PreAuthorize("hasRole('CLUB_MANAGER')")
    fun maintain(id: String, startsAt: Instant?, endsAt: Instant?): ClubTableResponse {
        val table = lock(id)
        val now = now()
        val start = startsAt ?: now
        validate(start, endsAt)
        if (endsAt != null && endsAt <= now) invalid()
        if (overlaps(listOf(id), start, endsAt).isNotEmpty()) conflict()
        val booking = reservations.save(TableReservation(id, MaintenanceEvent.ID, start, endsAt))
        return table.toTableResponse(listOf(booking))
    }

    @PreAuthorize("hasRole('CLUB_MANAGER')")
    fun release(id: String, expectedEventId: String, confirmed: Boolean, reservationId: String?): ClubTableResponse {
        val table = lock(id)
        val now = now()
        val active = overlaps(listOf(id), now, null)
        // Older clients may omit the ID only for a single unambiguous reservation.
        val booking = if (reservationId == null) active.singleOrNull() else active.find { it.id == reservationId }
        if (booking == null || booking.eventId != expectedEventId) conflict()
        if (expectedEventId != MaintenanceEvent.ID && !confirmed) {
            throw ResponseStatusException(HttpStatus.CONFLICT, "Confirm release of the event table.")
        }
        close(booking, now)
        return table.toTableResponse(canDelete = active.size == 1)
    }

    fun reserve(event: Event, ids: List<String>) {
        if (ids.isEmpty()) return
        if (ids.any { it.isBlank() } || ids.distinct().size != ids.size) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid table IDs.")
        }
        val (start, end) = interval(event)
        validate(start, end)
        // Lock even empty schedules. A concurrent insert cannot slip between this check and saveAll.
        if (tables.lockAll(ids).size != ids.size || overlaps(ids, start, end).isNotEmpty()) conflict()
        reservations.saveAll(ids.map { TableReservation(it, event.id.value, start, end) })
    }

    fun releaseEvent(id: String) {
        val ids = reservations.findByEventId(id).map { it.tableId }
        if (ids.isEmpty()) return
        tables.lockAll(ids)
        val now = now()
        overlaps(ids, now, null).filter { it.eventId == id }.forEach { close(it, now) }
    }

    private fun close(booking: TableReservation, now: Instant) {
        if (booking.startsAt >= now) reservations.delete(booking)
        else booking.endsAt = now
    }

    /** One-time transfer from the original single-event column, safe on repeated starts. */
    fun migrateLegacyBookings() {
        for (table in tables.findByLegacyEventIdIsNotNullOrderByIdAsc()) {
            val id = table.legacyEventId ?: continue
            if (id == MaintenanceEvent.ID) {
                reservations.save(TableReservation(table.id, id, now(), null))
            } else {
                val event = events.findById(id).orElseThrow()
                if (event.status == EventStatus.PLANNED || event.status == EventStatus.IN_PROGRESS) {
                    val (start, end) = interval(event)
                    reservations.save(TableReservation(table.id, id, start, end))
                }
            }
            table.legacyEventId = null
        }
    }

    private fun interval(event: Event): Pair<Instant, Instant?> = when (event) {
        is GameEvent -> event.startsAt to event.startsAt.plus((event.durationMinutes ?: 90).toLong(), ChronoUnit.MINUTES)
        is TournamentEvent -> event.startsAt to (event.endsAt ?: (event as? League)?.seasonEnd)
        else -> invalid()
    }

    private fun overlaps(ids: Collection<String>, start: Instant, end: Instant?) =
        if (ids.isEmpty()) emptyList() else reservations.overlapping(ids, start, end ?: start, end == null)

    private fun now() = Instant.now().truncatedTo(ChronoUnit.MICROS)

    private fun validate(start: Instant, end: Instant?) {
        if (end != null && end <= start) invalid()
    }

    private fun invalid(): Nothing =
        throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid reservation time range.")

    private fun lock(id: String) = tables.lockAll(listOf(id)).singleOrNull()
        ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "Table not found.")

    private fun conflict(): Nothing =
        throw ResponseStatusException(HttpStatus.CONFLICT, "Table availability has changed.")
}
