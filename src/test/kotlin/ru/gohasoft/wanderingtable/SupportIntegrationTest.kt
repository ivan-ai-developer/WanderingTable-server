package ru.gohasoft.wanderingtable

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import ru.gohasoft.wanderingtable.support.IntegrationTestBase

class SupportIntegrationTest : IntegrationTestBase() {
    @Test
    fun `a player downloads a localized binary document`() {
        assertThat(getJson("/remote-ui/support").response.status).isEqualTo(401)
        val token = registerWithRoles("support@example.com").accessToken
        assertThat(getJson("/support", token).response.status).isEqualTo(404)
        val ru = getJson("/remote-ui/support?language=ru&dark=false", token).response
        assertThat(ru.status).isEqualTo(200)
        assertThat(ru.contentType).isEqualTo(MediaType.APPLICATION_OCTET_STREAM_VALUE)
        assertThat(ru.contentAsByteArray.decodeToString()).contains("Позвонить в клуб")
        val en = getJson("/remote-ui/support", token).response
        assertThat(en.contentAsByteArray.decodeToString()).contains("Call the club")
        assertThat(getJson("/remote-ui/support?dark=invalid", token).response.status).isEqualTo(400)
    }
}
