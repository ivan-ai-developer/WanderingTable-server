package ru.gohasoft.wanderingtable.service

import jakarta.validation.Validator
import org.springframework.http.HttpStatus
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.server.ResponseStatusException
import ru.gohasoft.wanderingtable.controllers.dto.NewsNoteRequest
import ru.gohasoft.wanderingtable.controllers.dto.NewsPublicationResponse
import ru.gohasoft.wanderingtable.controllers.dto.RemoteUiDraftResponse
import ru.gohasoft.wanderingtable.database.model.ObjectId
import ru.gohasoft.wanderingtable.database.model.RemoteUiNews
import ru.gohasoft.wanderingtable.database.model.RemoteUiBinary
import ru.gohasoft.wanderingtable.database.model.RemoteUiDocument
import ru.gohasoft.wanderingtable.database.model.RemoteUiKind
import ru.gohasoft.wanderingtable.database.model.RemoteUiRelease
import ru.gohasoft.wanderingtable.database.repository.RemoteUiStore
import ru.gohasoft.wanderingtable.remoteui.*

private fun missing(): Nothing = throw ResponseStatusException(HttpStatus.NOT_FOUND, "Remote UI not found.")

internal inline fun <T> validateRemoteUi(block: () -> T): T = try {
    block()
} catch (e: IllegalArgumentException) {
    throw ResponseStatusException(HttpStatus.BAD_REQUEST, e.message?.take(512) ?: "Invalid Remote UI input.")
}

internal class RemoteUiContent(val tag: String, load: () -> ByteArray) {
    // A conditional GET that returns 304 only needs the release manifest.
    val bytes by lazy(load)
}

@Service
internal class RemoteUiReader(private val store: RemoteUiStore, private val support: SupportDocumentService) {
    @Transactional(readOnly = true)
    fun get(id: String, language: String, dark: Boolean): RemoteUiContent {
        validateRemoteUi {
            checkDocumentId(id)
            require(language.length <= 64) { "language: too long" }
        }
        // Resolve the pointer on every request. Old releases and binaries are immutable, so
        // a concurrent switch cannot mix a previous variant's ETag with the new bytes.
        val index = store.activeManifest(id)
        if (index == null) {
            if (id != "support") missing()
            val bytes = support.get(language, dark)
            return RemoteUiContent(bytes.digest()) { bytes }
        }
        val pair = RemoteUiCodec.manifest(index).binaries.localized(language)
        val binary = if (dark) pair.dark else pair.light
        return RemoteUiContent(binary) { store.binary(binary) }
    }
}

