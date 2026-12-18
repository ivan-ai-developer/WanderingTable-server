package ru.gohasoft.wanderingtable.database.repository

import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import ru.gohasoft.wanderingtable.database.model.ClubTable

interface ClubTableRepository : JpaRepository<ClubTable, String> {
    fun findAllByOrderByNameAscIdAsc(): List<ClubTable>
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    fun findByLegacyEventIdIsNotNullOrderByIdAsc(): List<ClubTable>

    // Один порядок блокировок даже при выборе тех же столов в обратной последовательности.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from ClubTable t where t.id in :ids order by t.id")
    fun lockAll(@Param("ids") ids: Collection<String>): List<ClubTable>
}
