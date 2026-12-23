package ru.gohasoft.wanderingtable

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.DefaultApplicationArguments
import org.springframework.transaction.annotation.Transactional
import ru.gohasoft.wanderingtable.database.model.Role
import ru.gohasoft.wanderingtable.service.NewsContentMigration
import ru.gohasoft.wanderingtable.support.IntegrationTestBase
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.util.Base64
import javax.imageio.ImageIO

class NewsNoteIntegrationTest : IntegrationTestBase() {

    @Autowired
    private lateinit var contentMigration: NewsContentMigration

    @Test
    fun `long news content survives publishing with a cover and editing`() {
        val author = registerWithRoles("long-news@example.com", Role.NEWS_CREATOR)
        val content = "Я".repeat(1_129)
        val created = postJson(
            "/notes",
            mapOf("title" to "Анонс", "content" to content, "imageBase64" to jpeg(4)),
            author.accessToken
        )
        assertThat(created.response.status).isEqualTo(200)
        assertThat(created.readField("content")).isEqualTo(content)
        assertThat(getJson("/notes").jsonTree().get("content").get(0).get("content").asString())
            .isEqualTo(content)

        val edited = "Изменения\n$content\nКонец"
        val updated = postJson(
            "/notes",
            mapOf("id" to created.readField("id"), "title" to "Анонс", "content" to edited),
            author.accessToken
        )
        assertThat(updated.response.status).isEqualTo(200)
        val item = getJson("/notes/my", author.accessToken).jsonTree().get("content").get(0)
        assertThat(item.get("content").asString()).isEqualTo(edited)
        assertThat(item.get("imageUrl").asString()).isEqualTo(created.readField("imageUrl"))
    }

    @Test
    @Transactional
    fun `migration keeps legacy notes and can run again after a long post`() {
        jdbcTemplate.execute("alter table notes alter column content type varchar(255)")
        val original = "Я".repeat(255)
        jdbcTemplate.update(
            "insert into notes (id, title, content, created_at, owner_id) values ('old', 'News', ?, now(), 'owner')",
            original
        )
        fun storedContent() = jdbcTemplate.queryForObject("select content from notes where id = 'old'", String::class.java)

        contentMigration.run(DefaultApplicationArguments())
        assertThat(storedContent()).isEqualTo(original)
        val extended = original + "!"
        jdbcTemplate.update("update notes set content = ? where id = 'old'", extended)
        contentMigration.run(DefaultApplicationArguments())
        assertThat(storedContent()).isEqualTo(extended)
    }

    /** Регрессия: путь создания заметки падал — в `findById` уходил null. */
    @Test
    fun `creates a note without an id`() {
        val author = registerWithRoles("author@example.com", Role.NEWS_CREATOR)

        val result = postJson(
            "/notes",
            mapOf("title" to "Турнир в субботу", "content" to "Ждём всех"),
            author.accessToken
        )

        assertThat(result.response.status).isEqualTo(200)
        assertThat(result.readField("id")).isNotBlank()
        assertThat(result.readField("title")).isEqualTo("Турнир в субботу")
    }

    @Test
    fun `player without NEWS_CREATOR cannot publish news`() {
        val player = registerWithRoles("plainplayer@example.com")

        val result = postJson("/notes", mapOf("title" to "Fake", "content" to ""), player.accessToken)

        assertThat(result.response.status).isEqualTo(403)
    }

    @Test
    fun `updates own note preserving createdAt`() {
        val author = registerWithRoles("updater@example.com", Role.NEWS_CREATOR)
        val created = postJson("/notes", mapOf("title" to "V1", "content" to "a"), author.accessToken)
        val id = created.readField("id")
        val createdAt = created.readField("createdAt")

        val updated = postJson(
            "/notes",
            mapOf("id" to id, "title" to "V2", "content" to "b"),
            author.accessToken
        )

        assertThat(updated.readField("title")).isEqualTo("V2")
        assertThat(updated.readField("createdAt")).isEqualTo(createdAt)
    }

