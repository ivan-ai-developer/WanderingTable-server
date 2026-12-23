package ru.gohasoft.wanderingtable

import androidx.compose.remote.core.CoreDocument
import androidx.compose.remote.core.RemoteComposeBuffer
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import ru.gohasoft.wanderingtable.service.SupportDocumentService

class SupportDocumentTest {
    @Test
    fun `generates reusable AndroidX documents containing the image and phone action`() {
        val service = SupportDocumentService("+1 202 555 0142")
        val russian = service.get("ru-RU", false)
        val english = service.get("en", true)
        assertThat(russian).isSameAs(service.get("ru", false))
        assertThat(english).isSameAs(service.get("de", true))
        assertThat(russian.contentEquals(service.get("ru", true))).isFalse()
        for (bytes in listOf(russian, english)) {
            assertThat(bytes.size).isBetween(1, 1024 * 1024)
            val document = CoreDocument()
            document.initFromBuffer(RemoteComposeBuffer.fromInputStream(bytes.inputStream()))
            assertThat(document.rootLayoutComponent).isNotNull()
            assertThat(document.densityBehavior).isEqualTo(CoreDocument.DENSITY_BEHAVIOR_DP)
            assertThat(bytes.decodeToString()).contains("+12025550142", "PNG")
        }
        assertThat(russian.decodeToString()).contains("Чем можем помочь?", "Позвонить в клуб")
        assertThat(english.decodeToString()).contains("How can we help?", "Call the club")
    }
}
