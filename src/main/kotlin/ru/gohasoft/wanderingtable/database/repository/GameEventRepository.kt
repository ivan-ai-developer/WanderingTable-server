package ru.gohasoft.wanderingtable.database.repository

import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import ru.gohasoft.wanderingtable.database.model.event.EventStatus
import ru.gohasoft.wanderingtable.database.model.event.GameEvent
import java.time.Instant

interface GameEventRepository : JpaRepository<GameEvent, String> {

    @Query(
        value = """
            select e.id from events e
            join game_events ge on ge.id = e.id
            join regular_games rg on rg.id = e.id
            where e.status = 'PLANNED' and ge.starts_at > :now and ge.starts_at < :before
            order by ge.starts_at, e.id
        """,
        nativeQuery = true,
    )
    fun findReminderCandidateIds(
        @Param("now") now: Instant,
        @Param("before") before: Instant,
    ): List<String>


    /**
     * История партий игрока: и клубные, и турнирные, поскольку оба типа — наследники
     * `GameEvent` и лежат в одной таблице `game_events`.
     */
    @Query(
        """
        select ge from GameEvent ge
         where (:status is null or ge.status = :status)
           and ge.id in (
            select p.eventId from EventParticipant p where p.userId = :userId
         )
        """
    )
    fun findByParticipant(
        @Param("userId") userId: String,
        @Param("status") status: EventStatus?,
        pageable: Pageable
    ): Page<GameEvent>
}
