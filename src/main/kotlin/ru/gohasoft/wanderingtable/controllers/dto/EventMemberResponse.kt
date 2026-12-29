package ru.gohasoft.wanderingtable.controllers.dto

data class EventMemberResponse(
    val id: String,
    val name: String,
    val wins: Long,
    val gameWins: Long,
    val gamePlays: Long,
    val hasAvatar: Boolean
)
