package ru.gohasoft.wanderingtable.database.repository

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import ru.gohasoft.wanderingtable.database.model.event.LeagueEntry
import java.time.LocalDate

interface LeagueEntryRepository : JpaRepository<LeagueEntry, String> {
    fun findByGameEventIdIn(ids: Collection<String>): List<LeagueEntry>
    fun findByGameEventId(gameEventId: String): List<LeagueEntry>
    fun deleteByGameEventId(gameEventId: String)

    // Finished games also cover seasons played before per-game entries existed.
    @Query("""
        with completed as (
            select r.user_id, count(*) as played,
                   count(*) filter (where coalesce(e.counted, true)) as counted
            from tournament_games g join game_results r on r.game_event_id = g.id
            left join league_entries e on e.game_event_id = g.id and e.user_id = r.user_id
            where g.tournament_event_id = :leagueId
            group by r.user_id
        ), reserved as (
            select user_id, count(*) as weekly from league_entries
            where league_id = :leagueId and week_start = :week and counted
            group by user_id
        )
        select user_id as player, cast(coalesce(played, 0) as integer) as played,
               cast(coalesce(counted, 0) as integer) as counted,
               cast(coalesce(weekly, 0) as integer) as weekly
        from completed full join reserved using (user_id)
    """, nativeQuery = true)
    fun totals(leagueId: String, week: LocalDate): List<LeaguePlayerTotals>

    @Query("""
        select e.userId from LeagueEntry e
        where e.leagueId = :leagueId and e.weekStart = :week and e.counted = true
        group by e.userId having count(e) >= :limit
    """)
    fun exhausted(leagueId: String, week: LocalDate, limit: Long): Set<String>

    @Query("""
        select count(*) > 0 from (
            select a.user_id, b.user_id from league_entries a
            join league_entries b on a.game_event_id = b.game_event_id and a.user_id < b.user_id
            where a.league_id = :leagueId and a.user_id in (:players) and b.user_id in (:players)
            group by a.user_id, b.user_id having count(*) >= :limit
        ) full_pairs
    """, nativeQuery = true)
    fun hasExhaustedPair(leagueId: String, players: Collection<String>, limit: Int): Boolean
}
