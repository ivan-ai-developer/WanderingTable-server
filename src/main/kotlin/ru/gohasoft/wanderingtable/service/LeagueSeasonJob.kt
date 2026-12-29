package ru.gohasoft.wanderingtable.service

import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import ru.gohasoft.wanderingtable.database.model.nowTruncated
import ru.gohasoft.wanderingtable.database.repository.LeagueRepository

@Component
class LeagueSeasonJob(
    private val leagues: LeagueRepository,
    private val seasons: LeagueSeasonService
) {
    @Scheduled(fixedDelay = 60000)
    fun closeExpired() {
        leagues.expired(nowTruncated()).forEach(seasons::closeIfDue)
    }
}
