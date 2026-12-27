package ru.gohasoft.wanderingtable

import org.springframework.transaction.support.TransactionTemplate
import ru.gohasoft.wanderingtable.database.model.RemoteUiBinary
import ru.gohasoft.wanderingtable.database.model.RemoteUiDocument
import ru.gohasoft.wanderingtable.database.model.RemoteUiKind
import ru.gohasoft.wanderingtable.database.model.RemoteUiRelease
import ru.gohasoft.wanderingtable.database.repository.RemoteUiStore
import ru.gohasoft.wanderingtable.remoteui.RemoteUiCodec

/** Actual persisted formats and .rc bytes from eb377c2. Only binary IDs are deterministic. */
internal fun restoreLegacy(store: RemoteUiStore, tx: TransactionTemplate, id: String, owner: String): String {
    val support = id == "support"
    val name = if (support) "support" else "card"
    fun resource(path: String) = requireNotNull(RemoteUiStore::class.java.getResource("/legacy/$path")).readBytes()
    val draft = resource("$name.draft")
    val release = RemoteUiRelease(documentId = id, sources = draft, manifest = resource("$name.manifest").decodeToString())
    val manifest = RemoteUiCodec.manifest(release.manifest)
    val kind = if (support) RemoteUiKind.SCREEN else RemoteUiKind.COMPONENT
    tx.executeWithoutResult {
        store.create(RemoteUiDocument(id, owner, kind, draft, release.id, editVersion = 4))
        for (pair in manifest.binaries.values) for (key in listOf(pair.light, pair.dark)) {
            store.insert(RemoteUiBinary(id = key, bytes = resource("$key.rc")))
        }
        store.insert(release)
    }
    return release.id
}
