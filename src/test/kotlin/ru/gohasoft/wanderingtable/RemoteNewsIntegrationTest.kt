package ru.gohasoft.wanderingtable

import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import ru.gohasoft.wanderingtable.database.model.ObjectId
import ru.gohasoft.wanderingtable.database.model.Role
import ru.gohasoft.wanderingtable.database.model.UserDevice
import ru.gohasoft.wanderingtable.database.repository.UserDeviceRepository
import ru.gohasoft.wanderingtable.remoteui.*
import ru.gohasoft.wanderingtable.support.IntegrationTestBase
import ru.gohasoft.wanderingtable.support.runConcurrently
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.util.Base64
import javax.imageio.ImageIO
import kotlin.test.*

@Import(PushNotificationsIntegrationTest.PushTestConfig::class)
class RemoteNewsIntegrationTest : IntegrationTestBase() {
    @Autowired private lateinit var sender: PushNotificationsIntegrationTest.RecordingPushSender
    @Autowired private lateinit var devices: UserDeviceRepository

    private val path = "/remote-ui/summer"
    private val owner by lazy { registerWithRoles("owner@example.com", Role.CLUB_MANAGER, Role.NEWS_CREATOR) }
    private val token get() = owner.accessToken
    private fun fixture(key: String) = requireNotNull(javaClass.getResource("/remote-ui/components/$key.rc")).readBytes()
    private val original by lazy { componentKeys.associateWith(::fixture) }
    private val updated by lazy { original + ("ru-light" to fixture("alternative")) }
    private val cover by lazy {
        ByteArrayOutputStream().use {
            ImageIO.write(BufferedImage(5, 5, BufferedImage.TYPE_INT_RGB), "jpeg", it)
            it.toByteArray()
        }
    }

    @BeforeEach
    fun reader() {
        sender.sent.clear()
        devices.save(UserDevice(userId = ObjectId(register("reader@example.com")), fcmToken = "test-reader"))
    }

    private fun count(table: String) = jdbcTemplate.queryForObject("select count(*) from $table", Int::class.java)
    private fun note(id: String) = getJson("/notes").jsonTree().path("content").single { it.path("id").asString() == id }
    private fun create(actor: String = token) = assertEquals(200, postJson("$path?kind=COMPONENT", emptyMap<String, String>(), actor).response.status)

    private fun stage(version: Int, cards: Map<String, ByteArray>, actor: String = token, id: String = "summer") {
        val data = VariantUpload(id, "COMPONENT", "1.1.0", cards.mapValues { (_, bytes) ->
            VariantInput(bytes.digest(), Base64.getEncoder().encodeToString(bytes))
        })
        val result = mockMvc.perform(put("/remote-ui/$id/variants").header("Authorization", "Bearer $actor")
            .header("If-Match", "\"draft-$version\"").contentType(MediaType.APPLICATION_JSON).content(json(data))).andReturn()
        assertEquals(200, result.response.status)
    }

    private fun publish(
        version: Int?, cards: Map<String, ByteArray> = original, text: String = "Text", image: ByteArray? = null,
        actor: String = token, status: Int = 200, title: String = "Title", detail: DetailUpload? = null,
    ): tools.jackson.databind.JsonNode {
        val data = NewsUpload(BinaryIndex("1.1.0", cards.mapValues { it.value.digest() }), title, text,
            image?.let { Base64.getEncoder().encodeToString(it) }, detail)
        val result = mockMvc.perform(post("$path/publish-news")
            .header("Authorization", "Bearer $actor")
            .apply { version?.let { header("If-Match", "\"draft-$it\"") } }
            .contentType(MediaType.APPLICATION_JSON).content(json(data))).andReturn()
        assertEquals(status, result.response.status, result.response.contentAsString.take(200))
        return if (status == 200) result.jsonTree() else objectMapper.createObjectNode()
    }

