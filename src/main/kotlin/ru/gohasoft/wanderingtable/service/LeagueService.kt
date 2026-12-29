package ru.gohasoft.wanderingtable.service

import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.server.ResponseStatusException
import ru.gohasoft.wanderingtable.controllers.dto.LeagueStandingResponse
import ru.gohasoft.wanderingtable.database.model.ObjectId
import ru.gohasoft.wanderingtable.database.model.event.EventStatus
import ru.gohasoft.wanderingtable.database.model.event.League
import ru.gohasoft.wanderingtable.database.model.event.LeagueEntry
import ru.gohasoft.wanderingtable.database.model.nowTruncated
import ru.gohasoft.wanderingtable.database.model.result.GameResult
import ru.gohasoft.wanderingtable.database.model.result.Outcome
import ru.gohasoft.wanderingtable.database.repository.EventParticipantRepository
import ru.gohasoft.wanderingtable.database.repository.LeagueEntryRepository
import ru.gohasoft.wanderingtable.database.repository.LeagueRepository
import ru.gohasoft.wanderingtable.database.repository.LeagueStandingRepository
import ru.gohasoft.wanderingtable.service.strategy.league.scoring.LeagueScoringStrategyRegistry
import ru.gohasoft.wanderingtable.service.strategy.league.scoring.LeagueScoringStrategyType
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

