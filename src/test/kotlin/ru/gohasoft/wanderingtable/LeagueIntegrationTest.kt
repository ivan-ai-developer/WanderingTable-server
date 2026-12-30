package ru.gohasoft.wanderingtable

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.MvcResult
import ru.gohasoft.wanderingtable.database.model.Role
import ru.gohasoft.wanderingtable.service.LeagueSeasonJob
import ru.gohasoft.wanderingtable.service.LeagueService
import ru.gohasoft.wanderingtable.support.ClubFixtures
import ru.gohasoft.wanderingtable.support.runConcurrently
import java.time.Instant
import java.time.LocalDate

class LeagueIntegrationTest : ClubFixtures() {
    @Autowired private lateinit var seasons: LeagueSeasonJob
    @Autowired private lateinit var leagues: LeagueService
    private val host by lazy { registerWithRoles("host@example.com", Role.TOURNAMENT_CREATOR) }
    private val guest by lazy { registerWithRoles("guest@example.com") }
    private val third by lazy { registerWithRoles("third@example.com") }

    private fun MvcResult.ok(): MvcResult {
        assertThat(response.status).describedAs(response.contentAsString).isEqualTo(200)
        return this
    }

    @Autowired private lateinit var migration: ru.gohasoft.wanderingtable.service.LeagueScoringMigration

    @Test
    fun `all pairs count in multiplayer and a tie at the top awards one each`() {
        val id = active("POINTS", "opponentGameLimit" to 1)
        join(id, third).ok()
        val match = request(id, 3).ok().readField("id")
        assertThat(request(match).response.status).isEqualTo(404)
        join(match, guest).ok()
        join(match, third).ok()
        start(match).ok()
        postJson("/events/$match/finish", mapOf("results" to listOf(
            mapOf("userId" to host.id, "score" to 4),
            mapOf("userId" to guest.id, "score" to 5),
            mapOf("userId" to third.id, "score" to 5)
        )), host.accessToken).ok()
        val rows = table(id)
        assertThat(rows.getValue(guest.id).get("points").asInt()).isEqualTo(1)
        assertThat(rows.getValue(third.id).get("prizeRank").asInt()).isEqualTo(1)
        assertThat(rows.getValue(host.id).get("prizeRank").asInt()).isEqualTo(3)
        val next = postJson("/events/tournaments/$id/games", mapOf(
            "startsAt" to Instant.now().toString(), "maxParticipants" to 2
        ), guest.accessToken).ok().readField("id")
        assertThat(join(next, third).response.status).isEqualTo(409)
    }

    @Test
    fun `two concurrent wins crossing a threshold use different rewards`() {
        val id = active()
        val first = game(id)
        start(first).ok()
        finish(first).ok()
        val games = listOf(game(id), game(id))
        games.forEach { start(it).ok() }
        assertThat(runConcurrently(2) { finish(games[it]).response.status }).containsOnly(200)
        val row = table(id).getValue(host.id)
        assertThat(row.get("points").asInt()).isEqualTo(17)
        assertThat(row.get("pointsToNextLevel").asInt()).isEqualTo(3)
        val old = getJson("/events/$first", host.accessToken).ok().jsonTree().get("leagueResults")
            .first { it.get("userId").asString() == host.id }
        assertThat(old.get("pointsAfter").asInt()).isEqualTo(6)
    }

    @Test
    fun `existing scoring check is upgraded without changing old results`() {
        val id = active()
        val match = game(id)
        start(match).ok()
        finish(match).ok()
        jdbcTemplate.update("update leagues set scoring_strategy = 'LEVEL_WEIGHTED' where id = ?", id)
        jdbcTemplate.update("delete from league_entries where league_id = ?", id)
        jdbcTemplate.execute("alter table leagues drop constraint if exists leagues_scoring_strategy_check")
        jdbcTemplate.execute("alter table leagues add constraint leagues_scoring_strategy_check check (scoring_strategy = 'LEVEL_WEIGHTED')")
        val args = org.springframework.boot.DefaultApplicationArguments()
        migration.run(args)
        migration.run(args)
        val old = table(id).getValue(host.id)
        assertThat(old.get("gamesPlayed").asInt()).isEqualTo(1)
        assertThat(old.get("points").asInt()).isEqualTo(6)
        jdbcTemplate.update("update leagues set scoring_strategy = 'CLASSIC' where id = ?", id)
    }

