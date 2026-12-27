package ru.gohasoft.wanderingtable.database.model

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Index
import jakarta.persistence.Table
import org.hibernate.annotations.Immutable
import java.time.Instant
import java.util.UUID

enum class RemoteUiKind { SCREEN, COMPONENT }

/** Immutable native fallback, shared by releases that change only the card. */
@Entity
@Immutable
@Table(name = "remote_ui_news")
class RemoteUiNews(
    @Id val id: String = UUID.randomUUID().toString(),
    @Column(nullable = false) val noteId: String,
    @Column(nullable = false) val title: String,
    @Column(nullable = false, columnDefinition = "text") val content: String,
    val jpeg: ByteArray?,
    @Column(length = 64) val detailDocumentId: String? = null,
    val detailRevision: String? = null,
)

/** One lock per document. The edit version covers both the draft and the active pointer. */
@Entity
@Table(name = "remote_ui_documents")
class RemoteUiDocument(
    @Id val id: String,
    val ownerId: String,
    @Enumerated(EnumType.STRING) val kind: RemoteUiKind,
    @Column(nullable = false) var draft: ByteArray,
    var activeRevision: String? = null,
    var editVersion: Long = 1,
    // Independent of activeRevision: a standalone card release must not lose the bound note.
    var newsSnapshotId: String? = null,
    @Column(length = 64) var detailFor: String? = null,
)

@Entity
@Immutable
@Table(
    name = "remote_ui_releases",
    indexes = [Index(name = "idx_remote_ui_history", columnList = "document_id, created_at, id")]
)
class RemoteUiRelease(
    @Id val id: String = UUID.randomUUID().toString(),
    @Column(name = "document_id", nullable = false) val documentId: String,
    @Column(name = "created_at", nullable = false) val createdAt: Instant = nowTruncated(),
    @Column(nullable = false) val sources: ByteArray,
    // Small index, selected independently so a read never loads all PNGs and dictionaries.
    @Column(nullable = false, columnDefinition = "text") val manifest: String,
)

@Entity
@Immutable
@Table(name = "remote_ui_binaries")
class RemoteUiBinary(
    @Id val id: String = UUID.randomUUID().toString(),
    @Column(nullable = false) val bytes: ByteArray,
)
