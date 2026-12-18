package ru.gohasoft.wanderingtable

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import ru.gohasoft.wanderingtable.database.model.Role
import ru.gohasoft.wanderingtable.support.ClubFixtures
import ru.gohasoft.wanderingtable.support.runConcurrently
import java.time.Instant

class ClubTableIntegrationTest : ClubFixtures() {
    private val manager by lazy { registerWithRoles("tables@example.com", Role.CLUB_MANAGER) }
    private val host by lazy { registerWithRoles("host@example.com", Role.TOURNAMENT_CREATOR) }
    private val game by lazy { createGame() }

    private fun table(name: String) = postJson(
        "/tables", mapOf("name" to name, "description" to "By window"), manager.accessToken
    ).readField("id")

    private val base = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS).plusSeconds(86400)

    @org.springframework.beans.factory.annotation.Autowired
    private lateinit var clubTables: ru.gohasoft.wanderingtable.service.ClubTableService

    @Test
    fun `old event assignments are moved exactly once on startup`() {
        val id = table("Legacy")
        val event = post().readField("id")
        jdbcTemplate.update("update club_tables set event_id = ? where id = ?", event, id)
        clubTables.migrateLegacyBookings()
        clubTables.migrateLegacyBookings()
        val entries = getJson("/tables", manager.accessToken).jsonTree().single().get("reservations")
        assertThat(entries.size()).isEqualTo(1)
        assertThat(entries.single().get("eventId").asString()).isEqualTo(event)
        assertThat(free()).isEmpty()
        assertThat(book(id, 0, 60).response.status).isEqualTo(200)
    }

    @Test
    fun `finishing a running game truncates its booking and preserves the next one`() {
        val id = table("A")
        val guest = registerWithRoles("guest@example.com")
        val start = Instant.now().minusSeconds(600)
        val current = postJson(
            "/events/regular-games",
            body(listOf(id)) + mapOf("startsAt" to start.toString(), "durationMinutes" to 90),
            host.accessToken,
        ).readField("id")
        book(id, 0, 60)
        val url = "/events/$current"
        postJson("$url/join", mapOf<String, String>(), guest.accessToken)
        postJson("$url/start", mapOf<String, String>(), host.accessToken)
        val scores = listOf(mapOf("userId" to host.id, "score" to 2), mapOf("userId" to guest.id, "score" to 1))
        assertThat(postJson("$url/finish", mapOf("results" to scores), host.accessToken).response.status).isEqualTo(200)
        val entries = getJson("/tables?startsAt=${start.minusSeconds(1)}", manager.accessToken)
            .jsonTree().single().get("reservations")
        assertThat(entries.size()).isEqualTo(2)
        assertThat(Instant.parse(entries.first().get("endsAt").asString())).isBeforeOrEqualTo(Instant.now())
        val replacement = postJson(
            "/events/regular-games",
            body(listOf(id)) + mapOf("startsAt" to Instant.now().plusSeconds(60).toString()),
            host.accessToken,
        )
        assertThat(replacement.response.status).isEqualTo(200)
        assertThat(book(id, 0, 60).response.status).isEqualTo(409)
    }

    private fun book(table: String, minute: Int, length: Int) = postJson(
        "/events/regular-games",
        body(listOf(table)) + mapOf(
            "startsAt" to base.plusSeconds(minute * 60L).toString(),
            "durationMinutes" to length,
        ),
        host.accessToken,
    )

    @Test
    fun `adjacent bookings share a table, crossing or enclosing an interval fails`() {
        val id = table("Window")
        val first = book(id, 0, 60).readField("id")
        assertThat(book(id, 60, 120).response.status).isEqualTo(200)
        assertThat(book(id, 59, 2).response.status).isEqualTo(409)
        assertThat(book(id, -1, 200).response.status).isEqualTo(409)
        assertThat(book(id, 15, 5).response.status).isEqualTo(409)
        val end = base.plusSeconds(10800)
        val url = "/tables?startsAt=$base&endsAt=$end"
        val entries = getJson(url, manager.accessToken).jsonTree().single().get("reservations")
        assertThat(entries.size()).isEqualTo(2)
        assertThat(getJson("$url&freeOnly=true", host.accessToken).jsonTree().size()).isZero()
        val after = "/tables?freeOnly=true&startsAt=$end&endsAt=${end.plusSeconds(1800)}"
        assertThat(getJson(after, host.accessToken).jsonTree().size()).isEqualTo(1)
        val release = mapOf("reservationId" to entries.first().get("id").asString(),
            "expectedEventId" to first, "confirmed" to true)
        assertThat(postJson("/tables/$id/release", release, manager.accessToken).response.status).isEqualTo(200)
        assertThat(book(id, 0, 60).response.status).isEqualTo(200)
        assertThat(book(id, 60, 5).response.status).isEqualTo(409)
    }

    @Test
    fun `maintenance has distinct reservations and cannot overwrite a future event`() {
        val id = table("Oak")
        book(id, 90, 60)
        val url = "/tables/$id/maintenance"
        fun schedule(start: Long, end: Long?) = postJson(
            url, mapOf("startsAt" to base.plusSeconds(start).toString(),
                "endsAt" to end?.let { base.plusSeconds(it).toString() }), manager.accessToken
        )
        assertThat(schedule(0, null).response.status).isEqualTo(409)
        assertThat(schedule(60, 60).response.status).isEqualTo(400)
        val a = schedule(0, 1800).jsonTree().get("reservations").single()
        assertThat(schedule(1800, 5400).response.status).isEqualTo(200)
        val data = mapOf("expectedEventId" to a.get("eventId").asString(), "reservationId" to a.get("id").asString())
        assertThat(postJson("/tables/$id/release", data, manager.accessToken).response.status).isEqualTo(200)
        assertThat(postJson("/tables/$id/release", data, manager.accessToken).response.status).isEqualTo(409)
        assertThat(book(id, 0, 30).response.status).isEqualTo(200)
        assertThat(book(id, 30, 30).response.status).isEqualTo(409)
    }

    private fun free() = getJson("/tables?freeOnly=true", host.accessToken)
        .jsonTree().map { it.get("id").asString() }

    private fun body(ids: List<String>) = mapOf(
        "title" to "Friday", "gameId" to game, "tableIds" to ids,
        "startsAt" to Instant.now().plusSeconds(3600).toString(),
        "minParticipants" to 2, "maxParticipants" to 4
    )

    private fun post(vararg ids: String) =
        postJson("/events/regular-games", body(ids.toList()), host.accessToken)

    private fun release(id: String, eventId: String, confirmed: Boolean = false) =
        postJson(
            "/tables/$id/release",
            mapOf("expectedEventId" to eventId, "confirmed" to confirmed),
            manager.accessToken
        ).response.status

    @Test
    fun `only managers can maintain and delete free tables`() {
        val id = table("A")
        assertThat(postJson("/tables", mapOf("name" to "B"), host.accessToken).response.status).isEqualTo(403)
        assertThat(postJson("/tables/$id/maintenance", mapOf<String,String>(), host.accessToken).response.status)
            .isEqualTo(403)
        val blocked = postJson("/tables/$id/maintenance", mapOf<String,String>(), manager.accessToken)
        assertThat(blocked.jsonTree().get("maintenance").asBoolean()).isTrue()
        assertThat(free()).isEmpty()
        assertThat(post(id).response.status).isEqualTo(409)
        assertThat(deleteJson("/tables/$id", manager.accessToken).response.status).isEqualTo(409)
        assertThat(release(id, blocked.readField("eventId"))).isEqualTo(200)
        assertThat(free()).containsExactly(id)
        assertThat(deleteJson("/tables/$id", manager.accessToken).response.status).isEqualTo(204)
        assertThat(free()).isEmpty()
    }

    @Test
    fun `cancellation and stale confirmations cannot release a reassigned table`() {
        val a = table("A")
        val b = table("B")
        val first = post(a, b).readField("id")
        assertThat(free()).isEmpty()
        assertThat(release(a, first)).isEqualTo(409)
        assertThat(release(a, first, true)).isEqualTo(200)
        val next = post(a).readField("id")
        assertThat(release(a, first, true)).isEqualTo(409)
        assertThat(deleteJson("/events/$first", host.accessToken).response.status).isEqualTo(200)
        assertThat(free()).containsExactly(b)
        assertThat(release(a, next, true)).isEqualTo(200)
    }

    @Test
    fun `multi table reservations are atomic under competing publications`() {
        val a = table("A")
        val b = table("B")
        val c = table("C")
        val request = body(listOf(a, b))
        val token = host.accessToken
        val statuses = runConcurrently(2) { index ->
            val ids = if (index == 0) listOf(a, b) else listOf(b, a)
            postJson("/events/regular-games", request + ("tableIds" to ids), token).response.status
        }
        assertThat(statuses).containsExactlyInAnyOrder(200, 409)
        assertThat(post(c, a).response.status).isEqualTo(409)
        assertThat(post(c, c).response.status).isEqualTo(400)
        assertThat(free()).containsExactly(c)
        assertThat(jdbcTemplate.queryForObject("select count(*) from events", Long::class.java)).isEqualTo(1L)
    }

    @Test
    fun `finish releases every table and tournaments use the same inventory`() {
        val a = table("A")
        val b = table("B")
        val guest = registerWithRoles("guest@example.com")
        val id = post(a, b).readField("id")
        val tournament = body(listOf(a, b)) + ("kind" to "SINGLE")
        assertThat(postJson("/events/tournaments", tournament, host.accessToken).response.status).isEqualTo(409)
        postJson("/events/$id/join", mapOf<String,String>(), guest.accessToken)
        postJson("/events/$id/start", mapOf<String,String>(), host.accessToken)
        assertThat(free()).isEmpty()
        val results = listOf(mapOf("userId" to host.id, "score" to 2), mapOf("userId" to guest.id, "score" to 1))
        val finish = postJson("/events/$id/finish", mapOf("results" to results), host.accessToken)
        assertThat(finish.response.status).isEqualTo(200)
        assertThat(free()).containsExactly(a, b)
        assertThat(postJson("/events/tournaments", tournament, host.accessToken).response.status).isEqualTo(200)
        assertThat(free()).isEmpty()
    }
}
