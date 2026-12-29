package ru.gohasoft.wanderingtable.database.model.event

import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Index
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint
import ru.gohasoft.wanderingtable.database.model.ObjectId
import java.time.Instant
import java.time.LocalDate

/** Резерв при старте. При отмене удаляется, при завершении становится записью истории. */
@Entity
@Table(
    name = "league_entries",
    uniqueConstraints = [UniqueConstraint(columnNames = ["game_event_id", "user_id"])],
    indexes = [Index(name = "idx_league_entries_player", columnList = "league_id,user_id,week_start")]
)
class LeagueEntry(
    @Id val id: String = ObjectId.get().value,
    val leagueId: String,
    val gameEventId: String,
    val userId: String,
    val startedAt: Instant,
    val weekStart: LocalDate,
    val counted: Boolean,
    val strategy: String,
    var outcome: String? = null,
    var pointsBefore: Int? = null,
    var pointsAfter: Int? = null,
    var levelBefore: Int? = null,
    var levelAfter: Int? = null
)
