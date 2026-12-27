package ru.gohasoft.wanderingtable.controllers.dto

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import ru.gohasoft.wanderingtable.database.model.NewsNote
import java.time.Instant

data class NewsNoteRequest(
    /** Без id создаётся новость, с id редактируется существующая. */
    val id: String?,
    @field:NotBlank(message = "Title can't be blank.")
    @field:Size(max = 200, message = "Title must be at most 200 characters long.")
    val title: String,
    val content: String,
    val imageBase64: String? = null,
    val removeImage: Boolean = false,
    val cardDocumentId: String? = null,
    val detailDocumentId: String? = null,
    val removeCard: Boolean = false,
    val removeDetail: Boolean = false,
)

data class NewsNoteResponse(
    val id: String,
    val title: String,
    val content: String,
    val createdAt: Instant,
    val ownerId: String,
    val imageUrl: String?,
    val cardDocumentId: String?,
    val detailDocumentId: String?,
)

fun NewsNote.toResponse() = NewsNoteResponse(
    id = id.value,
    title = title,
    content = content,
    createdAt = createdAt,
    ownerId = ownerId.value,
    cardDocumentId = cardDocumentId,
    detailDocumentId = detailDocumentId,
    imageUrl = imageRevision?.let { "notes/${id.value}/image?v=$it" },
)
