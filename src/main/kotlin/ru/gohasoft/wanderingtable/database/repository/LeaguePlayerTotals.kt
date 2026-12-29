package ru.gohasoft.wanderingtable.database.repository

interface LeaguePlayerTotals {
    val player: String
    val played: Int
    val counted: Int
    val weekly: Int
}