    private fun create(type: String = "POINTS", vararg options: Pair<String, Any>): MvcResult {
        val body = mapOf(
            "kind" to "LEAGUE", "title" to "Season", "gameId" to createGame(resultType = type),
            "startsAt" to Instant.now().minusSeconds(600).toString(),
            "endsAt" to Instant.now().plusSeconds(86400).toString(),
            "minParticipants" to 2, "maxParticipants" to 8
        ) + options
        return postJson("/events/tournaments", body, host.accessToken)
    }

    private fun join(id: String, player: AuthenticatedUser) =
        postJson("/events/$id/join", emptyMap<String, Any>(), player.accessToken)

    private fun start(id: String) = postJson("/events/$id/start", emptyMap<String, Any>(), host.accessToken)
    private fun request(id: String, capacity: Int = 2, tables: List<String> = emptyList()) =
        postJson("/events/tournaments/$id/games", mapOf(
            "maxParticipants" to capacity, "startsAt" to Instant.now().plusSeconds(60).toString(),
            "tableIds" to tables, "description" to "Open game"
        ), host.accessToken)

    private fun active(type: String = "POINTS", vararg options: Pair<String, Any>): String {
        val id = create(type, *options).ok().jsonTree().get("event").get("id").asString()
        join(id, guest).ok()
        start(id).ok()
        return id
    }

    private fun table(id: String) = getJson("/events/tournaments/$id/standings", host.accessToken)
        .ok().jsonTree().associateBy { it.get("userId").asString() }

    private fun game(id: String, other: AuthenticatedUser = guest): String {
        val game = request(id).ok().readField("id")
        join(game, other).ok()
        return game
    }

    private fun finish(game: String, other: AuthenticatedUser = guest, field: String = "score",
                       a: Any = 9, b: Any = 2) =
        postJson("/events/$game/finish", mapOf("results" to listOf(
            mapOf("userId" to host.id, field to a), mapOf("userId" to other.id, field to b)
        )), host.accessToken)

    private fun finishLeague(id: String, actor: AuthenticatedUser = host) =
        postJson("/events/tournaments/$id/finish", emptyMap<String, Any>(), actor.accessToken)

    @Test
    fun `early finish preserves scored games and awards prizes only to qualified players`() {
        val id = active("POINTS", "minGamesForPrize" to 2)
        join(id, third).ok()
        for (opponent in listOf(guest, third)) {
            val played = game(id, opponent)
            start(played).ok()
            finish(played, opponent, a = 1, b = 9).ok()
        }
        val running = game(id)
        start(running).ok()
        val planned = request(id).ok().readField("id")
        assertThat(finishLeague(id, guest).response.status).isEqualTo(403)
        assertThat(finishLeague(running).response.status).isEqualTo(404)

        val closed = finishLeague(id).ok().jsonTree()
        assertThat(closed.get("event").get("status").asString()).isEqualTo("FINISHED")
        assertThat(Instant.parse(closed.get("seasonEnd").asString())).isBeforeOrEqualTo(Instant.now())
        assertThat(finishLeague(id).response.status).isEqualTo(409)
        assertThat(finish(running).response.status).isEqualTo(409)
        assertThat(request(id).response.status).isEqualTo(409)
        for (unfinished in listOf(planned, running)) {
            assertThat(getJson("/events/$unfinished", host.accessToken).ok().readField("status")).isEqualTo("CANCELLED")
        }
        val rows = table(id)
        assertThat(rows.getValue(host.id).get("prizeRank").asInt()).isEqualTo(1)
        assertThat(rows.getValue(host.id).get("countedGames").asInt()).isEqualTo(2)
        assertThat(rows.getValue(guest.id).get("points").asInt()).isEqualTo(6)
        assertThat(rows.getValue(guest.id).get("prizeRank").isNull).isTrue()
        assertThat(rows.getValue(third.id).get("prizeRank").isNull).isTrue()
    }

