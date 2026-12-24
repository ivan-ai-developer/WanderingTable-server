package ru.gohasoft.wanderingtable.remoteui

import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.context.WebApplicationContext
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import ru.gohasoft.wanderingtable.controllers.RemoteUiDocumentController
import ru.gohasoft.wanderingtable.database.model.User
import ru.gohasoft.wanderingtable.database.repository.UserRepository
import ru.gohasoft.wanderingtable.database.repository.RemoteUiStore
import ru.gohasoft.wanderingtable.service.RemoteUiReader
import ru.gohasoft.wanderingtable.security.JwtAuthFilter
import ru.gohasoft.wanderingtable.security.JwtService
import ru.gohasoft.wanderingtable.security.SecurityConfig
import ru.gohasoft.wanderingtable.service.SupportDocumentService
import java.util.Optional
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

@WebMvcTest(RemoteUiDocumentController::class)
@ActiveProfiles("test")
@Import(SecurityConfig::class, JwtAuthFilter::class, JwtService::class, SupportDocumentService::class, RemoteUiReader::class)
class SupportContractTest {
    @TestConfiguration(proxyBeanMethods = false)
    @EnableWebSecurity
    class TestSecurity

    @Autowired private lateinit var context: WebApplicationContext
    @Autowired private lateinit var jwt: JwtService
    @Autowired private lateinit var documents: SupportDocumentService
    @MockitoBean private lateinit var users: UserRepository
    @MockitoBean private lateinit var store: RemoteUiStore

    @Test
    fun `support preserves bearer authentication defaults variants and input errors`() {
        // Install the application chain once. Registering JwtAuthFilter separately runs it
        // before SecurityContextHolderFilter and loses authentication in the MVC test.
        val mvc = MockMvcBuilders.webAppContextSetup(context)
            .apply<DefaultMockMvcBuilder>(springSecurity())
            .build()
        val user = User(name = "Player", email = "player@example.com", hashedPassword = "unused")
        Mockito.`when`(users.findById(user.id.value)).thenReturn(Optional.of(user))
        val token = jwt.generateAccessToken(user.id.value)
        fun download(query: String) = mvc.perform(
            get("/remote-ui/support$query").header("Authorization", "Bearer $token")
        ).andReturn().response

        assertEquals(401, mvc.perform(get("/remote-ui/support")).andReturn().response.status)
        assertEquals(400, download("?dark=invalid").status)
        assertContentEquals(documents.get("en", false), download("").contentAsByteArray)
        for (language in listOf("en", "ru-RU")) for (dark in listOf(false, true)) {
            val response = download("?language=$language&dark=$dark")
            assertEquals(200, response.status)
            assertEquals(MediaType.APPLICATION_OCTET_STREAM_VALUE, response.contentType)
            assertContentEquals(documents.get(language, dark), response.contentAsByteArray)
        }
    }
}
