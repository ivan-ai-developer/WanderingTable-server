package ru.gohasoft.wanderingtable.controllers.dto

import ru.gohasoft.wanderingtable.database.model.RemoteUiKind
import ru.gohasoft.wanderingtable.remoteui.SourceRevisions

internal data class RemoteUiDraftResponse(
    val id: String,
    val kind: RemoteUiKind,
    val ownerId: String,
    val editVersion: Long,
    val activeRevision: String?,
    val draft: SourceRevisions,
    val active: SourceRevisions?,
)
