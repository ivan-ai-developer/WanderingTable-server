package ru.gohasoft.wanderingtable

import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.transaction.support.TransactionTemplate
import ru.gohasoft.wanderingtable.database.repository.RemoteUiStore
import org.springframework.http.MediaType
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*
import ru.gohasoft.wanderingtable.database.model.Role
import ru.gohasoft.wanderingtable.remoteui.*
import ru.gohasoft.wanderingtable.support.IntegrationTestBase
import ru.gohasoft.wanderingtable.support.runConcurrently
import kotlin.test.*

class RemoteUiIntegrationTest : IntegrationTestBase() {
    @Autowired private lateinit var store: RemoteUiStore
    @Autowired private lateinit var tx: TransactionTemplate
    private val owner by lazy { registerWithRoles("owner@example.com", Role.CLUB_MANAGER) }
    private val manager get() = owner.accessToken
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
        bytes?.let {
            val type = if (path.endsWith("/variants")) MediaType.APPLICATION_JSON else MediaType.APPLICATION_OCTET_STREAM
            request.contentType(type).content(it)
        }
        val response = mockMvc.perform(request).andReturn().response
        assertEquals(status, response.status, "$method $path ${response.contentAsString.take(240)}")
        return response
    }

    private fun MockHttpServletResponse.tag() = assertNotNull(getHeader("ETag"))
    private fun MockHttpServletResponse.revision() = objectMapper.readTree(contentAsByteArray).get("activeRevision").asString()
    private fun count(table: String) = jdbcTemplate.queryForObject("select count(*) from $table", Int::class.java)

    private fun fixture(key: String) =
        requireNotNull(javaClass.getResource("/remote-ui/components/$key.rc")).readBytes()

    private val tournament by lazy { componentKeys.associateWith(::fixture) }

    private fun upload(
        documents: Map<String, ByteArray> = tournament,
        include: Set<String> = documents.keys,
        id: String = "summer",
    ) = objectMapper.writeValueAsBytes(VariantUpload(id, "COMPONENT", "1.1.0", documents.mapValues { (key, bytes) ->
        VariantInput(bytes.digest(), if (key in include) java.util.Base64.getEncoder().encodeToString(bytes) else null)
    }))

    @Test
    fun `binary drafts reuse only identical active variants and rollback restores every tag`() {
        val path = "/remote-ui/summer"
        fun url(key: String) = "$path?language=${key.take(2)}&dark=${key.endsWith("dark")}"
        call("POST", "$path?kind=COMPONENT")
        call("PUT", "$path/variants", 1, upload(include = emptySet()), status = 400)
        val staged = call("PUT", "$path/variants", 1, upload())
        assertEquals("\"draft-2\"", staged.tag())
        call("GET", url("ru-light"), status = 404)
        call("PUT", "$path/locales/ru", 2, "title=Changed".toByteArray(), status = 404)
        val baseline = call("POST", "$path/publish", 2).revision()
        val info = objectMapper.readTree(call("GET", "$path/draft").contentAsByteArray).path("active").path("binary")
        assertEquals("1.1.0", info.path("formatVersion").asString())
        val tags = tournament.mapValues { (key, bytes) ->
            assertEquals(bytes.digest(), info.path("variants").path(key).asString())
            val response = call("GET", url(key), token = player)
            assertContentEquals(bytes, response.contentAsByteArray)
            response.tag()
        }
        assertEquals(4, count("remote_ui_binaries"))
        val alternative = fixture("alternative")
        val edited = tournament + ("ru-light" to alternative)
        call("PUT", "$path/variants", 3, upload(edited, emptySet()), status = 400)
        call("PUT", "$path/variants", 3, upload(edited, setOf("ru-light")))
        call("GET", "$path?language=ru-RU", cached = tags.getValue("ru-light"), status = 304)
        val second = call("POST", "$path/publish", 4).revision()
        assertNotEquals(baseline, second)
        assertEquals(5, count("remote_ui_binaries"))
        val updated = call("GET", "$path?language=ru-RU", cached = tags.getValue("ru-light"))
        assertContentEquals(alternative, updated.contentAsByteArray)
        assertNotEquals(tags["ru-light"], updated.tag())
        for ((key, tag) in tags - "ru-light") {
            assertEquals(tag, call("GET", url(key), cached = tag, status = 304).tag())
        }
        call("POST", "$path/publish", 5, status = 409)
        call("PUT", "$path/variants", 5, upload(edited + ("ru-light" to alternative.dropLast(1).toByteArray())), status = 400)
        call("GET", url("ru-light"), cached = updated.tag(), status = 304)
        val history = call("GET", "$path/revisions").contentAsString
        assertContains(history, baseline)
        assertContains(history, second)
        call("POST", "$path/rollback?revision=$baseline", 5)
        for ((key, tag) in tags) call("GET", url(key), cached = tag, status = 304)
        // The unpublished draft and the previous release cannot supply a missing payload.
        call("PUT", "$path/variants", 6, upload(edited, emptySet()), status = 400)
        assertEquals(2, count("remote_ui_releases"))
        assertEquals(5, count("remote_ui_binaries"))
    }

    @Test
    fun `binary endpoint checks role ownership version size and set before replacing a draft`() {
        val path = "/remote-ui/summer"
        val target = "$path/variants"
        val data = upload()
        val other = registerWithRoles("other-owner@example.com", Role.CLUB_MANAGER).accessToken
        call("POST", "$path?kind=COMPONENT")
        call("POST", "/remote-ui/support")
        call("PUT", "/remote-ui/support/variants", 1, data, status = 400)
        assertEquals(401, mockMvc.perform(put(target).contentType(MediaType.APPLICATION_JSON).content(data))
            .andReturn().response.status)
        for (actor in listOf(player, other)) call("PUT", target, 1, data, token = actor, status = 403)
        call("PUT", target, bytes = data, status = 428)
        call("PUT", target, 2, data, status = 412)
        call("PUT", target, 1, ByteArray(MAX_UPLOAD_BYTES + 1), status = 413)
        val json = data.decodeToString()
        for (bad in listOf(
            upload(id = "other"), upload(tournament - "en-light"), upload(tournament + ("fr-dark" to fixture("ru-dark"))),
            json.replace("COMPONENT", "SCREEN").toByteArray(),
            json.replace("1.1.0", "1.2.0").toByteArray(),
            json.replace(tournament.getValue("ru-light").digest(), "0".repeat(64)).toByteArray(),
            json.replaceFirst("{", "{\"id\":\"summer\",").toByteArray(),
            json.replaceFirst("{", "{\"extra\":1,").toByteArray(),
            (json + "{}").toByteArray(), upload(tournament + ("en-light" to ByteArray(MAX_DOCUMENT_BYTES + 1))),
        )) call("PUT", target, 1, bad, status = 400)
        assertEquals("\"draft-1\"", call("GET", "$path/draft").tag())
        val token = manager
        val results = runConcurrently(2) {
            mockMvc.perform(put(target).contentType(MediaType.APPLICATION_JSON).content(data)
                .header("Authorization", "Bearer $token").header("If-Match", "\"draft-1\""))
                .andReturn().response.status
        }
        assertEquals(listOf(200, 412), results.sorted())
    }

    @Test
    fun `old card manifests and bytes remain readable after migration and rollback`() {
        val path = "/remote-ui/summer"
        val first = restoreLegacy(store, tx, "summer", owner.id)
        call("POST", "$path/publish", 4, status = 409)
        val legacy = call("GET", path).tag()
        call("PUT", "$path/variants", 4, upload(include = emptySet()), status = 400)
        call("PUT", "$path/variants", 4, upload())
        val second = call("POST", "$path/publish", 5).revision()
        val binary = call("GET", "$path?language=en").tag()
        call("POST", "$path/rollback?revision=$first", 6)
        call("GET", path, status = 304, cached = legacy)
        call("POST", "$path/rollback?revision=$second", 7)
        call("GET", "$path?language=en", status = 304, cached = binary)
        call("PUT", "$path/layout", 8, "obsolete".toByteArray(), status = 404)
        call("GET", path, status = 304, cached = binary)
    }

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
        call("PUT", "$path/variants", 1, upload(id = "club-card"))
        call("POST", "$path/publish", 2)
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
        call("PUT", "$path/variants", 1, upload(), status = 403)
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
    fun `support publishes a new phone in all variants and rollback restores the old number`() {
        val path = "/remote-ui/support"
        val first = call("POST", path)
        fun phone(response: MockHttpServletResponse) =
            objectMapper.readTree(response.contentAsByteArray).path("supportPhone").asString()
        val original = phone(first)
        val next = "+7 322 888 22 08"
        val documents = ru.gohasoft.wanderingtable.service.SupportDocumentService(next).sources.documents
        fun body(number: String, docs: Map<String, ByteArray> = documents) =
            objectMapper.writeValueAsBytes(VariantUpload("support", "SCREEN", "1.1.0", docs.mapValues { (_, bytes) ->
                VariantInput(bytes.digest(), java.util.Base64.getEncoder().encodeToString(bytes))
            }, supportPhone = number))
        val ru = "$path?language=ru"
        val old = call("GET", ru, token = player)
        call("PUT", "$path/variants", 1, body(original), status = 400)
        call("PUT", "$path/variants", 1, body(next, documents + ("ru-light" to old.contentAsByteArray)), status = 400)
        assertEquals(original, phone(call("PUT", "$path/variants", 1, body(next))))
        call("GET", ru, token = player, cached = old.tag(), status = 304)
        assertEquals(next, phone(call("POST", "$path/publish", 2)))
        assertEquals(next, phone(call("GET", "$path/draft")))
        for ((key, bytes) in documents) {
            val url = "$path?language=${key.take(2)}&dark=${key.endsWith("dark")}"
            val result = call("GET", url, token = player, cached = old.tag())
            assertContentEquals(bytes, result.contentAsByteArray)
            assertContains(bytes.decodeToString(), next)
            assertContains(bytes.decodeToString(), next.replace(" ", ""))
        }
        val restored = call("POST", "$path/rollback?revision=${first.revision()}", 3)
        assertEquals(original, phone(restored))
        assertContentEquals(old.contentAsByteArray, call("GET", ru, token = player).contentAsByteArray)
    }

    @Test
    fun `a fresh installation starts with the Android export and the same managed release`() {
        val path = "/remote-ui/support"
        fun url(key: String) = "$path?language=${key.take(2)}-CA&dark=${key.endsWith("dark")}"
        val screens = componentKeys.associateWith { key ->
            requireNotNull(javaClass.getResource("/remote-ui/support/$key.rc")).readBytes()
        }
        fun uploadScreen(docs: Map<String, ByteArray> = screens) = objectMapper.writeValueAsBytes(
            VariantUpload("support", "SCREEN", "1.1.0", docs.mapValues { (_, bytes) ->
                VariantInput(bytes.digest(), java.util.Base64.getEncoder().encodeToString(bytes))
            })
        )

        val fallback = screens.keys.associateWith { call("GET", url(it), token = player).contentAsByteArray }
        val created = call("POST", path)
        val first = created.revision()
        assertEquals("+7 910 820 26 00", objectMapper.readTree(created.contentAsByteArray).path("supportPhone").asString())
        assertEquals(first, call("GET", "$path/draft").revision())
        for ((key, bytes) in screens) {
            assertContentEquals(bytes, fallback[key])
            assertContentEquals(bytes, call("GET", url(key)).contentAsByteArray)
        }
        val data = uploadScreen()
        call("POST", "/remote-ui/other", status = 400)
        call("POST", "/remote-ui/card?kind=COMPONENT")
        call("PUT", "/remote-ui/card/variants", 1, upload(screens, id = "card"), status = 400)
        val stranger = registerWithRoles("other@example.com", Role.CLUB_MANAGER).accessToken
        for (actor in listOf(player, stranger)) call("PUT", "$path/variants", 1, data, token = actor, status = 403)
        call("PUT", "$path/variants", 1, uploadScreen(screens + ("ru-dark" to fixture("ru-dark"))), status = 400)
        call("POST", "$path/publish", 1, status = 409)
        assertEquals(1, count("remote_ui_releases"))
        assertEquals(4, count("remote_ui_binaries"))
        assertContentEquals(screens["en-dark"], call("GET", "$path?language=de&dark=true").contentAsByteArray)
    }

    @Test
    fun `support from a previous server retains its four ETags and draft through upgrades and rollback`() {
        val path = "/remote-ui/support"
        val first = restoreLegacy(store, tx, "support", owner.id)
        val info = objectMapper.readTree(call("GET", "$path/draft").contentAsByteArray)
        assertEquals(info.path("draft"), info.path("active"))
        assertEquals(1, info.path("draft").path("schemaVersion").asInt())
        call("POST", "$path/publish", 4, status = 409)
        fun url(key: String) = "$path?language=${key.take(2)}-CA&dark=${key.endsWith("dark")}"
        val previous = componentKeys.associateWith { key -> call("GET", url(key), token = player) }
        val screens = componentKeys.associateWith { key ->
            requireNotNull(javaClass.getResource("/remote-ui/support/$key.rc")).readBytes()
        }
        val body = VariantUpload("support", "SCREEN", "1.1.0", screens.mapValues { (_, bytes) ->
            VariantInput(bytes.digest(), java.util.Base64.getEncoder().encodeToString(bytes))
        })
        call("PUT", "$path/variants", 4, objectMapper.writeValueAsBytes(body))
        call("POST", "$path/publish", 4, status = 412)
        call("GET", path, cached = previous.getValue("en-light").tag(), status = 304)
        val release = call("POST", "$path/publish", 5).revision()
        val published = screens.mapValues { (key, bytes) ->
            val response = call("GET", url(key), token = player, cached = previous.getValue(key).tag())
            assertContentEquals(bytes, response.contentAsByteArray)
            call("GET", url(key), token = player, cached = response.tag(), status = 304)
            response.tag()
        }
        val draft = objectMapper.readTree(call("GET", "$path/draft").contentAsByteArray).path("draft")
        val rollback = call("POST", "$path/rollback?revision=$first", 6)
        assertEquals(draft, objectMapper.readTree(rollback.contentAsByteArray).path("draft"))
        for ((key, old) in previous) {
            val response = call("GET", url(key), cached = published.getValue(key))
            assertContentEquals(old.contentAsByteArray, response.contentAsByteArray)
            assertEquals(old.tag(), response.tag())
        }
        call("POST", "$path/rollback?revision=$release", 7)
        for ((key, tag) in published) call("GET", url(key), cached = tag, status = 304)
        assertEquals(2, count("remote_ui_releases"))
        assertEquals(8, count("remote_ui_binaries"))
    }

    @Test
    fun `concurrent publications use a single version and obsolete edits cannot touch a draft`() {
        val path = "/remote-ui/summer"
        call("POST", "$path?kind=COMPONENT")
        call("POST", "$path/publish", status = 428)
        for (part in listOf("layout", "palette", "locales/ru", "resources/icon.png")) {
            call("PUT", "$path/$part", 1, byteArrayOf(1), status = 404)
        }
        call("DELETE", "$path/locales/ru", 1, status = 404)
        call("PUT", "$path/variants", 1, upload())
        call("POST", "$path/publish", 1, status = 412)
        val publishes = runConcurrently(2) {
            mockMvc.perform(
                post("$path/publish")
                    .header("Authorization", "Bearer $manager")
                    .header("If-Match", "\"draft-2\"")
            ).andReturn().response.status
        }
        assertEquals(listOf(200, 412), publishes.sorted())
        assertEquals(1, count("remote_ui_releases"))
        assertEquals("\"draft-3\"", call("GET", "$path/draft").tag())
    }
}
