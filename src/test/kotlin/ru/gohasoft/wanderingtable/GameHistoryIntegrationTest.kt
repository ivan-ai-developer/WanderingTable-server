package ru.gohasoft.wanderingtable

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import ru.gohasoft.wanderingtable.support.ClubFixtures
import java.time.Instant

class GameHistoryIntegrationTest : ClubFixtures() {
    @Test
    fun `history filters by participant and status before counting and paging`() {
        val game = createGame()
        val player = registerWithRoles("player@example.com")
        val host = registerWithRoles("host@example.com")
        val other = registerWithRoles("other@example.com")
        val time = Instant.now().plusSeconds(3600)
        fun finish(guest: AuthenticatedUser, start: Instant): String {
            val id = createRegularGame(game, host, startsAt = start)
            postJson("/events/$id/join", emptyMap<String, Any>(), guest.accessToken)
            postJson("/events/$id/start", emptyMap<String, Any>(), host.accessToken)
            val results = listOf(
                mapOf("userId" to host.id, "score" to 3),
                mapOf("userId" to guest.id, "score" to 2)
            )
            assertThat(postJson("/events/$id/finish", mapOf("results" to results), host.accessToken)
                .response.status).isEqualTo(200)
            return id
        }

        val tied = listOf(finish(player, time), finish(player, time)).sortedDescending()
        val newest = finish(player, time.plusSeconds(60))
        finish(other, time.plusSeconds(120))
        createRegularGame(game, player, startsAt = time.plusSeconds(180))
        val cancelled = createRegularGame(game, player, startsAt = time.plusSeconds(240))
        assertThat(deleteJson("/events/$cancelled", player.accessToken).response.status).isIn(200, 204)

        val path = "/users/${player.id}/games"
        fun page(number: Int) = getJson("$path?status=FINISHED&page=$number&size=2", player.accessToken).jsonTree()
        val first = page(0)
        assertThat(first.get("totalElements").asInt()).isEqualTo(3)
        assertThat(first.get("totalPages").asInt()).isEqualTo(2)
        assertThat(first.get("content").map { it.get("id").asString() }).containsExactly(newest, tied.first())
        assertThat(page(1).get("content").map { it.get("id").asString() }).containsExactly(tied.last())
        assertThat(page(2).get("content").size()).isZero()
        assertThat(getJson(path, player.accessToken).jsonTree().get("totalElements").asInt()).isEqualTo(5)
    }
}
