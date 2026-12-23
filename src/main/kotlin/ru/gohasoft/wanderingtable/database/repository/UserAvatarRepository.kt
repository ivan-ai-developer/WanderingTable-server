package ru.gohasoft.wanderingtable.database.repository

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import ru.gohasoft.wanderingtable.database.model.UserAvatar

interface UserAvatarRepository : JpaRepository<UserAvatar, String> {
    @Query("select a.userId from UserAvatar a where a.userId in :ids")
    fun findOwnerIds(@Param("ids") ids: Set<String>): Set<String>

    /** Проверяем состав на момент загрузки фото, даже если игрок уже вышел из партии. */
    @Query(
        nativeQuery = true,
        value = """
            select a.* from user_avatars a
            join events e on e.id = :eventId
            where a.user_id = :userId and (
                e.creator_id = a.user_id or exists (
                    select 1 from event_participants p
                    where p.event_id = e.id and p.user_id = a.user_id
                )
            )
        """
    )
    fun findForEvent(@Param("eventId") eventId: String, @Param("userId") userId: String): UserAvatar?
}
