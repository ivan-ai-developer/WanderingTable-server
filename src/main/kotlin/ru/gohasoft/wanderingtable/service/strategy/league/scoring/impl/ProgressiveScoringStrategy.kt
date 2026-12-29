package ru.gohasoft.wanderingtable.service.strategy.league.scoring.impl

import org.springframework.stereotype.Component
import ru.gohasoft.wanderingtable.database.model.result.Outcome
import ru.gohasoft.wanderingtable.service.strategy.league.scoring.LeagueScoringStrategy
import ru.gohasoft.wanderingtable.service.strategy.league.scoring.LeagueScoringStrategyType

@Component
class ProgressiveScoringStrategy : LeagueScoringStrategy {
    override val type = LeagueScoringStrategyType.PROGRESSIVE

    override fun levelFor(points: Int) = (1 + points / 10).coerceIn(1, 5)

    override fun pointsFor(outcome: Outcome, level: Int) = when (outcome) {
        Outcome.WIN -> 7 - level.coerceIn(1, 5)
        Outcome.DRAW -> 1
        Outcome.LOSS, Outcome.UNDEFINED -> 0
    }
}
