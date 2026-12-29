package ru.gohasoft.wanderingtable.controllers.dto

import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import java.time.Instant

data class CreateRegularGameRequest(
    @field:NotBlank(message = "gameId can't be blank.")
    val gameId: String,
    @field:NotBlank(message = "Title can't be blank.")
    @field:Size(max = 200, message = "Title must be at most 200 characters long.")
    val title: String,
    @field:Size(max = 2000, message = "Description must be at most 2000 characters long.")
    val description: String? = null,
    val startsAt: Instant,
    @field:Min(value = 1, message = "durationMinutes must be at least 1.")
    val durationMinutes: Int? = null,
    @field:Min(value = 1, message = "minParticipants must be at least 1.")
    val minParticipants: Int,
    @field:Min(value = 1, message = "maxParticipants must be at least 1.")
    val maxParticipants: Int,
    @field:jakarta.validation.constraints.Null(message = "Use tableIds to book club tables.")
    val tableNumber: Int? = null,
    val tableIds: List<String> = emptyList()
)
