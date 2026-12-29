package ru.gohasoft.wanderingtable.controllers.dto

import java.time.Instant

data class LeagueResultResponse(
    val userId: String,
    val startedAt: Instant,
    val scoringStrategy: String,
    val counted: Boolean,
    val exclusionReason: String?,
    val outcome: String?,
    val pointsBefore: Int?,
    val pointsAfter: Int?,
    val pointsAwarded: Int?,
    val levelBefore: Int?,
    val levelAfter: Int?,
    val pointsToNextLevel: Int?
)