    @Test
    fun `detail changes and rollback keep a single note and push`() {
        create()
        stage(1, original)
        assertEquals(200, postJson("$path-detail?kind=COMPONENT", emptyMap<String, String>(), token).response.status)
        val interactive = original + ("ru-light" to fixture("tournament-detail"))
        stage(1, interactive, id = "summer-detail")
        // A draft suffix is not permission to activate buttons on a standalone component.
        val standalone = mockMvc.perform(post("$path-detail/publish")
            .header("Authorization", "Bearer $token").header("If-Match", "\"draft-2\"")).andReturn()
        assertEquals(400, standalone.response.status)
        fun detail(version: Int, bytes: Map<String, ByteArray>) =
            DetailUpload("summer-detail", "\"draft-$version\"", BinaryIndex("1.1.0", bytes.mapValues { it.value.digest() }))
        publish(2, detail = detail(1, interactive), status = 412)
        val first = publish(2, detail = detail(2, interactive))
        val revision = first.path("document").path("activeRevision").asString()
        val item = note(first.path("newsId").asString())
        assertEquals("summer", item.path("cardDocumentId").asString())
        assertEquals("summer-detail", item.path("detailDocumentId").asString())
        val invalidCard = postJson("/notes", mapOf(
            "title" to "Card", "content" to "Text", "cardDocumentId" to "summer-detail",
        ), token)
        assertEquals(400, invalidCard.response.status)
        publish(3, detail = detail(3, interactive))
        stage(3, updated, id = "summer-detail")
        publish(3, detail = detail(4, updated))
        fun read() = getJson("$path-detail?language=ru", token).response.contentAsByteArray
        assertContentEquals(updated["ru-light"], read())
        val result = mockMvc.perform(post("$path/rollback?revision=$revision")
            .header("Authorization", "Bearer $token").header("If-Match", "\"draft-4\"")).andReturn()
        assertEquals(200, result.response.status)
        assertContentEquals(interactive["ru-light"], read())
        assertEquals(1, sender.sent.size)
    }

    @Test
    fun `retry after lost response and competing first publish create one note and one push`() {
        create()
        stage(1, original)
        val actor = token
        val body = json(NewsUpload(BinaryIndex("1.1.0", original.mapValues { it.value.digest() }), "Title", "Text"))
        val results = runConcurrently(2) {
            mockMvc.perform(post("$path/publish-news").header("Authorization", "Bearer $actor")
                .header("If-Match", "\"draft-2\"").contentType(MediaType.APPLICATION_JSON).content(body))
                .andReturn().response.status
        }
        assertEquals(listOf(200, 412), results.sorted())
        val retry = publish(3)
        assertFalse(retry.path("changed").asBoolean())
        assertEquals(3, retry.path("document").path("editVersion").asInt())
        assertEquals(1, count("notes"))
        assertEquals(1, count("remote_ui_releases"))
        assertEquals(1, count("remote_ui_news"))
        assertEquals(retry.path("newsId").asString(), sender.sent.single().data["noteId"])
        assertEquals("summer", note(retry.path("newsId").asString()).path("cardDocumentId").asString())
    }

    @Test
    fun `native-only edits leave a pending draft alone and rollback restores card text and cover`() {
        create()
        stage(1, original)
        val first = publish(2, image = cover)
        val revision = first.path("document").path("activeRevision").asString()
        val id = first.path("newsId").asString()
        val before = note(id)
        val image = before.path("imageUrl").asString()
        assertContentEquals(cover, getJson("/$image").response.contentAsByteArray)
        val other = postJson("/notes", mapOf("title" to "Shared", "content" to "Other", "cardDocumentId" to "summer"), token).readField("id")
        sender.sent.clear()
        stage(3, updated)
        val text = publish(4, text = "New", image = cover)
        assertTrue(text.path("changed").asBoolean())
        assertEquals(id, text.path("newsId").asString())
        assertEquals(image, note(id).path("imageUrl").asString())
        assertEquals("New", note(id).path("content").asString())
        assertEquals(4, count("remote_ui_binaries"))
        assertContentEquals(original["ru-light"], getJson("$path?language=ru", token).response.contentAsByteArray)
        val changed = publish(5, updated, "New", cover)
        assertEquals(id, changed.path("newsId").asString())
        assertEquals(2, count("remote_ui_news"))
        assertEquals(5, count("remote_ui_binaries"))
        assertContentEquals(updated["ru-light"], getJson("$path?language=ru", token).response.contentAsByteArray)
        publish(6, updated, "Final", title = "Final title")
        assertEquals("Final title", note(id).path("title").asString())
        assertTrue(note(id).path("imageUrl").isNull || !note(id).has("imageUrl"))
        assertEquals(404, getJson("/$image").response.status)
        val rollback = mockMvc.perform(post("$path/rollback?revision=$revision")
            .header("Authorization", "Bearer $token").header("If-Match", "\"draft-7\"")).andReturn()
        assertEquals(200, rollback.response.status)
        val restored = note(id)
        for (field in listOf("title", "content", "createdAt", "ownerId", "cardDocumentId")) {
            assertEquals(before.path(field), restored.path(field))
        }
        assertContentEquals(cover, getJson("/" + restored.path("imageUrl").asString()).response.contentAsByteArray)
        assertFalse(publish(8, image = cover).path("changed").asBoolean())
        assertEquals("Other", note(other).path("content").asString())
        assertContentEquals(original["ru-light"], getJson("$path?language=ru", token).response.contentAsByteArray)
        assertEquals(4, count("remote_ui_releases"))
        assertTrue(sender.sent.isEmpty())
    }

