package ru.gohasoft.wanderingtable.service

import org.springframework.context.ApplicationEventPublisher
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.server.ResponseStatusException
import ru.gohasoft.wanderingtable.database.model.NewsNote
import ru.gohasoft.wanderingtable.database.model.NewsNoteImage
import ru.gohasoft.wanderingtable.database.model.ObjectId
import ru.gohasoft.wanderingtable.database.model.Role
import ru.gohasoft.wanderingtable.database.model.nowTruncated
import ru.gohasoft.wanderingtable.database.repository.NewsNoteImageRepository
import ru.gohasoft.wanderingtable.database.repository.NewsNoteRepository
import ru.gohasoft.wanderingtable.database.repository.RemoteUiStore
import ru.gohasoft.wanderingtable.remoteui.checkDocumentId

@Service
class NewsNoteService(
    private val newsNoteRepository: NewsNoteRepository,
    private val images: NewsNoteImageRepository,
    private val userService: UserService,
    private val publisher: ApplicationEventPublisher,
    private val remoteUi: RemoteUiStore,
) {

    /** Лента новостей клуба — читается без авторизации. */
    fun findAll(pageable: Pageable): Page<NewsNote> = newsNoteRepository.findAll(pageable)

    fun findByOwner(ownerId: ObjectId, pageable: Pageable): Page<NewsNote> =
        newsNoteRepository.findByOwnerId(ownerId.value, pageable)

    fun getImage(id: String, revision: String?): ByteArray =
        images.findImage(id, revision)?.jpeg
            ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "Note image not found.")

    @Transactional
    fun save(
        actorId: ObjectId,
        id: String?,
        title: String,
        content: String,
        imageBase64: String?,
        removeImage: Boolean,
        cardDocumentId: String?,
        removeCard: Boolean,
    ): NewsNote {
        val note = if (id == null) {
            if (!userService.requireById(actorId).hasRole(Role.NEWS_CREATOR)) {
                throw ResponseStatusException(HttpStatus.FORBIDDEN, "Not allowed to publish news.")
            }
            NewsNote(title = title, content = content, createdAt = nowTruncated(), ownerId = actorId)
        } else {
            requireEditable(actorId, id).copy(title = title, content = content)
        }

        if (imageBase64 != null && removeImage) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Cannot replace and remove an image together.")
        }
        val cardId = when {
            cardDocumentId != null -> validateRemoteUi {
                require(!removeCard) { "Cannot replace and remove a card together." }
                checkDocumentId(cardDocumentId)
                require(remoteUi.isPublishedComponent(cardDocumentId)) { "Expected a published card component." }
                cardDocumentId
            }
            removeCard -> null
            // Clients predating Remote UI omit these fields when editing a note.
            else -> note.cardDocumentId
        }
        val jpeg = imageBase64?.let(::decodeNewsImage)
        val revision = when {
            jpeg != null -> ObjectId.get().value
            removeImage -> null
            else -> note.imageRevision
        }
        val saved = newsNoteRepository.save(note.copy(imageRevision = revision, cardDocumentId = cardId))
        if (jpeg != null) {
            images.save(NewsNoteImage(saved.id.value, jpeg))
        } else if (removeImage && note.imageRevision != null) {
            images.deleteById(saved.id.value)
        }
        if (id == null) {
            publisher.publishEvent(
                NewsPublishedPushNotification(saved.id.value, saved.ownerId.value, saved.title)
            )
        }
        return saved
    }

    @Transactional
    fun deleteById(actorId: ObjectId, noteId: ObjectId) {
        val note = requireEditable(actorId, noteId.value)
        if (note.imageRevision != null) images.deleteById(note.id.value)
        newsNoteRepository.delete(note)
    }

    private fun requireEditable(actorId: ObjectId, id: String): NewsNote {
        val note = newsNoteRepository.findForUpdate(id)
            ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "Note not found.")
        if (note.ownerId != actorId && !userService.requireById(actorId).hasRole(Role.CLUB_MANAGER)) {
            throw ResponseStatusException(HttpStatus.FORBIDDEN, "Not allowed to modify this note.")
        }
        return note
    }
}
