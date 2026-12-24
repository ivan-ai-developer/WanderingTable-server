package ru.gohasoft.wanderingtable

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.MediaType
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*
import ru.gohasoft.wanderingtable.database.model.Role
import ru.gohasoft.wanderingtable.remoteui.*
import ru.gohasoft.wanderingtable.support.IntegrationTestBase
import ru.gohasoft.wanderingtable.support.runConcurrently
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.*

class RemoteUiIntegrationTest : IntegrationTestBase() {
    @Value("\${local.server.port}") private var port: Int = 0

    private val manager by lazy { registerWithRoles("owner@example.com", Role.CLUB_MANAGER).accessToken }
    private val player by lazy { registerWithRoles("player@example.com").accessToken }

    private fun call(
        method: String, path: String, version: Int? = null, bytes: ByteArray? = null,
        token: String = manager, status: Int = 200, cached: String? = null,
    ): MockHttpServletResponse {
        val request = when (method) {
            "POST" -> post(path)
            "PUT" -> put(path)
            "DELETE" -> delete(path)
            else -> get(path)
        }.header("Authorization", "Bearer $token")
        version?.let { request.header("If-Match", "\"draft-$it\"") }
        cached?.let { request.header("If-None-Match", it) }
        bytes?.let { request.contentType(MediaType.APPLICATION_OCTET_STREAM).content(it) }
        val response = mockMvc.perform(request).andReturn().response
        assertEquals(status, response.status, "$method $path ${response.contentAsString.take(240)}")
        return response
    }

    private fun MockHttpServletResponse.tag() = assertNotNull(getHeader("ETag"))
    private fun MockHttpServletResponse.revision() = objectMapper.readTree(contentAsByteArray).get("activeRevision").asString()
    private fun count(table: String) = jdbcTemplate.queryForObject("select count(*) from $table", Int::class.java)
    private fun ru() = requireNotNull(javaClass.getResource("/support/messages_ru.properties")).readText()

    @Test
    fun `news accepts only published components and preserves the link on legacy edits`() {
        val author = registerWithRoles("reporter@example.com", Role.NEWS_CREATOR).accessToken
        val note = mapOf("title" to "Saturday", "content" to "Native fallback")
        fun save(fields: Map<String, Any>) = postJson("/notes", note + fields, author)
        fun link(id: String) = mapOf("cardDocumentId" to id)
        val path = "/remote-ui/club-card"
        call("POST", "/remote-ui/support")
        call("POST", "$path?kind=COMPONENT")
        for (invalid in listOf("support", "missing", "club-card", "../club-card", "https://example.org")) {
            assertEquals(400, save(link(invalid)).response.status, invalid)
        }
        val layout = TemplateJson.encode(layout { text(string("title"), 18) })
        call("PUT", "$path/layout", 1, layout.toByteArray())
        call("PUT", "$path/locales/en", 2, "title=Saturday".toByteArray())
        call("POST", "$path/publish", 3)
        val card = link("club-card")
        assertEquals(400, save(card + ("removeCard" to true)).response.status)
        val created = save(card)
        assertEquals(200, created.response.status)
        assertEquals("club-card", created.readField("cardDocumentId"))
        val edit = mapOf("id" to created.readField("id"))
        assertEquals("club-card", save(edit).readField("cardDocumentId"))
        for (page in listOf(getJson("/notes"), getJson("/notes/my", author))) {
            val row = page.jsonTree().get("content").single()
            assertEquals("club-card", row.get("cardDocumentId").asString())
            assertEquals("Native fallback", row.get("content").asString())
        }
        val removed = save(edit + ("removeCard" to true))
        assertEquals(200, removed.response.status)
        assertTrue(removed.jsonTree().path("cardDocumentId").isNull)
        assertEquals("club-card", save(edit + card).readField("cardDocumentId"))
    }