    @Test
    fun `manager can finish running season and release tables but cannot finish before start`() {
        val manager = registerWithRoles("manager@example.com", Role.CLUB_MANAGER)
        val id = create().ok().jsonTree().get("event").get("id").asString()
        assertThat(finishLeague(id, manager).response.status).isEqualTo(409)
        join(id, guest).ok()
        start(id).ok()
        val desk = postJson("/tables", mapOf("name" to "L", "description" to "Room"), manager.accessToken)
            .ok().readField("id")
        request(id, tables = listOf(desk)).ok()
        finishLeague(id, manager).ok()
        assertThat(getJson("/tables", manager.accessToken).jsonTree().single().get("reservations").size()).isZero()
        assertThat(table(id).values.all { it.get("prizeRank").isNull }).isTrue()
    }

    @Test
    fun `booking belongs to a game and cancellation of league releases it`() {
        val manager = registerWithRoles("tables@example.com", Role.CLUB_MANAGER)
        val desk = postJson("/tables", mapOf("name" to "L", "description" to "Room"), manager.accessToken)
            .ok().readField("id")
        val id = active()
        val match = request(id, tables = listOf(desk)).ok().readField("id")
        assertThat(request(id, tables = listOf(desk)).response.status).isEqualTo(409)
        assertThat(getJson("/events/tournaments/$id/games", host.accessToken).jsonTree().size()).isEqualTo(1)
        join(match, guest).ok()
        start(match).ok()
        deleteJson("/events/$id", host.accessToken).ok()
        assertThat(finish(match).response.status).isEqualTo(409)
        assertThat(getJson("/tables", manager.accessToken).jsonTree().single().get("reservations").size()).isZero()
    }

    @Test
    fun `nonplaying organizer needs membership to publish and active season to play`() {
        val id = create("POINTS", "organizerPlays" to false).ok().jsonTree().get("event").get("id").asString()
        assertThat(table(id)).isEmpty()
        join(id, guest).ok()
        join(id, third).ok()
        assertThat(postJson("/events/tournaments/$id/games", mapOf(
            "startsAt" to Instant.now().toString(), "maxParticipants" to 2
        ), guest.accessToken).response.status).isEqualTo(409)
        start(id).ok()
        assertThat(request(id).response.status).isEqualTo(403)
        join(id, host).ok()
        assertThat(request(id, 6).response.status).isEqualTo(400)
        request(id).ok()
    }

    @Test
    fun `active membership, open seats, history and prize eligibility`() {
        val id = active("POINTS", "weeklyGameLimit" to 1, "minGamesForPrize" to 2)
        val first = request(id).ok().jsonTree()
        assertThat(first.get("leagueId").asString()).isEqualTo(id)
        assertThat(first.get("participantsCount").asInt()).isEqualTo(1)
        val match = first.get("id").asString()
        val path = "/events/tournaments/leagues?mine=true&active=true"
        assertThat(getJson(path, third.accessToken).ok().jsonTree().get("totalElements").asInt()).isZero()
        assertThat(join(match, third).response.status).isEqualTo(403)
        join(id, third).ok()
        assertThat(getJson(path, third.accessToken).ok().jsonTree().get("totalElements").asInt()).isEqualTo(1)
        join(match, guest).ok()
        start(match).ok()
        finish(match).ok()
        assertThat(finish(match).response.status).isEqualTo(409)
        val second = game(id, third)
        assertThat(getJson("/events/$second", host.accessToken).ok().jsonTree()
            .get("weeklyLimitReached").asBoolean()).isTrue()
        start(second).ok()
        finish(second, third, a = 1, b = 6).ok()
        val rows = table(id)
        assertThat(rows.getValue(host.id).get("points").asInt()).isEqualTo(6)
        assertThat(rows.getValue(host.id).get("gamesPlayed").asInt()).isEqualTo(2)
        assertThat(rows.getValue(host.id).get("countedGames").asInt()).isEqualTo(1)
        assertThat(rows.getValue(host.id).get("prizeRank").isNull).isTrue()
        assertThat(rows.getValue(guest.id).get("countedGames").asInt()).isEqualTo(1)
        assertThat(rows.getValue(third.id).get("points").asInt()).isEqualTo(6)
        assertThat(rows.getValue(third.id).get("rank").asInt()).isEqualTo(1)
        val history = getJson("/users/${host.id}/games?status=FINISHED", host.accessToken)
            .ok().jsonTree().get("content").associateBy { it.get("id").asString() }
        val record = history.getValue(second).get("leagueResults").first { it.get("userId").asString() == host.id }
        assertThat(record.get("exclusionReason").asString()).isEqualTo("WEEKLY_LIMIT")
        assertThat(record.get("pointsAwarded").asInt()).isZero()
        assertThat(history.getValue(match).get("leagueTitle").asString()).isEqualTo("Season")
    }

