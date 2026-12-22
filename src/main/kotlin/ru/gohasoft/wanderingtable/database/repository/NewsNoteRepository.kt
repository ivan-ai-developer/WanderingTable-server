package ru.gohasoft.wanderingtable.database.repository

import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import ru.gohasoft.wanderingtable.database.model.NewsNote

interface NewsNoteRepository : JpaRepository<NewsNote, String> {

    // Полный текст и версия обложки должны меняться вместе, даже если автор
    // и заведующий одновременно правят или удаляют одну новость.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select n from NewsNote n where n.id = :id")
    fun findForUpdate(@Param("id") id: String): NewsNote?

    fun findByOwnerId(@Param("ownerId") ownerId: String, pageable: Pageable): Page<NewsNote>
}