@Service
@Transactional
@PreAuthorize("hasRole('CLUB_MANAGER')")
internal class RemoteUiService(
    private val store: RemoteUiStore,
    private val support: SupportDocumentService,
    private val news: NewsNoteService,
    private val validator: Validator,
) {
    fun create(id: String, actor: String, kind: String): RemoteUiDraftResponse {
        val type = validateRemoteUi {
            checkDocumentId(id)
            require((id == "support") == (kind == "SCREEN")) { "Only support can be a screen" }
            requireNotNull(RemoteUiKind.entries.find { it.name == kind }) { "kind: expected SCREEN or COMPONENT" }
        }
        if (store.document(id) != null) throw ResponseStatusException(HttpStatus.CONFLICT, "Document already exists.")
        val sources = if (id == "support") support.sources else RemoteUiSources()
        val document = RemoteUiDocument(id, actor, type, RemoteUiCodec.encode(sources))
        // Persist, never merge: the primary key arbitrates concurrent claims on a new id.
        store.create(document)
        if (id == "support") publishBinaries(document, sources, previous = null)
        return describe(document)
    }

    @Transactional(readOnly = true)
    fun draft(id: String, actor: String) = describe(owned(id, actor))

    @Transactional(readOnly = true)
    fun history(id: String, actor: String, page: String): List<String> {
        owned(id, actor)
        val index = page.toIntOrNull()?.takeIf { it in 0..Int.MAX_VALUE / 20 }
            ?: throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid page.")
        return store.history(id, index)
    }

    // Do not hold a row lock while receiving the request. Recheck ownership and If-Match
    // under the document lock before replacing a draft.
    @Transactional(readOnly = true)
    fun authorizeVariants(id: String, actor: String, match: String?) {
        val document = owned(id, actor)
        checkVersion(document, match)
        fallbackPhone(document)
    }

    // Only support has a fallback number for legacy uploads.
    private fun fallbackPhone(document: RemoteUiDocument): String? {
        if (document.id == "support" && document.kind == RemoteUiKind.SCREEN) return support.phone
        requireComponent(document)
        return null
    }

    private fun requireComponent(document: RemoteUiDocument) {
        validateRemoteUi {
            require(document.kind == RemoteUiKind.COMPONENT) { "Binary upload requires COMPONENT" }
        }
    }

    fun uploadVariants(id: String, actor: String, match: String?, bytes: ByteArray): RemoteUiDraftResponse =
        change(id, actor, match) { document ->
            val fallback = fallbackPhone(document)
            val previous = active(document)
            val phone = fallback?.let { previous?.supportPhone ?: it }
            val snapshot = validateRemoteUi {
                VariantUpload.decode(bytes).resolve(id, previous, phone, store::binary)
            }
            document.draft = RemoteUiCodec.encode(snapshot)
        }

    private fun requireIndependent(document: RemoteUiDocument) {
        if (document.detailFor != null) {
            throw ResponseStatusException(HttpStatus.CONFLICT, "Publish or roll back the parent news instead.")
        }
    }

    private fun publishDetail(id: String, actor: String, input: DetailUpload): RemoteUiDocument {
        validateRemoteUi {
            checkDocumentId(input.id)
            require(input.id == "$id-detail") { "Unexpected detail id." }
        }
        val detail = owned(input.id, actor, lock = true)
        checkVersion(detail, input.tag)
        requireComponent(detail)
        if (detail.detailFor != id && (detail.detailFor != null || detail.activeRevision != null)) {
            throw ResponseStatusException(HttpStatus.CONFLICT, "Detail component already in use.")
        }
        val previous = active(detail)
        if (previous?.inputs?.binary != input.binary) {
            val draft = RemoteUiCodec.decode(detail.draft)
            if (draft.revisions().binary != input.binary) {
                throw ResponseStatusException(HttpStatus.CONFLICT, "Unexpected detail variants.")
            }
            detail.detailFor = id
            publishBinaries(detail, draft, previous)
            detail.editVersion++
        }
        return detail
    }

    fun publishNews(id: String, actor: String, match: String?, input: NewsUpload): NewsPublicationResponse {
        val document = owned(id, actor, lock = true)
        checkVersion(document, match)
        requireComponent(document)
        requireIndependent(document)
        validateRemoteUi { require(input.detail == null || !input.removeDetail) { "Conflicting detail options." } }
        val previous = active(document)
        val sameCard = previous?.inputs?.binary == input.binary
        val draft = if (sameCard) null else RemoteUiCodec.decode(document.draft).also {
            if (it.revisions().binary != input.binary) {
                throw ResponseStatusException(HttpStatus.CONFLICT, "Unexpected card variants.")
            }
        }
        val current = document.newsSnapshotId?.let(store::news)
        val detail = input.detail?.let { publishDetail(id, actor, it) }
        val detailId = if (input.removeDetail) null else detail?.id ?: current?.detailDocumentId
        val detailRevision = if (input.removeDetail) null else detail?.activeRevision ?: current?.detailRevision
        val request = NewsNoteRequest(current?.noteId, input.title, input.content)
        validateRemoteUi {
            require(validator.validate(request).isEmpty()) { "Invalid news fields." }
        }
        val jpeg = input.imageBase64?.let(::decodeNewsImage)
        val note = news.syncPublication(ObjectId(actor), id, current, input.title, input.content, jpeg, detailId)
        val sameNote = current != null && current.title == note.title && current.content == note.content &&
            current.jpeg.contentEquals(jpeg) && current.detailDocumentId == detailId &&
            current.detailRevision == detailRevision
        if (sameCard && sameNote) return NewsPublicationResponse(describe(document), note.id.value, false)

        if (!sameNote) {
            val snapshot = RemoteUiNews(noteId = note.id.value, title = note.title, content = note.content,
                jpeg = jpeg, detailDocumentId = detailId, detailRevision = detailRevision)
            store.insert(snapshot)
            document.newsSnapshotId = snapshot.id
        }
        if (draft != null) {
            publishBinaries(document, draft, previous, document.newsSnapshotId)
        } else {
            // A native-only edit gets its own rollback point, without publishing an unrelated draft.
            activateBinaries(document, checkNotNull(previous).copy(newsSnapshotId = document.newsSnapshotId))
        }
        document.editVersion++
        return NewsPublicationResponse(describe(document), note.id.value, true)
    }

    fun publish(id: String, actor: String, match: String?): RemoteUiDraftResponse =
        change(id, actor, match) { document ->
            requireIndependent(document)
            val draft = RemoteUiCodec.decode(document.draft)
            if (draft.formatVersion == null) {
                throw ResponseStatusException(HttpStatus.CONFLICT, "Upload Remote Compose variants before publishing.")
            }
            publishBinaries(document, draft, active(document))
        }

    fun rollback(id: String, actor: String, match: String?, revision: String): RemoteUiDraftResponse =
        change(id, actor, match) { document ->
            requireIndependent(document)
            val manifest = RemoteUiCodec.manifest(store.manifest(document.id, revision) ?: missing())
            manifest.newsSnapshotId?.let { snapshotId ->
                val target = store.news(snapshotId)
                val current = store.news(checkNotNull(document.newsSnapshotId))
                check(target.noteId == current.noteId)
                target.detailDocumentId?.let { detailId ->
                    val detail = owned(detailId, actor, lock = true)
                    val version = checkNotNull(target.detailRevision)
                    if (detail.detailFor != id || store.manifest(detailId, version) == null) throw missing()
                    if (detail.activeRevision != version) {
                        detail.activeRevision = version
                        detail.editVersion++
                    }
                }
                news.syncPublication(ObjectId(actor), id, current, target.title, target.content, target.jpeg,
                    target.detailDocumentId)
                document.newsSnapshotId = snapshotId
            }
            // Keep any uncommitted edits intact. Rollback never renders or rewrites history.
            document.activeRevision = revision
        }

    private fun owned(id: String, actor: String, lock: Boolean = false): RemoteUiDocument {
        validateRemoteUi { checkDocumentId(id) }
        val document = (if (lock) store.lock(id) else store.document(id)) ?: missing()
        if (document.ownerId != actor) throw ResponseStatusException(HttpStatus.FORBIDDEN, "Owner required.")
        return document
    }

    private fun change(
        id: String, actor: String, match: String?, mutation: (RemoteUiDocument) -> Unit
    ): RemoteUiDraftResponse {
        val document = owned(id, actor, lock = true)
        checkVersion(document, match)
        mutation(document)
        document.editVersion++
        return describe(document)
    }

    private fun checkVersion(document: RemoteUiDocument, match: String?) {
        if (match == null) throw ResponseStatusException(HttpStatus.PRECONDITION_REQUIRED, "If-Match required.")
        if (match != "\"draft-${document.editVersion}\"") {
            throw ResponseStatusException(HttpStatus.PRECONDITION_FAILED, "Stale edit version.")
        }
    }

    private fun active(document: RemoteUiDocument): ReleaseManifest? = document.activeRevision?.let {
        RemoteUiCodec.manifest(checkNotNull(store.manifest(document.id, it)))
    }

    private fun describe(document: RemoteUiDocument): RemoteUiDraftResponse {
        val current = active(document)
        return RemoteUiDraftResponse(
            document.id, document.kind, document.ownerId, document.editVersion, document.activeRevision,
            RemoteUiCodec.decode(document.draft).revisions(), current?.inputs,
            supportPhone = if (document.id == "support") current?.supportPhone ?: support.phone else null,
        )
    }

    private fun publishBinaries(
        document: RemoteUiDocument, draft: RemoteUiSources, previous: ReleaseManifest?, newsSnapshotId: String? = null,
    ) {
        val phone = fallbackPhone(document)?.let { draft.supportPhone ?: it }
        val inputs = draft.revisions()
        val index = checkNotNull(inputs.binary)
        validateRemoteUi {
            require(index.formatVersion == ComponentValidation.FORMAT && draft.documents.keys == componentKeys) {
                "Invalid binary draft"
            }
            // Recheck stored drafts under the current policy before making any bytes visible.
            draft.documents.forEach { (key, bytes) ->
                ComponentValidation.check(key, bytes, phone, interactive = document.detailFor != null)
            }
        }
        if (previous?.inputs?.binary == index) {
            throw ResponseStatusException(HttpStatus.CONFLICT, "Already published.")
        }

        fun save(key: String): String {
            previous?.matchingBinary(key, index.variants.getValue(key))?.let { return it }
            return RemoteUiBinary(bytes = draft.documents.getValue(key)).also { store.insert(it) }.id
        }
        val pairs = listOf("en", "ru").associateWith { language ->
            BinaryPair(save("$language-light"), save("$language-dark"))
        }
        val profile = when {
            phone != null -> "support-alpha26"
            document.detailFor != null -> "detail-alpha26"
            else -> "component-alpha26"
        }
        activateBinaries(document, ReleaseManifest(inputs, profile, pairs, newsSnapshotId, supportPhone = phone))
    }

    private fun activateBinaries(document: RemoteUiDocument, manifest: ReleaseManifest) {
        // The released bytes are already stored immutably behind the manifest's binary IDs.
        val index = RemoteUiCodec.encode(manifest)
        val release = RemoteUiRelease(documentId = document.id, sources = index.encodeToByteArray(), manifest = index)
        store.insert(release)
        document.activeRevision = release.id
    }
}
