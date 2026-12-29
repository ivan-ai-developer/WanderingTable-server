package ru.gohasoft.wanderingtable.controllers.dto

import ru.gohasoft.wanderingtable.database.model.event.SkillLevel
import ru.gohasoft.wanderingtable.service.strategy.bracket.BracketStrategyType
import ru.gohasoft.wanderingtable.service.strategy.elimination.EliminationStrategyType
import ru.gohasoft.wanderingtable.service.strategy.league.scoring.LeagueScoringStrategyType
import java.math.BigDecimal
import java.time.Instant

/** Ответ по турнирному событию: общие поля [EventResponse] плюс специфика соревнования. */
data class TournamentResponse(
    val event: EventResponse,
    val startsAt: Instant,
    val endsAt: Instant?,
    val entryFee: BigDecimal,
    val expectedSkillLevel: SkillLevel,
    val bracketStrategy: BracketStrategyType? = null,
    val eliminationStrategy: EliminationStrategyType? = null,
    val currentRound: Int? = null,
    val scoringStrategy: LeagueScoringStrategyType? = null,
    val weeklyGameLimit: Int? = null,
    val opponentGameLimit: Int? = null,
    val minGamesForPrize: Int? = null,
    val organizerPlays: Boolean? = null,
    val resultConfirmation: ResultConfirmation? = null,
    val seasonStart: Instant? = null,
    val seasonEnd: Instant? = null
)
