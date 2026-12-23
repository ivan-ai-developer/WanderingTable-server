package ru.gohasoft.wanderingtable

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import ru.gohasoft.wanderingtable.database.model.Role
import ru.gohasoft.wanderingtable.support.ClubFixtures
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.util.Base64
import javax.imageio.ImageIO

class AccountSettingsIntegrationTest : ClubFixtures() {
    @Test
    fun `all account operations require authentication`() {
        assertThat(patchJson("/users/me/avatar", emptyMap<String, String>()).response.status).isEqualTo(401)
        assertThat(patchJson("/users/me/password", emptyMap<String, String>()).response.status).isEqualTo(401)
        assertThat(deleteJson("/users/me").response.status).isEqualTo(401)
    }

    @Test
    fun `the profile contains only its own avatar and invalid replacement keeps the last image`() {
        val token = registerWithRoles("alice@example.com").accessToken
        val other = registerWithRoles("bob@example.com").accessToken
        fun upload(image: String) = patchJson("/users/me/avatar", mapOf("imageBase64" to image), token)
        assertThat(upload(jpeg(30)).readField("avatarBase64")).isEqualTo(jpeg(30))
        val next = jpeg(42)
        assertThat(upload(next).readField("avatarBase64")).isEqualTo(next)
        assertThat(upload("bad").response.status).isEqualTo(400)
        assertThat(upload(jpeg(513)).response.status).isEqualTo(400)
        assertThat(upload("A".repeat(350000)).response.status).isEqualTo(413)
        assertThat(getJson("/users/me", token).readField("avatarBase64")).isEqualTo(next)
        assertThat(getJson("/users/me", other).response.contentAsString).doesNotContain(next)
    }

    @Test
    fun `event details advertise photos without embedding them and restrict downloads to the roster`() {
        val host = registerWithRoles("host@example.com")
        val guest = registerWithRoles("guest@example.com")
        val viewer = registerWithRoles("viewer@example.com")
        val id = createRegularGame(createGame(), host)
        val path = "/events/$id"
        fun avatar(user: AuthenticatedUser) = "$path/members/${user.id}/avatar"
        fun upload(user: AuthenticatedUser, size: Int) {
            val result = patchJson("/users/me/avatar", mapOf("imageBase64" to jpeg(size)), user.accessToken)
            assertThat(result.response.status).isEqualTo(200)
        }
        upload(host, 12)
        upload(viewer, 15)
        assertThat(postJson("$path/join", emptyMap<String, String>(), guest.accessToken).response.status).isEqualTo(200)

        val detail = getJson(path, viewer.accessToken)
        val members = detail.jsonTree().get("members").associateBy { it.get("id").asString() }
        assertThat(members.getValue(host.id).get("hasAvatar").asBoolean()).isTrue()
        assertThat(members.getValue(guest.id).get("hasAvatar").asBoolean()).isFalse()
        assertThat(detail.response.contentAsString).doesNotContain("avatarBase64", jpeg(12))
        assertThat(getJson(avatar(host)).response.status).isEqualTo(401)
        assertThat(getJson(avatar(guest), viewer.accessToken).response.status).isEqualTo(404)
        assertThat(getJson(avatar(viewer), host.accessToken).response.status).isEqualTo(404)
        val photo = getJson(avatar(host), viewer.accessToken).response
        assertThat(photo.contentType).isEqualTo("image/jpeg")
        assertThat(photo.contentAsByteArray).isEqualTo(Base64.getDecoder().decode(jpeg(12)))

        upload(guest, 20)
        assertThat(getJson(avatar(guest), viewer.accessToken).response.contentAsByteArray)
            .isEqualTo(Base64.getDecoder().decode(jpeg(20)))
        assertThat(deleteJson("$path/leave", guest.accessToken).response.status).isEqualTo(204)
        assertThat(getJson(avatar(guest), viewer.accessToken).response.status).isEqualTo(404)
    }

    @Test
    fun `password change checks current password and invalidates outstanding sessions`() {
        val email = "change@example.com"
        val owner = registerWithRoles(email)
        val second = login(email)
        fun change(old: String, new: String) = patchJson(
            "/users/me/password", mapOf("currentPassword" to old, "newPassword" to new), owner.accessToken
        ).response.status

        assertThat(change("wrong", "Updated2")).isEqualTo(403)
        assertThat(change(DEFAULT_PASSWORD, "weak")).isEqualTo(400)
        assertThat(change(DEFAULT_PASSWORD, DEFAULT_PASSWORD)).isEqualTo(400)
        assertThat(change(DEFAULT_PASSWORD, "Updated2")).isEqualTo(204)
        for (token in listOf(owner.refreshToken, second.refreshToken)) {
            assertThat(postJson("/auth/refresh", mapOf("refreshToken" to token)).response.status).isEqualTo(401)
        }
        val old = mapOf("email" to email, "password" to DEFAULT_PASSWORD)
        assertThat(postJson("/auth/login", old).response.status).isEqualTo(401)
        login(email, "Updated2")
    }

    @Test
    fun `deletion cleans account and planned games without deleting another player`() {
        val owner = registerWithRoles("owner@example.com")
        val other = registerWithRoles("other@example.com")
        val token = owner.accessToken
        val game = createGame()
        val hosted = createRegularGame(game, owner)
        val joined = createRegularGame(game, other)
        assertThat(postJson("/events/$joined/join", emptyMap<String, String>(), token).response.status).isEqualTo(200)
        assertThat(patchJson("/users/me/avatar", mapOf("imageBase64" to jpeg(12)), token).response.status).isEqualTo(200)
        val binding = mockMvc.perform(
            put("/users/me/devices").header("Authorization", "Bearer $token")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(mapOf("fcmToken" to "my-device", "platform" to "ANDROID")))
        ).andReturn()
        assertThat(binding.response.status).isEqualTo(200)

        assertThat(deleteJson("/users/me", token).response.status).isEqualTo(204)
        assertThat(userRepository.existsById(owner.id)).isFalse()
        assertThat(getJson("/users/me", token).response.status).isEqualTo(401)
        assertThat(getJson("/users/me", other.accessToken).response.status).isEqualTo(200)
        assertThat(getJson("/events/$hosted", other.accessToken).readField("status")).isEqualTo("CANCELLED")
        assertThat(participantCountInDb(joined)).isEqualTo(1L)
        assertThat(participantsCountColumn(joined)).isEqualTo(1)
        for (table in listOf("user_avatars", "user_devices", "refresh_tokens", "user_roles")) {
            assertThat(jdbcTemplate.queryForObject(
                "select count(*) from $table where user_id = ?", Long::class.java, owner.id
            )).isZero()
        }
        register("owner@example.com")
    }

    @Test
    fun `last club manager must transfer management before deleting their account`() {
        val manager = registerWithRoles("manager@example.com", Role.CLUB_MANAGER)
        assertThat(deleteJson("/users/me", manager.accessToken).response.status).isEqualTo(409)
        assertThat(getJson("/users/me", manager.accessToken).response.status).isEqualTo(200)
        registerWithRoles("next@example.com", Role.CLUB_MANAGER)
        assertThat(deleteJson("/users/me", manager.accessToken).response.status).isEqualTo(204)
    }

    private fun jpeg(width: Int): String {
        val output = ByteArrayOutputStream()
        ImageIO.write(BufferedImage(width, 2, BufferedImage.TYPE_INT_RGB), "jpeg", output)
        return Base64.getEncoder().encodeToString(output.toByteArray())
    }
}
