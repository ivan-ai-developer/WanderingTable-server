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
import ru.gohasoft.wanderingtable.database.model.RemoteUiNews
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
        detailDocumentId: String? = null,
        removeDetail: Boolean = false,
    ): NewsNote {
        val note = editableOrNew(actorId, id, title, content)

        if (imageBase64 != null && removeImage) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Cannot replace and remove an image together.")
        }
        fun resolve(id: String?, remove: Boolean, existing: String?, forCard: Boolean = false): String? = when {
            id != null -> validateRemoteUi {
                require(!remove) { "Cannot replace and remove a component together." }
                checkDocumentId(id)
                require(remoteUi.isPublishedComponent(id, forCard)) { "Expected a published component." }
                id
            }
            remove -> null
            else -> existing
        }
        val cardId = resolve(cardDocumentId, removeCard, note.cardDocumentId, forCard = true)
        val detailId = resolve(detailDocumentId, removeDetail, note.detailDocumentId)
        validateRemoteUi { require(detailId == null || detailId != cardId) { "Expected distinct components." } }
        return persist(
            note.copy(title = title, content = content, detailDocumentId = detailId), id == null, cardId,
            imageBase64?.let(::decodeNewsImage), removeImage,
        )
    }

    /** Called under the document lock. Never select a note by its (non-unique) cardDocumentId. */
    internal fun syncPublication(
        actorId: ObjectId, cardId: String, previous: RemoteUiNews?,
        title: String, content: String, jpeg: ByteArray?, detailId: String?,
    ): NewsNote {
        val note = editableOrNew(actorId, previous?.noteId, title, content)
        if (previous != null) {
            val currentImage = note.imageRevision?.let { getImage(note.id.value, it) }
            if (note.cardDocumentId != cardId || note.detailDocumentId != previous.detailDocumentId || note.title != previous.title ||
                note.content != previous.content || !currentImage.contentEquals(previous.jpeg)
            ) {
                throw ResponseStatusException(HttpStatus.CONFLICT, "The linked note was edited separately.")
            }
            if (detailId == note.detailDocumentId && title == note.title && content == note.content && jpeg.contentEquals(currentImage)) return note
        }
        // The enclosing transaction verifies and activates this component before commit.
        val changedImage = !jpeg.contentEquals(previous?.jpeg)
        return persist(
            note.copy(title = title, content = content, detailDocumentId = detailId), previous == null, cardId,
            jpeg?.takeIf { changedImage }, removeImage = changedImage && jpeg == null,
        )
    }

    private fun editableOrNew(actorId: ObjectId, id: String?, title: String, content: String): NewsNote {
        if (id != null) return requireEditable(actorId, id)
        if (!userService.requireById(actorId).hasRole(Role.NEWS_CREATOR)) {
            throw ResponseStatusException(HttpStatus.FORBIDDEN, "Not allowed to publish news.")
        }
        return NewsNote(title = title, content = content, createdAt = nowTruncated(), ownerId = actorId)
    }

    private fun persist(
        note: NewsNote, created: Boolean, cardId: String?, jpeg: ByteArray?, removeImage: Boolean,
    ): NewsNote {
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
        if (created) {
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
