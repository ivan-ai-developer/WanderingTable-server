package ru.gohasoft.wanderingtable.controllers.dto

data class ChampionshipStandingResponse(
    val userId: String,
    val eliminatedAtRound: Int?,
    val stillIn: Boolean
)
