package ru.gohasoft.wanderingtable.controllers

import jakarta.validation.Valid
import org.springframework.data.domain.Pageable
import org.springframework.data.domain.Sort
import org.springframework.data.web.PageableDefault
import org.springframework.http.CacheControl
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import ru.gohasoft.wanderingtable.controllers.dto.CreateRegularGameRequest
import ru.gohasoft.wanderingtable.controllers.dto.EventMemberResponse
import ru.gohasoft.wanderingtable.database.repository.UserAvatarRepository
import ru.gohasoft.wanderingtable.database.repository.UserRepository
import ru.gohasoft.wanderingtable.database.repository.GameResultRepository
import ru.gohasoft.wanderingtable.controllers.dto.EventResponse
import ru.gohasoft.wanderingtable.controllers.dto.FinishGameEventRequest
import ru.gohasoft.wanderingtable.controllers.dto.FinishedGameEventResponse
import ru.gohasoft.wanderingtable.controllers.dto.GameResultResponse
import ru.gohasoft.wanderingtable.controllers.dto.PageResponse
import ru.gohasoft.wanderingtable.controllers.dto.toResponse
import ru.gohasoft.wanderingtable.controllers.utils.getCurrentObjectId
import ru.gohasoft.wanderingtable.database.model.ObjectId
import ru.gohasoft.wanderingtable.database.model.event.EventStatus
import ru.gohasoft.wanderingtable.service.ClubTableService
import ru.gohasoft.wanderingtable.service.EventService
import ru.gohasoft.wanderingtable.service.GameEventService

@RestController
@RequestMapping("/events")
class EventController(
    private val leagueResponses: LeagueResponses,
    private val clubTables: ClubTableService,
    private val eventService: EventService,
    private val users: UserRepository,
    private val avatars: UserAvatarRepository,
    private val results: GameResultRepository,
    private val gameEventService: GameEventService
) {

    @PostMapping("/regular-games")
    fun createRegularGame(@Valid @RequestBody body: CreateRegularGameRequest): EventResponse =
        gameEventService.createRegularGame(
            creatorId = getCurrentObjectId(),
            gameId = ObjectId(body.gameId),
            title = body.title,
            description = body.description.orEmpty(),
            startsAt = body.startsAt,
            durationMinutes = body.durationMinutes,
            minParticipants = body.minParticipants,
            tableIds = body.tableIds,
            maxParticipants = body.maxParticipants
        ).let { it.toResponse(tables = clubTables.forEvent(it)) }

    /** Общее расписание клуба: партии и турнирные события вместе. */
    @GetMapping
    fun list(
        @RequestParam(required = false) status: EventStatus?,
        @RequestParam(required = false) gameId: String?,
        @PageableDefault(size = 20, sort = ["createdAt"], direction = Sort.Direction.DESC)
        pageable: Pageable
    ): PageResponse<EventResponse> =
        leagueResponses.page(eventService.list(status, gameId?.takeIf { it.isNotBlank() }, pageable))

    @GetMapping("/{id}")
    fun findById(@PathVariable id: String): EventResponse {
        val eventId = ObjectId(id)
        val event = eventService.requireById(eventId)
        val participants = eventService.participantIds(eventId)
        val ids = participants.toSet() + event.creatorId.value
        val records = results.records(ids, event.gameId.value).associateBy { it.userId }
        val avatarOwners = avatars.findOwnerIds(ids)
        val members = users.findAllById(ids).map { user ->
            val record = records[user.id.value]
            EventMemberResponse(
                user.id.value, user.name, record?.wins ?: 0,
                record?.gameWins ?: 0, record?.gamePlays ?: 0,
                hasAvatar = user.id.value in avatarOwners
            )
        }
        return leagueResponses.one(event, event.toResponse(participants, clubTables.forEvent(event)).copy(members = members))
    }

    @GetMapping("/{id}/members/{userId}/avatar")
    fun memberAvatar(@PathVariable id: String, @PathVariable userId: String): ResponseEntity<ByteArray> {
        val avatar = avatars.findForEvent(id, userId) ?: return ResponseEntity.notFound().build()
        return ResponseEntity.ok()
            .contentType(MediaType.IMAGE_JPEG)
            .cacheControl(CacheControl.noStore())
            .body(avatar.jpeg)
    }

    @PostMapping("/{id}/join")
    fun join(@PathVariable id: String): EventResponse =
        leagueResponses.one(eventService.join(getCurrentObjectId(), ObjectId(id)))

    @DeleteMapping("/{id}/leave")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun leave(@PathVariable id: String) {
        eventService.leave(getCurrentObjectId(), ObjectId(id))
    }

    @PostMapping("/{id}/start")
    fun start(@PathVariable id: String): EventResponse =
        leagueResponses.one(eventService.start(getCurrentObjectId(), ObjectId(id)))

    /** Завершение партии с подведением итогов: исход каждого игрока вычисляет сервер. */
    @PostMapping("/{id}/finish")
    fun finish(
        @PathVariable id: String,
        @Valid @RequestBody body: FinishGameEventRequest
    ): FinishedGameEventResponse {
        val (event, results) = gameEventService.finish(
            actorId = getCurrentObjectId(),
            eventId = ObjectId(id),
            submitted = body.results
        )
        return FinishedGameEventResponse(
            event = leagueResponses.one(event),
            results = results.map { it.toResponse() }
        )
    }

    @GetMapping("/{id}/results")
    fun results(@PathVariable id: String): List<GameResultResponse> =
        gameEventService.resultsOf(ObjectId(id)).map { it.toResponse() }

    /** Отмена события: статус переводится в CANCELLED, история не удаляется. */
    @DeleteMapping("/{id}")
    fun cancel(@PathVariable id: String): EventResponse =
        leagueResponses.one(eventService.cancel(getCurrentObjectId(), ObjectId(id)))
}