    @Test
    fun `author can edit after losing the right to publish and manager can edit without taking ownership`() {
        val author = registerWithRoles("author@example.com", Role.NEWS_CREATOR)
        val manager = registerWithRoles("manager@example.com", Role.CLUB_MANAGER)
        val body = mapOf("title" to "First", "content" to "Text")
        val created = postJson("/notes", body, author.accessToken)
        val id = created.readField("id")

        val revoke = patchJson("/users/${author.id}/roles", mapOf("roles" to listOf("PLAYER")), manager.accessToken)
        assertThat(revoke.response.status).isEqualTo(200)
        for (actor in listOf(author, manager)) {
            assertThat(postJson("/notes", body, actor.accessToken).response.status).isEqualTo(403)
            val edit = body + mapOf("id" to id, "title" to "Edited by ${actor.id}")
            val updated = postJson("/notes", edit, actor.accessToken)
            assertThat(updated.response.status).isEqualTo(200)
            assertThat(updated.readField("title")).isEqualTo(edit.getValue("title"))
            assertThat(updated.readField("ownerId")).isEqualTo(author.id)
            assertThat(updated.readField("createdAt")).isEqualTo(created.readField("createdAt"))
        }
        assertThat(getJson("/notes/my", manager.accessToken).jsonTree().get("totalElements").asLong()).isZero()
    }

    @Test
    fun `an edit cannot republish a deleted note`() {
        val author = registerWithRoles("author@example.com", Role.NEWS_CREATOR)
        val body = mapOf("title" to "News", "content" to "Text")
        val created = postJson("/notes", body, author.accessToken)
        val id = created.readField("id")
        assertThat(deleteJson("/notes/$id", author.accessToken).response.status).isEqualTo(204)
        assertThat(postJson("/notes", body + ("id" to id), author.accessToken).response.status).isEqualTo(404)
        assertThat(getJson("/notes").jsonTree().get("totalElements").asLong()).isZero()
    }

    @Test
    fun `feed and own notes link the public JPEG which can be preserved replaced and removed`() {
        val author = registerWithRoles("author@example.com", Role.NEWS_CREATOR)
        val manager = registerWithRoles("manager@example.com", Role.CLUB_MANAGER)
        val first = jpeg(5)
        val second = jpeg(8)
        val body = mapOf("title" to "News", "content" to "Text")
        val created = postJson("/notes", body + ("imageBase64" to first), author.accessToken)
        val id = created.readField("id")
        val url = created.readField("imageUrl")
        assertThat(url).startsWith("notes/$id/image?v=")
        val photo = getJson("/$url").response
        assertThat(photo.status).isEqualTo(200)
        assertThat(photo.contentType).isEqualTo("image/jpeg")
        assertThat(photo.contentAsByteArray).isEqualTo(Base64.getDecoder().decode(first))

        for (response in listOf(getJson("/notes"), getJson("/notes/my", author.accessToken))) {
            val item = response.jsonTree().get("content").get(0)
            assertThat(item.get("imageUrl").asString()).isEqualTo(url)
            assertThat(item.has("imageBase64")).isFalse()
        }

        val edit = body + mapOf("id" to id, "title" to "Edited")
        assertThat(postJson("/notes", edit, manager.accessToken).readField("imageUrl")).isEqualTo(url)
        val updated = postJson("/notes", edit + ("imageBase64" to second), manager.accessToken)
        val newUrl = updated.readField("imageUrl")
        assertThat(newUrl).isNotEqualTo(url)
        assertThat(getJson("/$url").response.status).isEqualTo(404)
        assertThat(getJson("/$newUrl").response.contentAsByteArray).isEqualTo(Base64.getDecoder().decode(second))

        val removed = postJson("/notes", edit + ("removeImage" to true), author.accessToken)
        assertThat(removed.response.status).isEqualTo(200)
        assertThat(removed.jsonTree().get("imageUrl").isNull).isTrue()
        assertThat(getJson("/notes/$id/image").response.status).isEqualTo(404)

        val added = postJson("/notes", edit + ("imageBase64" to first), author.accessToken)
        assertThat(getJson("/" + added.readField("imageUrl")).response.status).isEqualTo(200)
        assertThat(deleteJson("/notes/$id", manager.accessToken).response.status).isEqualTo(204)
        assertThat(jdbcTemplate.queryForObject("select count(*) from news_note_images", Long::class.java)).isEqualTo(0L)
    }

    @Test
    fun `invalid images and conflicting edits leave the note unchanged`() {
        val author = registerWithRoles("author@example.com", Role.NEWS_CREATOR)
        val other = registerWithRoles("other@example.com", Role.NEWS_CREATOR)
        val original = mapOf("title" to "Original", "content" to "Text", "imageBase64" to jpeg(4))
        val created = postJson("/notes", original, author.accessToken)
        val edit = original + mapOf("id" to created.readField("id"), "title" to "Edit")
        for (bad in listOf("!!", "aGVsbG8=", jpeg(4097))) {
            assertThat(postJson("/notes", edit + ("imageBase64" to bad), author.accessToken).response.status)
                .isEqualTo(400)
        }
        assertThat(postJson("/notes", edit + ("removeImage" to true), author.accessToken).response.status)
            .isEqualTo(400)
        assertThat(postJson("/notes", edit + ("imageBase64" to jpeg(20)), other.accessToken).response.status)
            .isEqualTo(403)
        val current = getJson("/notes").jsonTree().get("content").get(0)
        assertThat(current.get("title").asString()).isEqualTo("Original")
        assertThat(current.get("imageUrl").asString()).isEqualTo(created.readField("imageUrl"))
    }

