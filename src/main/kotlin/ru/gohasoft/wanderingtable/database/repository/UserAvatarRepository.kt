package ru.gohasoft.wanderingtable.database.repository

import org.springframework.data.jpa.repository.JpaRepository
import ru.gohasoft.wanderingtable.database.model.UserAvatar

interface UserAvatarRepository : JpaRepository<UserAvatar, String>
