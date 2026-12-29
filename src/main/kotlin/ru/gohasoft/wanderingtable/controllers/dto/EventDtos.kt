package ru.gohasoft.wanderingtable.controllers.dto

import ru.gohasoft.wanderingtable.database.model.event.Event
import ru.gohasoft.wanderingtable.database.model.event.GameEvent

fun Event.toResponse(
    participants: List<String>? = null,
    tables: List<ClubTableResponse>? = null,
) = EventResponse(
    tables = tables,
    id = id.value,
    type = eventType,
    title = title,
    description = description,
    gameId = gameId.value,
    creatorId = creatorId.value,
    status = status,
    minParticipants = minParticipants,
    maxParticipants = maxParticipants,
    participantsCount = participantsCount,
    createdAt = createdAt,
    startsAt = (this as? GameEvent)?.startsAt,
    durationMinutes = (this as? GameEvent)?.durationMinutes,
    tableNumber = (this as? ru.gohasoft.wanderingtable.database.model.event.RegularGame)?.tableNumber,
    participants = participants
)
