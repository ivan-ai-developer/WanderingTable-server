package ru.gohasoft.wanderingtable.database.model

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Index
import jakarta.persistence.Table

@Entity
@Table(name = "club_tables", indexes = [Index(name = "idx_table_event", columnList = "event_id")])
class ClubTable(
    @Column(nullable = false, length = 100)
    var name: String,
    @Column(nullable = false, length = 1000)
    var description: String,
) {
    @Id
    var id: String = ObjectId.get().value

    @Column(name = "event_id")
    var legacyEventId: String? = null
}

/** Служебное событие вне игрового расписания. Не требует игры, участников или организатора. */
object MaintenanceEvent {
    const val ID = "00000000-0000-0000-0000-000000000001"
    const val TITLE = "На техобслуживании"
}
