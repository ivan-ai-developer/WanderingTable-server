package ru.gohasoft.wanderingtable

import org.junit.jupiter.api.Test
import org.springframework.transaction.support.TransactionTemplate
import ru.gohasoft.wanderingtable.database.repository.RemoteUiStore
import ru.gohasoft.wanderingtable.remoteui.*
import tools.jackson.databind.json.JsonMapper
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextHolder
import org.testcontainers.containers.PostgreSQLContainer
import ru.gohasoft.wanderingtable.service.RemoteUiReader
import ru.gohasoft.wanderingtable.service.RemoteUiService
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** A separate database so closing the test suite's create-drop context cannot fake a restart. */
class RemoteUiRestartIntegrationTest {
    @Test
    fun `a cold application restores the draft active bytes and rollback history`() {
        PostgreSQLContainer<Nothing>("postgres:15").use { postgres ->
            postgres.start()
            fun start() = SpringApplicationBuilder(WanderingtableApplication::class.java)
                .profiles("test")
                .run(
                    "--server.address=127.0.0.1", "--server.port=0",
                    "--spring.datasource.url=${postgres.jdbcUrl}",
                    "--spring.datasource.username=${postgres.username}",
                    "--spring.datasource.password=${postgres.password}",
                    "--spring.jpa.hibernate.ddl-auto=update"
                )

            val owner = "manager"
            SecurityContextHolder.getContext().authentication = UsernamePasswordAuthenticationToken(
                owner, null, listOf(SimpleGrantedAuthority("ROLE_CLUB_MANAGER"))
            )
            try {
                val (first, live, version) = start().use { app ->
                    val editor = app.getBean(RemoteUiService::class.java)
                    val initial = restoreLegacy(
                        app.getBean(RemoteUiStore::class.java), app.getBean(TransactionTemplate::class.java),
                        "support", owner
                    )
                    val data = VariantUpload("support", "SCREEN", "1.1.0", componentKeys.associateWith { key ->
                        val bytes = requireNotNull(javaClass.getResource("/remote-ui/support/$key.rc")).readBytes()
                        VariantInput(bytes.digest(), java.util.Base64.getEncoder().encodeToString(bytes))
                    })
                    editor.uploadVariants("support", owner, "\"draft-4\"", JsonMapper().writeValueAsBytes(data))
                    val draft = editor.publish("support", owner, "\"draft-5\"")
                    val current = app.getBean(RemoteUiReader::class.java).get("support", "fr", true)
                    Triple(initial, current.tag to current.bytes, draft)
                }
                start().use { app ->
                    val editor = app.getBean(RemoteUiService::class.java)
                    val reader = app.getBean(RemoteUiReader::class.java)
                    assertEquals(version, editor.draft("support", owner))
                    val restored = reader.get("support", "fr", true)
                    assertEquals(live.first, restored.tag)
                    assertContentEquals(live.second, restored.bytes)
                    editor.rollback("support", owner, "\"draft-6\"", first)
                    assertContentEquals(
                        requireNotNull(javaClass.getResource("/legacy/support-en-true.rc")).readBytes(),
                        reader.get("support", "fr", true).bytes
                    )
                    editor.rollback("support", owner, "\"draft-7\"", assertNotNull(version.activeRevision))
                    assertEquals(live.first, reader.get("support", "fr", true).tag)
                }
            } finally {
                SecurityContextHolder.clearContext()
            }
        }
    }
}
