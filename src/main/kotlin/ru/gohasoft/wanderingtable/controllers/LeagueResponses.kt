package ru.gohasoft.wanderingtable.controllers

import org.springframework.data.domain.Page
import org.springframework.stereotype.Component
import ru.gohasoft.wanderingtable.controllers.dto.EventResponse
import ru.gohasoft.wanderingtable.controllers.dto.LeagueResultResponse
import ru.gohasoft.wanderingtable.controllers.dto.PageResponse
import ru.gohasoft.wanderingtable.controllers.dto.toResponse
import ru.gohasoft.wanderingtable.controllers.utils.getCurrentObjectId
import ru.gohasoft.wanderingtable.database.model.event.Event
import ru.gohasoft.wanderingtable.database.model.event.EventStatus
import ru.gohasoft.wanderingtable.database.model.event.LeagueEntry
import ru.gohasoft.wanderingtable.database.model.event.TournamentGame
import ru.gohasoft.wanderingtable.database.model.nowTruncated
import ru.gohasoft.wanderingtable.database.repository.LeagueEntryRepository
import ru.gohasoft.wanderingtable.database.repository.LeagueRepository
import ru.gohasoft.wanderingtable.service.LeagueService
import ru.gohasoft.wanderingtable.service.strategy.league.scoring.LeagueScoringStrategyRegistry
import ru.gohasoft.wanderingtable.service.strategy.league.scoring.LeagueScoringStrategyType

@Component
class LeagueResponses(
    private val leagues: LeagueRepository,
    private val entries: LeagueEntryRepository,
    private val rules: LeagueService,
    private val strategies: LeagueScoringStrategyRegistry
) {
    fun page(events: Page<out Event>): PageResponse<EventResponse> =
        PageResponse(list(events.content), events.number, events.size, events.totalElements, events.totalPages)

    fun one(event: Event, base: EventResponse = event.toResponse()): EventResponse {
        if (event !is TournamentGame) return base
        val league = leagues.findById(event.tournamentEventId.value).orElse(null) ?: return base
        return base.copy(
            leagueId = league.id.value, leagueTitle = league.title,
            leagueResults = entries.findByGameEventId(event.id.value).map { it.result() },
            weeklyLimitReached = if (event.status == EventStatus.PLANNED) {
                getCurrentObjectId().value in rules.exhausted(league, nowTruncated())
            } else null
        )
    }

    fun list(events: List<Event>): List<EventResponse> {
        val games = events.filterIsInstance<TournamentGame>()
        if (games.isEmpty()) return events.map { it.toResponse() }
        val parents = leagues.findAllById(games.map { it.tournamentEventId.value }.distinct())
            .associateBy { it.id }
        val results = entries.findByGameEventIdIn(games.map { it.id.value }).groupBy { it.gameEventId }
        return events.map { event ->
            val league = (event as? TournamentGame)?.let { parents[it.tournamentEventId] }
            if (league == null) event.toResponse() else event.toResponse().copy(
                leagueId = league.id.value, leagueTitle = league.title,
                leagueResults = results[event.id.value].orEmpty().map { it.result() }
            )
        }
    }

    private fun LeagueEntry.result(): LeagueResultResponse {
        val before = pointsBefore
        val after = pointsAfter
        val scale = strategies.resolve(LeagueScoringStrategyType.valueOf(strategy))
        return LeagueResultResponse(
            userId, startedAt, strategy, counted, if (counted) null else "WEEKLY_LIMIT", outcome,
            before, after, if (before != null && after != null) after - before else null,
            levelBefore, levelAfter,
            if (after != null && scale.levelFor(after + 10) > scale.levelFor(after)) 10 - after % 10 else null
        )
    }
}