    @Test
    fun `race for last seat and for pair limit, cancellation releases the reserve`() {
        val id = active("PLACEMENT", "opponentGameLimit" to 1, "weeklyGameLimit" to 1)
        join(id, third).ok()
        val open = request(id).ok().readField("id")
        val statuses = runConcurrently(2) { join(open, listOf(guest, third)[it]).response.status }
        assertThat(statuses).containsExactlyInAnyOrder(200, 409)
        val games = listOf(game(id), game(id))
        val starts = runConcurrently(2) { start(games[it]).response.status }
        assertThat(starts).containsExactlyInAnyOrder(200, 409)
        deleteJson("/events/${games[starts.indexOf(200)]}", host.accessToken).ok()
        val retry = games[starts.indexOf(409)]
        start(retry).ok()
        finish(retry, field = "place", a = 1, b = 1).ok()
        assertThat(table(id).getValue(host.id).get("points").asInt()).isEqualTo(1)
        val next = request(id, 3).ok().readField("id")
        join(next, third).ok()
        assertThat(join(next, guest).response.status).isEqualTo(409)
    }

    @Test
    fun `classic outcomes and concurrent finishes are counted exactly once`() {
        val id = active("WIN_LOSS", "scoringStrategy" to "CLASSIC", "minGamesForPrize" to 2)
        val games = listOf(game(id), game(id))
        games.forEach { start(it).ok() }
        assertThat(runConcurrently(2) {
            finish(games[it], field = "outcome", a = "WIN", b = "LOSS").response.status
        }).containsOnly(200)
        val winner = table(id).getValue(host.id)
        assertThat(winner.get("points").asInt()).isEqualTo(6)
        assertThat(winner.get("level").isNull).isTrue()
        assertThat(winner.get("prizeRank").asInt()).isEqualTo(1)
    }

    @Test
    fun `registration closes at end, only started games can finish in grace period`() {
        val id = active()
        val started = game(id)
        val pending = game(id)
        val abandoned = game(id)
        start(started).ok()
        start(abandoned).ok()
        jdbcTemplate.update("update leagues set season_end = now() - interval '1 minute' where id = ?", id)
        assertThat(join(id, third).response.status).isEqualTo(409)
        assertThat(start(pending).response.status).isEqualTo(409)
        seasons.closeExpired()
        assertThat(getJson("/events/$pending", host.accessToken).readField("status")).isEqualTo("CANCELLED")
        finish(started).ok()
        jdbcTemplate.update("update leagues set season_end = now() - interval '25 hours' where id = ?", id)
        assertThat(finish(abandoned).response.status).isEqualTo(409)
        seasons.closeExpired()
        assertThat(getJson("/events/$id", host.accessToken).readField("status")).isEqualTo("FINISHED")
        assertThat(getJson("/events/$abandoned", host.accessToken).readField("status")).isEqualTo("CANCELLED")
        assertThat(table(id).getValue(host.id).get("points").asInt()).isEqualTo(6)
    }

    @Test
    fun `league cannot reserve a table`() {
        assertThat(create("POINTS", "tableIds" to listOf("desk")).response.status).isEqualTo(400)
    }

    @Test
    fun `club week changes at local monday midnight`() {
        assertThat(leagues.week(Instant.parse("2026-01-04T20:59:59Z"))).isEqualTo(LocalDate.parse("2025-12-29"))
        assertThat(leagues.week(Instant.parse("2026-01-04T21:00:00Z"))).isEqualTo(LocalDate.parse("2026-01-05"))
    }
}