@Service
class LeagueService(
    private val leagues: LeagueRepository,
    private val members: EventParticipantRepository,
    private val entries: LeagueEntryRepository,
    private val standings: LeagueStandingRepository,
    private val strategies: LeagueScoringStrategyRegistry,
    @Value("\${app.league.zone:\${app.push.reminders.zone:Europe/Moscow}}") private val zone: ZoneId
) {
    /** Called first in each write transaction, including mutations of a child game. */
    fun lock(id: ObjectId): League? = leagues.lockParent(id.value)?.let { leagues.findById(it).orElseThrow() }

    fun requireMember(league: League, user: ObjectId) {
        if (!members.existsByEventIdAndUserId(league.id.value, user.value)) {
            throw ResponseStatusException(HttpStatus.FORBIDDEN, "LEAGUE_MEMBERSHIP_REQUIRED")
        }
    }

    fun requireRegistration(league: League, now: Instant = nowTruncated()) {
        if (league.status !in listOf(EventStatus.PLANNED, EventStatus.IN_PROGRESS) ||
            (league.seasonEnd ?: league.endsAt)?.let { now >= it } == true
        ) conflict("LEAGUE_CLOSED")
    }

    fun requireActive(league: League, now: Instant = nowTruncated()) {
        requireRegistration(league, now)
        if (league.status != EventStatus.IN_PROGRESS || now < (league.seasonStart ?: league.startsAt)) {
            conflict("LEAGUE_NOT_STARTED")
        }
    }

    fun requireFinish(league: League, now: Instant = nowTruncated()) {
        if (league.status != EventStatus.IN_PROGRESS ||
            (league.seasonEnd ?: league.endsAt)?.let { now >= it.plusSeconds(GRACE_SECONDS) } == true
        ) conflict("LEAGUE_CLOSED")
    }

    fun checkPairs(league: League, players: Collection<String>) {
        val limit = league.opponentGameLimit ?: return
        if (players.size > 1 && entries.hasExhaustedPair(league.id.value, players, limit)) {
            conflict("LEAGUE_OPPONENT_LIMIT")
        }
    }

    fun week(now: Instant): LocalDate = now.atZone(zone).toLocalDate()
        .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

    fun exhausted(league: League, now: Instant): Set<String> =
        league.weeklyGameLimit?.let { entries.exhausted(league.id.value, week(now), it.toLong()) }.orEmpty()

    fun reserve(league: League, gameId: String, players: List<String>) {
        val now = nowTruncated()
        requireActive(league, now)
        if (!members.findUserIdsByEventId(league.id.value).toSet().containsAll(players)) {
            conflict("LEAGUE_MEMBERSHIP_REQUIRED")
        }
        checkPairs(league, players)
        val excluded = exhausted(league, now)
        entries.saveAll(players.map { userId ->
            LeagueEntry(
                leagueId = league.id.value, gameEventId = gameId, userId = userId,
                startedAt = now, weekStart = week(now), counted = userId !in excluded,
                strategy = league.scoringStrategy.name
            )
        })
    }

    fun release(gameId: String) = entries.deleteByGameEventId(gameId)

    @Transactional
    fun awardPoints(league: League, results: List<GameResult>) {
        val id = league.id.value
        val strategy = strategies.resolve(league.scoringStrategy)
        val gameId = results.first().gameEventId.value
        val reserved = entries.findByGameEventId(gameId).associateBy { it.userId }
        val current = standings.findByLeagueIdOrderByPointsDesc(id).associate { it.userId.value to it.points }
        val levels = league.scoringStrategy != LeagueScoringStrategyType.CLASSIC
        val now = nowTruncated()
        results.forEach { result ->
            val player = result.userId.value
            val row = reserved[player] ?: if (league.scoringStrategy == LeagueScoringStrategyType.LEVEL_WEIGHTED) {
                // Older running games had no reservation and no weekly limit.
                LeagueEntry(leagueId = id, gameEventId = gameId, userId = player, startedAt = now,
                    weekStart = week(now), counted = true, strategy = league.scoringStrategy.name)
            } else conflict("LEAGUE_RESERVATION_MISSING")
            val before = current[player] ?: 0
            val level = strategy.levelFor(before)
            val delta = if (row.counted) strategy.pointsFor(result.outcome, level) else 0
            row.outcome = result.outcome.name
            row.pointsBefore = before
            row.pointsAfter = before + delta
            row.levelBefore = level.takeIf { levels }
            row.levelAfter = strategy.levelFor(before + delta).takeIf { levels }
            entries.save(row)
            standings.ensureExists(ObjectId.get().value, id, player)
            if (delta != 0) standings.incrementPoints(id, player, delta)
        }
    }

    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    fun standings(league: League): List<LeagueStandingResponse> {
        val id = league.id.value
        val strategy = strategies.resolve(league.scoringStrategy)
        val totals = standings.findByLeagueIdOrderByPointsDesc(id).associate { it.userId.value to it.points }
        val history = entries.totals(id, week(nowTruncated())).associateBy { it.player }
        val rows = (members.findUserIdsByEventId(id).toSet() + totals.keys).map { player ->
            val points = totals[player] ?: 0
            val games = history[player]
            val counted = games?.counted ?: 0
            val level = strategy.levelFor(points)
            val levels = league.scoringStrategy != LeagueScoringStrategyType.CLASSIC
            LeagueStandingResponse(
                userId = player, points = points, level = level.takeIf { levels },
                rank = null, prizeRank = null, gamesPlayed = games?.played ?: 0, countedGames = counted,
                weeklyGamesUsed = games?.weekly ?: 0,
                pointsToNextLevel = (10 - points % 10).takeIf { strategy.levelFor(points + 10) > level },
                winPoints = strategy.pointsFor(Outcome.WIN, level),
                eligibleForPrize = league.status != EventStatus.CANCELLED && counted >= (league.minGamesForPrize ?: 1)
            )
        }.sortedWith(compareByDescending<LeagueStandingResponse> { it.points }
            .thenByDescending { it.gamesPlayed > 0 }.thenBy { it.userId })
        val ranks = mutableMapOf<Int, Int>()
        val prizes = mutableMapOf<Int, Int>()
        var qualified = 0
        return rows.mapIndexed { index, row ->
            if (row.eligibleForPrize) qualified++
            row.copy(
                rank = if (row.gamesPlayed == 0) null else ranks.getOrPut(row.points) { index + 1 },
                prizeRank = if (row.eligibleForPrize) prizes.getOrPut(row.points) { qualified } else null
            )
        }
    }

    private fun conflict(reason: String): Nothing = throw ResponseStatusException(HttpStatus.CONFLICT, reason)

    companion object {
        const val GRACE_SECONDS = 24 * 60 * 60L
    }
}
