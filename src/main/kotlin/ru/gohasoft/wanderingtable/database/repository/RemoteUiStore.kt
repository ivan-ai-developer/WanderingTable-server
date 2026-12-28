package ru.gohasoft.wanderingtable.database.repository

import jakarta.persistence.EntityManager
import jakarta.persistence.LockModeType
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import ru.gohasoft.wanderingtable.database.model.RemoteUiBinary
import ru.gohasoft.wanderingtable.database.model.RemoteUiDocument
import ru.gohasoft.wanderingtable.database.model.RemoteUiKind
import ru.gohasoft.wanderingtable.database.model.RemoteUiNews
import ru.gohasoft.wanderingtable.database.model.RemoteUiRelease

@Repository
class RemoteUiStore(private val db: EntityManager) {
    fun create(document: RemoteUiDocument) = db.persist(document)
    fun insert(release: RemoteUiRelease) = db.persist(release)
    fun insert(binary: RemoteUiBinary) = db.persist(binary)

    fun insert(news: RemoteUiNews) = db.persist(news)
    fun news(id: String): RemoteUiNews = db.find(RemoteUiNews::class.java, id)

    fun document(id: String): RemoteUiDocument? = db.find(RemoteUiDocument::class.java, id)

    // Check eligibility without loading the draft or any compiled variant.
    fun isPublishedComponent(id: String, forCard: Boolean = false): Boolean =
        db.createQuery(
            """select d.id from RemoteUiDocument d
               where d.id = :id and d.kind = :kind and d.activeRevision is not null
               and (:forCard = false or d.detailFor is null)""",
            String::class.java
        ).setParameter("id", id).setParameter("kind", RemoteUiKind.COMPONENT)
            .setParameter("forCard", forCard).resultList.isNotEmpty()

    fun lock(id: String): RemoteUiDocument? =
        db.find(RemoteUiDocument::class.java, id, LockModeType.PESSIMISTIC_WRITE)

    fun manifest(documentId: String, revision: String): String? =
        db.createQuery(
            "select r.manifest from RemoteUiRelease r where r.documentId = :doc and r.id = :revision",
            String::class.java
        ).setParameter("doc", documentId).setParameter("revision", revision).resultList.singleOrNull()

    fun activeManifest(documentId: String): String? =
        db.createQuery(
            """select r.manifest from RemoteUiDocument d join RemoteUiRelease r
               on r.id = d.activeRevision and r.documentId = d.id where d.id = :doc""",
            String::class.java
        ).setParameter("doc", documentId).resultList.singleOrNull()

    @Transactional(readOnly = true)
    fun binary(id: String): ByteArray = db.find(RemoteUiBinary::class.java, id).bytes

    fun history(documentId: String, page: Int): List<String> =
        db.createQuery(
            "select r.id from RemoteUiRelease r where r.documentId = :doc order by r.createdAt desc, r.id desc",
            String::class.java
        ).setParameter("doc", documentId).setFirstResult(page * 20).setMaxResults(20).resultList
}