    private fun jpeg(width: Int): String {
        val output = ByteArrayOutputStream()
        ImageIO.write(BufferedImage(width, 2, BufferedImage.TYPE_INT_RGB), "jpeg", output)
        return Base64.getEncoder().encodeToString(output.toByteArray())
    }

    @Test
    fun `cannot modify someone else's note`() {
        val owner = registerWithRoles("owner@example.com", Role.NEWS_CREATOR)
        val other = registerWithRoles("intruder@example.com", Role.NEWS_CREATOR)
        val id = postJson("/notes", mapOf("title" to "Mine", "content" to ""), owner.accessToken)
            .readField("id")

        val result = postJson(
            "/notes",
            mapOf("id" to id, "title" to "Hijacked", "content" to ""),
            other.accessToken
        )

        assertThat(result.response.status).isEqualTo(403)
    }

    /** Регрессия: удаление чужой заметки возвращало 200, ничего не удаляя. */
    @Test
    fun `deleting someone else's note returns 403`() {
        val owner = registerWithRoles("delowner@example.com", Role.NEWS_CREATOR)
        val other = registerWithRoles("delintruder@example.com", Role.NEWS_CREATOR)
        val id = postJson("/notes", mapOf("title" to "Mine", "content" to ""), owner.accessToken)
            .readField("id")

        val result = deleteJson("/notes/$id", other.accessToken)

        assertThat(result.response.status).isEqualTo(403)
        assertThat(getJson("/notes").jsonTree().get("totalElements").asLong()).isEqualTo(1)
    }

    /** Регрессия: отсутствующая заметка отдавала 500 через IllegalArgumentException. */
    @Test
    fun `deleting a missing note returns 404`() {
        val author = registerWithRoles("del404@example.com", Role.NEWS_CREATOR)

        val result = deleteJson("/notes/does-not-exist", author.accessToken)

        assertThat(result.response.status).isEqualTo(404)
    }

    @Test
    fun `owner deletes own note`() {
        val author = registerWithRoles("selfdelete@example.com", Role.NEWS_CREATOR)
        val id = postJson("/notes", mapOf("title" to "Bye", "content" to ""), author.accessToken)
            .readField("id")

        assertThat(deleteJson("/notes/$id", author.accessToken).response.status).isEqualTo(204)
        assertThat(getJson("/notes").jsonTree().get("totalElements").asLong()).isEqualTo(0)
    }

    @Test
    fun `club manager deletes any note`() {
        val manager = registerWithRoles("newsmanager@example.com", Role.CLUB_MANAGER)
        val author = registerWithRoles("someauthor@example.com", Role.NEWS_CREATOR)
        val id = postJson("/notes", mapOf("title" to "Spam", "content" to ""), author.accessToken)
            .readField("id")

        assertThat(deleteJson("/notes/$id", manager.accessToken).response.status).isEqualTo(204)
    }

    @Test
    fun `news feed is readable without a token and is paginated`() {
        val author = registerWithRoles("feed@example.com", Role.NEWS_CREATOR)
        repeat(3) { i ->
            postJson("/notes", mapOf("title" to "News $i", "content" to ""), author.accessToken)
        }

        val result = getJson("/notes?page=0&size=2")

        assertThat(result.response.status).isEqualTo(200)
        val body = result.jsonTree()
        assertThat(body.get("content").size()).isEqualTo(2)
        assertThat(body.get("totalElements").asLong()).isEqualTo(3)
        assertThat(body.get("totalPages").asInt()).isEqualTo(2)
    }

    @Test
    fun `own notes endpoint requires a token`() {
        assertThat(getJson("/notes/my").response.status).isEqualTo(401)
    }

    @Test
    fun `rejects a blank title`() {
        val author = registerWithRoles("blanktitle@example.com", Role.NEWS_CREATOR)

        val result = postJson("/notes", mapOf("title" to "  ", "content" to ""), author.accessToken)

        assertThat(result.response.status).isEqualTo(400)
    }
}
