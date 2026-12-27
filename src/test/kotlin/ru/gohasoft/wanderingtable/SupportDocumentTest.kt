package ru.gohasoft.wanderingtable

import androidx.compose.remote.core.CoreDocument
import androidx.compose.remote.core.RemoteComposeBuffer
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import ru.gohasoft.wanderingtable.service.SupportDocumentService

class SupportDocumentTest {
    @Test
    fun `loads reusable AndroidX documents containing the image and phone action`() {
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

    @Test
    fun `configured numbers with different lengths bind to display and action in both locales`() {
        for (number in listOf("+44 20 7946 0123", "+1234567", "+7 123 456 78 90", "+123456789012345")) {
            val service = SupportDocumentService(number)
            for (locale in listOf("en", "ru")) for (dark in listOf(false, true)) {
                val strings = service.get(locale, dark).decodeToString()
                assertThat(strings).contains(number, number.replace(" ", ""))
                    .doesNotContain("+12025550142", "+1 202 555 0142")
            }
        }
        for (bad in listOf("", "123", "+0 123 4567", "tel:+12025550142", "+1#1234567", "+1234567890123456")) {
            kotlin.test.assertFailsWith<IllegalArgumentException> { SupportDocumentService(bad) }
        }
    }
}
