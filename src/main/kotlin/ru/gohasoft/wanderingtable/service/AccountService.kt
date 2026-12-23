package ru.gohasoft.wanderingtable.service

import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.server.ResponseStatusException
import ru.gohasoft.wanderingtable.database.model.ObjectId
import ru.gohasoft.wanderingtable.database.model.Role
import ru.gohasoft.wanderingtable.database.model.User
import ru.gohasoft.wanderingtable.database.model.UserAvatar
import ru.gohasoft.wanderingtable.database.repository.EventRepository
import ru.gohasoft.wanderingtable.database.repository.PasswordResetTokenRepository
import ru.gohasoft.wanderingtable.database.repository.RefreshTokenRepository
import ru.gohasoft.wanderingtable.database.repository.UserAvatarRepository
import ru.gohasoft.wanderingtable.database.repository.UserDeviceRepository
import ru.gohasoft.wanderingtable.database.repository.UserRepository
import ru.gohasoft.wanderingtable.security.HashEncoder
import java.util.Base64

@Service
class AccountService(
    private val users: UserRepository,
    private val avatars: UserAvatarRepository,
    private val devices: UserDeviceRepository,
    private val refreshTokens: RefreshTokenRepository,
    private val resetTokens: PasswordResetTokenRepository,
    private val hashEncoder: HashEncoder,
    private val events: EventRepository,
    private val eventService: EventService,
) {
    fun avatar(id: ObjectId): String? =
        avatars.findById(id.value).orElse(null)?.let { Base64.getEncoder().encodeToString(it.jpeg) }

    @Transactional
    fun updateAvatar(id: ObjectId, encoded: String) {
        val jpeg = decodeJpeg(encoded, maxBytes = 256 * 1024, maxEdge = 512)
        lockUser(id)
        avatars.save(UserAvatar(id.value, jpeg))
    }

    @Transactional
    fun changePassword(id: ObjectId, currentPassword: String, newPassword: String) {
        val user = lockUser(id)
        if (!hashEncoder.matches(currentPassword, user.hashedPassword)) {
            // 401 зарезервирован для обновления access-токена.
            throw ResponseStatusException(HttpStatus.FORBIDDEN, "Incorrect current password.")
        }
        if (currentPassword == newPassword || newPassword.encodeToByteArray().size > 72) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid new password.")
        }
        user.hashedPassword = hashEncoder.encode(newPassword)
        revokeSessions(id)
    }

    @Transactional
    fun deleteAccount(id: ObjectId) {
        users.lockManagers()
        val user = lockUser(id)
        if (user.hasRole(Role.CLUB_MANAGER) && users.countByRole(Role.CLUB_MANAGER) <= 1) {
            throw ResponseStatusException(HttpStatus.CONFLICT, "Assign another club manager first.")
        }

        for (gameId in events.lockPlannedGames(id.value)) {
            val eventId = ObjectId(gameId)
            if (eventService.requireById(eventId).creatorId == id) {
                eventService.cancel(id, eventId)
            } else {
                eventService.leave(id, eventId)
            }
        }
        revokeSessions(id)
        avatars.deleteById(id.value)
        users.deleteById(id.value)
    }

    private fun lockUser(id: ObjectId): User {
        users.lockAccount(id.value)
        return users.findById(id.value).orElseThrow { ResponseStatusException(HttpStatus.UNAUTHORIZED) }
    }

    private fun revokeSessions(id: ObjectId) {
        resetTokens.deleteAllForUser(id.value)
        refreshTokens.deleteAllForUser(id.value)
        devices.deleteAllForUser(id.value)
    }
}