    @Test
    fun `only the owner with a current manager role can edit or publish`() {
        val path = "/remote-ui/support"
        assertEquals(401, getJson(path).response.status)
        assertEquals(401, mockMvc.perform(post(path)).andReturn().response.status)
        call("POST", path, token = player, status = 403)
        call("POST", "$path?kind=COMPONENT", status = 400)
        val owner = registerWithRoles("actual-owner@example.com", Role.CLUB_MANAGER)
        val created = call("POST", path, token = owner.accessToken)
        assertEquals("\"draft-1\"", created.tag())
        call("POST", path, status = 409)
        call("GET", "$path/draft", status = 403)
        call("GET", "$path/revisions", status = 403)
        call("PUT", "$path/locales/ru", 1, ru().toByteArray(), status = 403)
        call("POST", "$path/publish", 1, status = 403)
        call("POST", "$path/rollback?revision=${created.revision()}", 1, status = 403)
        call("POST", "$path/publish", 1, token = player, status = 403)
        call("GET", path, token = player)
        val user = userRepository.findById(owner.id).orElseThrow()
        user.roles = setOf(Role.PLAYER)
        userRepository.saveAndFlush(user)
        call("POST", "$path/publish", 1, token = owner.accessToken, status = 403)
    }

    @Test
    fun `only changed languages are compiled and rollback preserves unpublished edits`() {
        val path = "/remote-ui/support"
        val initial = call("GET", "/remote-ui/support?language=ru", token = player)
        val baseline = call("POST", path).revision()
        val ruBefore = call("GET", "$path?language=ru-RU")
        val enBefore = call("GET", "$path?dark=true")
        assertContentEquals(initial.contentAsByteArray, ruBefore.contentAsByteArray)
        assertContains(ruBefore.getHeader("Cache-Control").orEmpty(), "private")
        assertEquals(4, count("remote_ui_binaries"))
        val changed = ru().replace("Чем можем помочь?", "Нужна помощь?").toByteArray()
        call("PUT", "$path/locales/ru", 1, changed)
        val unchanged = call("GET", "/remote-ui/support?language=ru", cached = ruBefore.tag(), status = 304)
        assertTrue(unchanged.contentAsByteArray.isEmpty())
        assertContains(unchanged.getHeader("Cache-Control").orEmpty(), "private")
        val published = call("POST", "$path/publish", 2)
        assertNotEquals(baseline, published.revision())
        assertEquals(6, count("remote_ui_binaries"))
        val updated = call("GET", "/remote-ui/support?language=ru", cached = ruBefore.tag(), token = player)
        assertNotEquals(ruBefore.tag(), updated.tag())
        assertContains(updated.contentAsByteArray.decodeToString(), "Нужна помощь?")
        assertContains(call("GET", "$path?language=ru&dark=true").contentAsByteArray.decodeToString(), "Нужна помощь?")
        call("GET", "/remote-ui/support?language=fr&dark=true", cached = enBefore.tag(), status = 304)
        call("POST", "$path/publish", 3, status = 409)
        call("PUT", "$path/locales/ru", 3, "heading=Incomplete".toByteArray())
        call("POST", "$path/publish", 4, status = 400)
        call("GET", "/remote-ui/support?language=ru", cached = updated.tag(), status = 304)
        assertEquals(2, count("remote_ui_releases"))
        assertEquals(6, count("remote_ui_binaries"))
        call("POST", "$path/rollback?revision=unknown", 4, status = 404)
        val restored = call("POST", "$path/rollback?revision=$baseline", 4)
        assertEquals(baseline, restored.revision())
        val original = call("GET", "/remote-ui/support?language=ru", cached = updated.tag())
        assertEquals(ruBefore.tag(), original.tag())
        assertContentEquals(initial.contentAsByteArray, original.contentAsByteArray)
        call("POST", "$path/publish", 5, status = 400)
        assertEquals(6, count("remote_ui_binaries"))
        val history = call("GET", "$path/revisions").contentAsString
        assertContains(history, baseline)
        assertContains(history, published.revision())
    }

    @Test
    fun `two writers cannot overwrite each other even when racing with the same version`() {
        val path = "/remote-ui/support"
        call("POST", path)
        call("POST", "$path/publish", status = 428)
        val results = runConcurrently(2) { index ->
            mockMvc.perform(
                put("$path/locales/ru")
                    .header("Authorization", "Bearer $manager")
                    .header("If-Match", "\"draft-1\"")
                    .contentType(MediaType.APPLICATION_OCTET_STREAM)
                    .content(ru().replace("Чем можем помочь?", "Правка $index").toByteArray())
            ).andReturn().response.status
        }
        assertEquals(listOf(200, 412), results.sorted())
        call("POST", "$path/publish", 1, status = 412)
        val publishes = runConcurrently(2) {
            mockMvc.perform(
                post("$path/publish")
                    .header("Authorization", "Bearer $manager")
                    .header("If-Match", "\"draft-2\"")
            ).andReturn().response.status
        }
        assertEquals(listOf(200, 412), publishes.sorted())
        assertEquals(2, count("remote_ui_releases"))
        assertEquals("\"draft-3\"", call("GET", "$path/draft").tag())
    }

