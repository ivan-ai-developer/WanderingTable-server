package ru.gohasoft.wanderingtable.service

import org.springframework.http.HttpStatus
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.server.ResponseStatusException
import ru.gohasoft.wanderingtable.controllers.dto.RemoteUiDraftResponse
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
internal class RemoteUiService(private val store: RemoteUiStore, private val support: SupportDocumentService) {
    fun create(id: String, actor: String, kind: String): RemoteUiDraftResponse {
        val type = validateRemoteUi {
            checkDocumentId(id)
            require(id != "support" || kind == "SCREEN") { "support must be SCREEN" }
            requireNotNull(RemoteUiKind.entries.find { it.name == kind }) { "kind: expected SCREEN or COMPONENT" }
        }
        if (store.document(id) != null) throw ResponseStatusException(HttpStatus.CONFLICT, "Document already exists.")
        val sources = if (id == "support") support.sources else RemoteUiSources()
        val document = RemoteUiDocument(id, actor, type, RemoteUiCodec.encode(sources))
        // Persist, never merge: the primary key arbitrates concurrent claims on a new id.
        store.create(document)
        if (id == "support") publishSnapshot(document, sources)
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

    fun edit(id: String, actor: String, match: String?, path: String, bytes: ByteArray?): RemoteUiDraftResponse =
        change(id, actor, match) { document ->
            val current = RemoteUiCodec.decode(document.draft)
            val updated = validateRemoteUi {
                if (bytes == null) current.withoutPart(path) else current.withPart(path, bytes)
            }
            document.draft = RemoteUiCodec.encode(updated)
        }

    fun publish(id: String, actor: String, match: String?): RemoteUiDraftResponse =
        change(id, actor, match) { document -> publishSnapshot(document, RemoteUiCodec.decode(document.draft)) }

    fun rollback(id: String, actor: String, match: String?, revision: String): RemoteUiDraftResponse =
        change(id, actor, match) { document ->
            if (store.manifest(document.id, revision) == null) missing()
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
        if (match == null) throw ResponseStatusException(HttpStatus.PRECONDITION_REQUIRED, "If-Match required.")
        if (match != "\"draft-${document.editVersion}\"") {
            throw ResponseStatusException(HttpStatus.PRECONDITION_FAILED, "Stale edit version.")
        }
        mutation(document)
        document.editVersion++
        return describe(document)
    }

    private fun active(document: RemoteUiDocument): ReleaseManifest? = document.activeRevision?.let {
        RemoteUiCodec.manifest(checkNotNull(store.manifest(document.id, it)))
    }

    private fun describe(document: RemoteUiDocument) = RemoteUiDraftResponse(
        document.id, document.kind, document.ownerId, document.editVersion, document.activeRevision,
        RemoteUiCodec.decode(document.draft).revisions(), active(document)?.inputs
    )

    private fun publishSnapshot(document: RemoteUiDocument, sources: RemoteUiSources) {
        val previous = active(document)
        val compiled = validateRemoteUi { sources.compile(support.phone, previous) }
        if (previous != null && previous.inputs == compiled.inputs && previous.renderKey == compiled.renderKey) {
            throw ResponseStatusException(HttpStatus.CONFLICT, "Already published.")
        }

        fun save(bytes: ByteArray): String = RemoteUiBinary(bytes = bytes).also { store.insert(it) }.id
        val pairs = compiled.rendered.mapValues { (_, variants) ->
            BinaryPair(save(variants.getValue(false)), save(variants.getValue(true)))
        }
        val manifest = ReleaseManifest(compiled.inputs, compiled.renderKey, compiled.reused + pairs)
        val release = RemoteUiRelease(
            documentId = document.id, sources = document.draft, manifest = RemoteUiCodec.encode(manifest)
        )
        store.insert(release)
        document.activeRevision = release.id
    }
}
