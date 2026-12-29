package ru.gohasoft.wanderingtable.controllers.dto

import ru.gohasoft.wanderingtable.database.model.event.EventStatus
import ru.gohasoft.wanderingtable.database.model.event.GameEvent
import java.time.Instant

/**
 * Единый ответ для всех типов событий с дискриминатором [type].
 *
 * Поля, специфичные для подтипов, нулевые для остальных. Плоская структура выбрана
 * сознательно: полиморфный JSON потребовал бы от Android-клиента иерархии моделей,
 * а перечень подтипов ещё будет расширяться.
 */
data class EventResponse(
    val id: String,
    val type: String,
    val title: String,
    val description: String,
    val gameId: String,
    val creatorId: String,
    val status: EventStatus,
    val minParticipants: Int,
    val maxParticipants: Int,
    val participantsCount: Int,
    val createdAt: Instant,
    /** Только для партий (`GameEvent`). */
    val startsAt: Instant? = null,
    /** Только для партий (`GameEvent`). */
    val durationMinutes: Int? = null,
    /** Заполняется только при запросе одного события. */
    val participants: List<String>? = null,
    val tableNumber: Int? = null,
    val tables: List<ClubTableResponse>? = null,
    val members: List<EventMemberResponse>? = null,
    val leagueId: String? = null,
    val leagueTitle: String? = null,
    val leagueResults: List<LeagueResultResponse>? = null,
    val weeklyLimitReached: Boolean? = null
)
