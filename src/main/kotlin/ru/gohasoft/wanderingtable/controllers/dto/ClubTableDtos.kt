package ru.gohasoft.wanderingtable.controllers.dto

import java.time.Instant
import ru.gohasoft.wanderingtable.database.model.TableReservation
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import ru.gohasoft.wanderingtable.database.model.ClubTable
import ru.gohasoft.wanderingtable.database.model.MaintenanceEvent

data class CreateClubTableRequest(
    @field:NotBlank @field:Size(max = 100) val name: String,
    @field:Size(max = 1000) val description: String = "",
)

data class MaintenanceRequest(val startsAt: Instant? = null, val endsAt: Instant? = null)

data class ReleaseClubTableRequest(
    @field:NotBlank val expectedEventId: String,
    val confirmed: Boolean = false,
    val reservationId: String? = null,
)

data class ReservationResponse(
    val id: String,
    val eventId: String,
    val eventTitle: String?,
    val startsAt: Instant,
    val endsAt: Instant?,
    val maintenance: Boolean,
)

data class ClubTableResponse(
    val id: String,
    val name: String,
    val description: String,
    val reservations: List<ReservationResponse>,
    val canDelete: Boolean,
) {
    // Older clients show a single entry when they do not supply a time range.
    val eventId get() = reservations.firstOrNull()?.eventId
    val eventTitle get() = reservations.firstOrNull()?.eventTitle
    val maintenance get() = reservations.firstOrNull()?.maintenance == true
}

fun ClubTable.toTableResponse(
    bookings: List<TableReservation> = emptyList(),
    titles: Map<String, String> = emptyMap(),
    canDelete: Boolean = bookings.isEmpty(),
) = ClubTableResponse(
    id, name, description,
    bookings.map {
        val maintenance = it.eventId == MaintenanceEvent.ID
        ReservationResponse(
            it.id, it.eventId, if (maintenance) MaintenanceEvent.TITLE else titles[it.eventId],
            it.startsAt, it.endsAt, maintenance,
        )
    },
    canDelete,
)
