package ru.gohasoft.wanderingtable.service

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import ru.gohasoft.wanderingtable.database.model.ObjectId
import ru.gohasoft.wanderingtable.database.model.event.EventStatus
import ru.gohasoft.wanderingtable.database.model.nowTruncated
import ru.gohasoft.wanderingtable.database.repository.EventRepository
import ru.gohasoft.wanderingtable.database.repository.TournamentGameRepository

@Service
class LeagueSeasonService(
    private val leagues: LeagueService,
    private val games: TournamentGameRepository,
    private val events: EventRepository,
    private val tables: ClubTableService
) {
    @Transactional
    fun closeIfDue(id: String) {
        val league = leagues.lock(ObjectId(id)) ?: return
        val end = league.seasonEnd ?: league.endsAt ?: return
        val now = nowTruncated()
        if (now < end || league.status !in listOf(EventStatus.PLANNED, EventStatus.IN_PROGRESS)) return

        val final = now >= end.plusSeconds(LeagueService.GRACE_SECONDS)
        cancelGames(id, includeStarted = final)
        if (final) {
            events.tryTransition(id, listOf(league.status.name), EventStatus.FINISHED.name)
            tables.releaseEvent(id)
        }
    }

    fun cancelGames(id: String, includeStarted: Boolean) {
        val statuses = mutableListOf(EventStatus.PLANNED)
        if (includeStarted) statuses.add(EventStatus.IN_PROGRESS)
        games.findByTournamentEventIdAndStatusIn(id, statuses).forEach { game ->
            val gameId = game.id.value
            if (events.tryTransition(gameId, listOf(game.status.name), EventStatus.CANCELLED.name) == 1) {
                leagues.release(gameId)
                tables.releaseEvent(gameId)
            }
        }
    }
}
