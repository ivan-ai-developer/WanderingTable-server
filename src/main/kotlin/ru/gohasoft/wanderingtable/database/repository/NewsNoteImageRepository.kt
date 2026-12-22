package ru.gohasoft.wanderingtable.database.repository

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import ru.gohasoft.wanderingtable.database.model.NewsNoteImage

interface NewsNoteImageRepository : JpaRepository<NewsNoteImage, String> {

    @Query("""
        select i from NewsNoteImage i join NewsNote n on n.id = i.noteId
        where i.noteId = :id and (:revision is null or n.imageRevision = :revision)
    """)
    fun findImage(@Param("id") id: String, @Param("revision") revision: String?): NewsNoteImage?
}
