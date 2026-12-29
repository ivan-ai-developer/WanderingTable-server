package ru.gohasoft.wanderingtable.database.repository

import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import ru.gohasoft.wanderingtable.database.model.event.EventStatus
import ru.gohasoft.wanderingtable.database.model.event.League
import java.time.Instant

interface LeagueRepository : JpaRepository<League, String> {
    // All season mutations lock the parent before reading event status or roster.
    @Query("""
        select id from leagues where id = :id or id = (
            select tournament_event_id from tournament_games where id = :id
        ) for update
    """, nativeQuery = true)
    fun lockParent(id: String): String?

    @Query("""
        select l from League l
        where (:status is null or l.status = :status)
          and (:gameId is null or l.gameId = :gameId)
          and (:mine = false or exists (
              select p.id from EventParticipant p where p.eventId = l.id and p.userId = :userId
          ))
          and (:active = false or (l.status = 'IN_PROGRESS'
              and coalesce(l.seasonStart, l.startsAt) <= :now
              and (coalesce(l.seasonEnd, l.endsAt) is null or coalesce(l.seasonEnd, l.endsAt) > :now)))
    """)
    fun listLeagues(status: EventStatus?, gameId: String?, mine: Boolean, userId: String,
                    active: Boolean, now: Instant, pageable: Pageable): Page<League>

    @Query("""
        select l.id from League l where l.status in ('PLANNED','IN_PROGRESS')
        and coalesce(l.seasonEnd, l.endsAt) <= :now
    """)
    fun expired(now: Instant): List<String>
}
