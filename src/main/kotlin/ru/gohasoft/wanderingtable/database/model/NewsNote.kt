package ru.gohasoft.wanderingtable.database.model

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(name = "notes")
data class NewsNote(
    @Id val id: ObjectId = ObjectId.get(),
    val title: String,
    @Column(columnDefinition = "text") val content: String,
    val createdAt: Instant,
    val ownerId: ObjectId,
    val imageRevision: String? = null,
    @Column(length = 64) val cardDocumentId: String? = null,
    @Column(length = 64) val detailDocumentId: String? = null,
)
