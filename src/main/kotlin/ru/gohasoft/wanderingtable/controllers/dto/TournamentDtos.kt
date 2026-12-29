package ru.gohasoft.wanderingtable.controllers.dto

import ru.gohasoft.wanderingtable.database.model.event.Championship
import ru.gohasoft.wanderingtable.database.model.event.League
import ru.gohasoft.wanderingtable.database.model.event.SingleTournament
import ru.gohasoft.wanderingtable.database.model.event.TournamentEvent
import ru.gohasoft.wanderingtable.service.ChampionshipStandingView

fun TournamentEvent.toTournamentResponse(
    participants: List<String>? = null,
    tables: List<ClubTableResponse>? = null,
) = TournamentResponse(
    event = toResponse(participants, tables),
    startsAt = startsAt,
    endsAt = endsAt,
    entryFee = entryFee,
    expectedSkillLevel = expectedSkillLevel,
    bracketStrategy = when (this) {
        is SingleTournament -> bracketStrategy
        is Championship -> bracketStrategy
        else -> null
    },
    eliminationStrategy = (this as? Championship)?.eliminationStrategy,
    currentRound = (this as? Championship)?.currentRound,
    scoringStrategy = (this as? League)?.scoringStrategy,
    weeklyGameLimit = (this as? League)?.weeklyGameLimit,
    opponentGameLimit = (this as? League)?.opponentGameLimit,
    minGamesForPrize = (this as? League)?.minGamesForPrize,
    organizerPlays = if (this is League) organizerPlays ?: true else null,
    resultConfirmation = if (this is League) ResultConfirmation.NONE else null,
    seasonStart = (this as? League)?.seasonStart,
    seasonEnd = (this as? League)?.seasonEnd
)

fun ChampionshipStandingView.toResponse() = ChampionshipStandingResponse(
    userId = userId,
    eliminatedAtRound = eliminatedAtRound,
    stillIn = stillIn
)
