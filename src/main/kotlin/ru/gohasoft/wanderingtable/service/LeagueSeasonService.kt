package ru.gohasoft.wanderingtable.service

import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.server.ResponseStatusException
import ru.gohasoft.wanderingtable.database.model.ObjectId
import ru.gohasoft.wanderingtable.database.model.event.EventStatus
import ru.gohasoft.wanderingtable.database.model.event.League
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

        if (now >= end.plusSeconds(LeagueService.GRACE_SECONDS)) {
            finish(league)
        } else {
            cancelGames(id, includeStarted = false)
        }
    }

    /** Both callers hold the season lock in the same transaction as game settlement. */
    internal fun finish(league: League) {
        val id = league.id.value
        if (events.tryTransition(id, listOf(league.status.name), EventStatus.FINISHED.name) != 1) {
            throw ResponseStatusException(HttpStatus.CONFLICT, "League already closed.")
        }
        cancelGames(id, includeStarted = true)
        tables.releaseEvent(id)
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