    @Test
    fun `creation needs both roles and later edits still require the component owner`() {
        val manager = registerWithRoles("manager@example.com", Role.CLUB_MANAGER)
        val creator = registerWithRoles("creator@example.com", Role.NEWS_CREATOR)
        create(manager.accessToken)
        stage(1, original, manager.accessToken)
        for (actor in listOf(manager.accessToken, creator.accessToken, token)) publish(2, actor = actor, status = 403)
        assertEquals(0, count("notes"))
        assertEquals(0, count("remote_ui_releases"))
        assertTrue(sender.sent.isEmpty())
        grantRoles(manager.id, Role.NEWS_CREATOR)
        val first = publish(2, actor = login("manager@example.com").accessToken)
        val user = userRepository.findById(manager.id).orElseThrow()
        user.roles = user.roles - Role.NEWS_CREATOR
        userRepository.save(user)
        val next = publish(3, text = "Edited", actor = login("manager@example.com").accessToken)
        assertEquals(first.path("newsId"), next.path("newsId"))
        assertTrue(next.path("changed").asBoolean())
        assertEquals(1, sender.sent.size)
    }

    @Test
    fun `a separate edit or deletion is never silently overwritten or recreated`() {
        create()
        stage(1, original)
        val id = publish(2).path("newsId").asString()
        stage(3, updated)
        assertEquals(200, postJson("/notes", mapOf("id" to id, "title" to "Manual", "content" to "Text"), token).response.status)
        publish(4, updated, status = 409)
        assertEquals("Manual", note(id).path("title").asString())
        assertEquals(204, deleteJson("/notes/$id", token).response.status)
        publish(4, updated, status = 404)
        assertEquals(0, count("notes"))
        assertEquals(1, count("remote_ui_releases"))
        assertEquals(1, sender.sent.size)
    }

    @Test
    fun `failed validation after saving a note rolls back note image history and push`() {
        create()
        stage(1, original)
        publish(null, status = 428)
        publish(1, status = 412)
        publish(2, updated, status = 409)
        publish(2, title = " ", status = 400)
        publish(2, image = byteArrayOf(1), status = 400)
        // Simulate a persisted draft rejected by a stricter player policy at activation.
        val broken = original + ("ru-dark" to byteArrayOf(1))
        fun damageDraft() {
            val draft = RemoteUiSources(documents = broken, formatVersion = "1.1.0")
            jdbcTemplate.update("update remote_ui_documents set draft = ? where id = 'summer'", RemoteUiCodec.encode(draft))
        }
        damageDraft()
        publish(2, broken, "Bad", cover, status = 400)
        assertTrue(sender.sent.isEmpty())
        for (table in listOf("notes", "news_note_images", "remote_ui_releases", "remote_ui_news")) assertEquals(0, count(table))
        stage(2, original)
        val id = publish(3).path("newsId").asString()
        damageDraft()
        publish(4, broken, "Bad", cover, status = 400)
        assertEquals("Text", note(id).path("content").asString())
        assertEquals(0, count("news_note_images"))
        assertEquals(1, count("remote_ui_releases"))
        assertEquals(1, count("remote_ui_news"))
        assertEquals(1, sender.sent.size)
        assertContentEquals(original["ru-light"], getJson("$path?language=ru", token).response.contentAsByteArray)
    }
}
