package ru.gohasoft.wanderingtable.controllers.dto

import jakarta.validation.constraints.Min
import jakarta.validation.constraints.Size
import java.time.Instant

data class CreateLeagueGameRequest(
    @field:jakarta.validation.constraints.Null val participantIds: List<String>? = null,
    @field:Min(2) val maxParticipants: Int,
    @field:Size(max = 2000) val description: String = "",
    val startsAt: Instant,
    @field:Min(value = 1, message = "durationMinutes must be at least 1.")
    val durationMinutes: Int? = null,
    val tableIds: List<String> = emptyList()
)
