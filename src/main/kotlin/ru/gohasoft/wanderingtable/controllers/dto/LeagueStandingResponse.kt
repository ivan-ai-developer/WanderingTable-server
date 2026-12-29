package ru.gohasoft.wanderingtable.controllers.dto

data class LeagueStandingResponse(
    val userId: String,
    val points: Int,
    val level: Int?,
    val rank: Int?,
    val prizeRank: Int?,
    val gamesPlayed: Int,
    val countedGames: Int,
    val weeklyGamesUsed: Int,
    val pointsToNextLevel: Int?,
    val winPoints: Int,
    val eligibleForPrize: Boolean
)