    @Test
    fun `component and palette revisions are independent from support and invalid input is bounded`() {
        val path = "/remote-ui/card"
        val baseline = call("POST", "/remote-ui/support").revision()
        call("POST", "$path?kind=COMPONENT")
        call("GET", path, token = player, status = 404)
        call("POST", "$path/rollback?revision=$baseline", 1, status = 404)
        call("PUT", "$path/layout", 1, ByteArray(TemplateJson.MAX_BYTES + 1), status = 413)
        call("PUT", "$path/layout", 1, "{}".toByteArray(), status = 400)
        call("PUT", "$path/locales/ru_RU", 1, "x=y".toByteArray(), status = 400)
        call("PUT", "$path/locales/en", 1, byteArrayOf(-1), status = 400)
        call("PUT", "$path/resources/script.jar", 1, byteArrayOf(1), status = 400)
        call("PUT", "$path/resources/a.png", 1, byteArrayOf(1), status = 400)
        call("PUT", "$path/palette", 1, "light.onSurface=white".toByteArray(), status = 400)
        val layout = TemplateJson.encode(layout { text(string("title"), 20) }).toByteArray()
        call("PUT", "$path/layout", 1, layout)
        call("POST", "$path/publish", 2, status = 400)
        call("PUT", "$path/locales/en", 2, "title=Latest news".toByteArray())
        call("POST", "$path/publish", 3)
        val first = call("GET", path, token = player)
        assertContains(first.contentAsByteArray.decodeToString(), "Latest news")
        val palette = DEFAULT_PALETTE.decodeToString().replace("FF1B1830", "FF112233").toByteArray()
        call("PUT", "$path/palette", 4, palette)
        call("POST", "$path/publish", 5)
        assertFalse(first.contentAsByteArray.contentEquals(call("GET", path).contentAsByteArray))
        assertEquals(baseline, call("GET", "/remote-ui/support/draft").revision())
    }

    @Test
    fun `CLI adds a locale and replaces an image over HTTP without uploading layout`(@TempDir dir: File) {
        val env = mapOf("REMOTE_UI_URL" to "http://127.0.0.1:$port", "REMOTE_UI_TOKEN" to manager)
        fun cli(vararg args: String) = remoteUiCommand(args.toList(), env)
        val original = objectMapper.readTree(cli("create", "support", "SCREEN"))
        val layout = original.get("draft").get("layout").asString()
        val french = dir.resolve("messages_fr.properties")
        french.writeText("image=Casque\nheading=Besoin d’aide ?\ndescription=Numéro {phone}\ncall=Appeler")
        cli("put", "support", "1", "locales/fr", french.path)
        cli("publish", "support", "2")
        val before = call("GET", "/remote-ui/support?language=fr-FR").contentAsByteArray
        assertContains(before.decodeToString(), "Besoin d’aide ?")
        assertEquals(6, count("remote_ui_binaries"))
        val picture = dir.resolve("headset.png")
        ImageIO.write(BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), "png", picture)
        cli("put", "support", "3", "resources/headset.png", picture.path)
        val changed = objectMapper.readTree(cli("publish", "support", "4"))
        assertEquals(layout, changed.get("active").get("layout").asString())
        assertEquals(12, count("remote_ui_binaries"))
        val after = call("GET", "/remote-ui/support?language=fr").contentAsByteArray
        assertContains(after.decodeToString(), "Appeler")
        assertTrue(after.size < before.size)
        cli("delete", "support", "5", "locales/fr")
        cli("publish", "support", "6")
        assertContains(call("GET", "/remote-ui/support?language=fr").contentAsByteArray.decodeToString(), "Call the club")
        cli("rollback", "support", "7", original.get("activeRevision").asString())
        assertContains(cli("draft", "support"), original.get("activeRevision").asString())
    }
}
