package ru.gohasoft.wanderingtable.service

import org.springframework.context.ApplicationEventPublisher
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.http.HttpStatus
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.server.ResponseStatusException
import ru.gohasoft.wanderingtable.database.model.ObjectId
import ru.gohasoft.wanderingtable.database.model.Role
import ru.gohasoft.wanderingtable.database.model.event.Event
import ru.gohasoft.wanderingtable.database.model.event.EventParticipant
import ru.gohasoft.wanderingtable.database.model.event.EventStatus
import ru.gohasoft.wanderingtable.database.model.event.RegularGame
import ru.gohasoft.wanderingtable.database.model.event.League
import ru.gohasoft.wanderingtable.database.model.nowTruncated
import ru.gohasoft.wanderingtable.database.repository.EventParticipantRepository
import ru.gohasoft.wanderingtable.database.repository.EventRepository
import kotlin.jvm.optionals.getOrNull

/**
 * Жизненный цикл событий и состав участников — общее для партий и турнирных событий.
 */
@Service
class EventService(
    private val leagues: LeagueService,
    private val seasons: LeagueSeasonService,
    private val clubTables: ClubTableService,
    private val eventRepository: EventRepository,
    private val eventParticipantRepository: EventParticipantRepository,
    private val userService: UserService,
    private val publisher: ApplicationEventPublisher,
) {

    fun requireById(eventId: ObjectId): Event =
        eventRepository.findById(eventId.value).getOrNull()
            ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "Event not found.")

    fun participantIds(eventId: ObjectId): List<String> =
        eventParticipantRepository.findUserIdsByEventId(eventId.value)

    fun list(status: EventStatus?, gameId: String?, pageable: Pageable): Page<Event> = when {
        status != null && gameId != null ->
            eventRepository.findByStatusAndGameId(status, gameId, pageable)
        status != null -> eventRepository.findByStatus(status, pageable)
        gameId != null -> eventRepository.findByGameId(gameId, pageable)
        else -> eventRepository.findAll(pageable)
    }

    /**
     * Вступление в событие.
     *
     * Порядок шагов важен: проверка «уже участник» идёт до занятия места, чтобы повторный
     * запрос не расходовал слот; уникальный индекс `uk_event_participants_event_user`
     * остаётся последним рубежом на случай гонки двух одновременных вступлений.
     */
    @PreAuthorize("hasRole('PLAYER')")
    @Transactional
    fun join(userId: ObjectId, eventId: ObjectId): Event {
        val league = leagues.lock(eventId)
        val event = requireById(eventId)
        if (event is League) {
            leagues.requireRegistration(event)
        } else if (event.status != EventStatus.PLANNED) {
            throw ResponseStatusException(
                HttpStatus.CONFLICT,
                "Event is not accepting participants (status=${event.status})."
            )
        }
        if (eventParticipantRepository.existsByEventIdAndUserId(eventId.value, userId.value)) {
            throw ResponseStatusException(HttpStatus.CONFLICT, "Already joined this event.")
        }

        if (league != null && event !is League) {
            leagues.requireActive(league)
            leagues.requireMember(league, userId)
            leagues.checkPairs(league, participantIds(eventId) + userId.value)
        }
        if (eventRepository.tryReserveSeat(eventId.value, event.status.name) == 0) {
            throw ResponseStatusException(
                HttpStatus.CONFLICT,
                "No seats left or the event is no longer accepting participants."
            )
        }

        try {
            eventParticipantRepository.saveAndFlush(
                EventParticipant(eventId = eventId, userId = userId)
            )
        } catch (e: DataIntegrityViolationException) {
            // Гонка двойного вступления: занятое место освобождается откатом транзакции.
            throw ResponseStatusException(HttpStatus.CONFLICT, "Already joined this event.")
        }

        val joined = requireById(eventId)
        if (joined is RegularGame) {
            publisher.publishEvent(
                ParticipantJoinedPushNotification(
                    eventId = joined.id.value,
                    title = joined.title,
                    gameId = joined.gameId.value,
                    recipientIds = (participantIds(eventId) + joined.creatorId.value)
                        .filterNot { it == userId.value }
                        .distinct(),
                )
            )
        }
        return joined
    }

    @Transactional
    fun finishLeague(actorId: ObjectId, eventId: ObjectId): League {
        val league = leagues.lock(eventId)?.takeIf { it.id == eventId }
            ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "League not found.")
        requireCreatorOrClubManager(actorId, league)
        if (league.status != EventStatus.IN_PROGRESS) {
            throw ResponseStatusException(HttpStatus.CONFLICT, "League is not running.")
        }

        // Preserve the original deadline if the organizer closes during the grace period.
        val now = nowTruncated()
        val end = league.seasonEnd ?: league.endsAt
        if (end == null || now < end) {
            league.seasonEnd = now
            league.endsAt = now
        }
        seasons.finish(league)
        return requireById(eventId) as League
    }

    @Transactional
    fun leave(userId: ObjectId, eventId: ObjectId) {
        leagues.lock(eventId)
        val event = requireById(eventId)
        if (event.status != EventStatus.PLANNED) {
            throw ResponseStatusException(
                HttpStatus.CONFLICT,
                "Cannot leave an event that has already started."
            )
        }
        if (event.creatorId == userId) {
            throw ResponseStatusException(
                HttpStatus.CONFLICT,
                "The creator cannot leave their own event; cancel it instead."
            )
        }
        if (eventParticipantRepository.removeParticipant(eventId.value, userId.value) == 0) {
            throw ResponseStatusException(HttpStatus.NOT_FOUND, "Not a participant of this event.")
        }
        eventRepository.releaseSeat(eventId.value)
    }

    @Transactional
    fun start(actorId: ObjectId, eventId: ObjectId): Event {
        val league = leagues.lock(eventId)
        val event = requireById(eventId)
        requireCreatorOrClubManager(actorId, event)
        if (event.status != EventStatus.PLANNED) {
            throw ResponseStatusException(HttpStatus.CONFLICT, "Event is not in PLANNED state.")
        }
        if (event is League) {
            leagues.requireRegistration(event)
            if (nowTruncated() < (event.seasonStart ?: event.startsAt)) {
                throw ResponseStatusException(HttpStatus.CONFLICT, "LEAGUE_NOT_STARTED")
            }
        }
        if (event.participantsCount < event.minParticipants) {
            throw ResponseStatusException(
                HttpStatus.CONFLICT,
                "Not enough participants: ${event.participantsCount} of ${event.minParticipants}."
            )
        }
        if (league != null && event !is League) {
            leagues.reserve(league, eventId.value, participantIds(eventId))
        }
        if (eventRepository.tryTransition(
                eventId.value,
                listOf(EventStatus.PLANNED.name),
                EventStatus.IN_PROGRESS.name
            ) == 0
        ) {
            throw ResponseStatusException(HttpStatus.CONFLICT, "Event is not in PLANNED state.")
        }
        return requireById(eventId)
    }

    @Transactional
    fun cancel(actorId: ObjectId, eventId: ObjectId): Event {
        val league = leagues.lock(eventId)
        val event = requireById(eventId)
        requireCreatorOrClubManager(actorId, event)
        if (eventRepository.tryTransition(
                eventId.value,
                listOf(EventStatus.PLANNED.name, EventStatus.IN_PROGRESS.name),
                EventStatus.CANCELLED.name
            ) == 0
        ) {
            throw ResponseStatusException(
                HttpStatus.CONFLICT,
                "Event cannot be cancelled (status=${event.status})."
            )
        }
        if (event is League) {
            seasons.cancelGames(event.id.value, includeStarted = true)
        } else if (league != null) {
            leagues.release(eventId.value)
        }
        clubTables.releaseEvent(eventId.value)
        return requireById(eventId)
    }

    fun requireCreatorOrClubManager(actorId: ObjectId, event: Event) {
        if (event.creatorId == actorId) return
        if (userService.requireById(actorId).hasRole(Role.CLUB_MANAGER)) return
        throw ResponseStatusException(HttpStatus.FORBIDDEN, "Not allowed to manage this event.")
    }
}
