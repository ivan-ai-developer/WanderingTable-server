package ru.gohasoft.wanderingtable.service.strategy.league.scoring.impl

import org.springframework.stereotype.Component
import ru.gohasoft.wanderingtable.database.model.result.Outcome
import ru.gohasoft.wanderingtable.service.strategy.league.scoring.LeagueScoringStrategy
import ru.gohasoft.wanderingtable.service.strategy.league.scoring.LeagueScoringStrategyType

@Component
class ClassicScoringStrategy : LeagueScoringStrategy {
    override val type = LeagueScoringStrategyType.CLASSIC

    override fun levelFor(points: Int) = 1

    override fun pointsFor(outcome: Outcome, level: Int) = when (outcome) {
        Outcome.WIN -> 3
        Outcome.DRAW -> 1
        Outcome.LOSS, Outcome.UNDEFINED -> 0
    }
}
