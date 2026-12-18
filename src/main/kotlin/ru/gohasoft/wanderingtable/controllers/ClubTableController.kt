package ru.gohasoft.wanderingtable.controllers

import jakarta.validation.Valid
import java.time.Instant
import ru.gohasoft.wanderingtable.controllers.dto.MaintenanceRequest
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import ru.gohasoft.wanderingtable.controllers.dto.CreateClubTableRequest
import ru.gohasoft.wanderingtable.controllers.dto.ReleaseClubTableRequest
import ru.gohasoft.wanderingtable.service.ClubTableService

@RestController
@RequestMapping("/tables")
class ClubTableController(private val tables: ClubTableService) {
    @GetMapping
    fun list(
        @RequestParam(defaultValue = "false") freeOnly: Boolean,
        @RequestParam(required = false) startsAt: Instant?,
        @RequestParam(required = false) endsAt: Instant?,
    ) = tables.list(freeOnly, startsAt, endsAt)

    @PostMapping
    fun create(@Valid @RequestBody body: CreateClubTableRequest) =
        tables.create(body.name, body.description)

    @PostMapping("/{id}/maintenance")
    fun maintain(@PathVariable id: String, @RequestBody(required = false) body: MaintenanceRequest?) =
        tables.maintain(id, body?.startsAt, body?.endsAt)

    @PostMapping("/{id}/release")
    fun release(@PathVariable id: String, @Valid @RequestBody body: ReleaseClubTableRequest) =
        tables.release(id, body.expectedEventId, body.confirmed, body.reservationId)

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(@PathVariable id: String) = tables.delete(id)
}
