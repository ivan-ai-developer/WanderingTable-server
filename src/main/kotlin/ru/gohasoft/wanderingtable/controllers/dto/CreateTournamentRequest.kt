package ru.gohasoft.wanderingtable.controllers.dto

import jakarta.validation.constraints.DecimalMin
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import ru.gohasoft.wanderingtable.database.model.event.SkillLevel
import ru.gohasoft.wanderingtable.service.TournamentKind
import ru.gohasoft.wanderingtable.service.strategy.bracket.BracketStrategyType
import ru.gohasoft.wanderingtable.service.strategy.elimination.EliminationStrategyType
import ru.gohasoft.wanderingtable.service.strategy.league.scoring.LeagueScoringStrategyType
import java.math.BigDecimal
import java.time.Instant

data class CreateTournamentRequest(
    /** SINGLE — обычный турнир, CHAMPIONSHIP — с выбыванием, LEAGUE — на набор очков. */
    val kind: TournamentKind,
    @field:NotBlank(message = "gameId can't be blank.")
    val gameId: String,
    @field:NotBlank(message = "Title can't be blank.")
    @field:Size(max = 200, message = "Title must be at most 200 characters long.")
    val title: String,
    @field:Size(max = 2000, message = "Description must be at most 2000 characters long.")
    val description: String = "",
    val startsAt: Instant,
    val endsAt: Instant? = null,
    @field:DecimalMin(value = "0.0", message = "entryFee must not be negative.")
    val entryFee: BigDecimal = BigDecimal.ZERO,
    val expectedSkillLevel: SkillLevel = SkillLevel.BEGINNER,
    @field:Min(value = 2, message = "minParticipants must be at least 2.")
    val minParticipants: Int,
    @field:Min(value = 2, message = "maxParticipants must be at least 2.")
    val maxParticipants: Int,
    val bracketStrategy: BracketStrategyType = BracketStrategyType.ROUND_ROBIN,
    val eliminationStrategy: EliminationStrategyType = EliminationStrategyType.LOSER_ELIMINATION,
    val scoringStrategy: LeagueScoringStrategyType = LeagueScoringStrategyType.PROGRESSIVE,
    @field:Min(1) val weeklyGameLimit: Int? = null,
    @field:Min(1) val opponentGameLimit: Int? = null,
    @field:Min(1) val minGamesForPrize: Int? = null,
    val organizerPlays: Boolean = true,
    val resultConfirmation: ResultConfirmation = ResultConfirmation.NONE,
    val seasonStart: Instant? = null,
    val seasonEnd: Instant? = null,
    val tableIds: List<String> = emptyList()
)
