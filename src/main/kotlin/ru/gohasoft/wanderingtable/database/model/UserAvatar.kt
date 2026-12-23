package ru.gohasoft.wanderingtable.database.model

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

/** Отдельно от User: JWT-фильтр читает пользователя на каждый запрос. */
@Entity
@Table(name = "user_avatars")
class UserAvatar(
    @Id val userId: String,
    @Column(nullable = false) val jpeg: ByteArray,
)
