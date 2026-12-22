package ru.gohasoft.wanderingtable.database.model

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

/** Лента читает только notes. Байты обложки запрашиваются отдельно. */
@Entity
@Table(name = "news_note_images")
class NewsNoteImage(
    @Id val noteId: String,
    @Column(nullable = false) val jpeg: ByteArray,
)
