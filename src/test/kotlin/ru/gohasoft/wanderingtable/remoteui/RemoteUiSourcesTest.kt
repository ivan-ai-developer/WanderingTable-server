package ru.gohasoft.wanderingtable.remoteui

import org.junit.jupiter.api.Test
import ru.gohasoft.wanderingtable.service.SupportDocumentService
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class RemoteUiSourcesTest {
    private val phone = "+1 202 555 0142"
    private val support = SupportDocumentService(phone).sources

    @Test
    fun `locale count is bounded and replacing an existing entry does not consume another slot`() {
        val dictionary = support.locales.getValue("en")
        var draft = support
        val languages = listOf("fr", "it", "de", "es", "pt", "nl", "sv", "ja", "zh", "ar", "ko", "vi", "fi", "pl")
        for (language in languages) draft = draft.withPart("locales/$language", dictionary)
        assertEquals(16, draft.withPart("locales/ru", dictionary).locales.size)
        assertFailsWith<IllegalArgumentException> { draft.withPart("locales/cs", dictionary) }
        assertFailsWith<IllegalArgumentException> { draft.withPart("locales/en", ByteArray(MAX_DICTIONARY_BYTES + 1)) }
        assertFailsWith<IllegalArgumentException> { draft.withPart("resources/../a.png", byteArrayOf(1)) }
        assertFailsWith<IllegalArgumentException> { draft.withoutPart("locales/en").compile(phone) }
    }

    @Test
    fun `render dependencies include phone and layout but exclude other locales`() {
        val baseline = support.compile(phone)
        val pairs = support.locales.keys.associateWith { BinaryPair("$it-light", "$it-dark") }
        val manifest = ReleaseManifest(baseline.inputs, baseline.renderKey, pairs)
        val updated = support.withPart("locales/ru", support.locales.getValue("en"))
        val translation = updated.compile(phone, manifest)
        assertEquals(setOf("ru"), translation.rendered.keys)
        assertEquals(pairs.getValue("en"), translation.reused["en"])
        assertTrue(support.compile("+1 202 555 0143", manifest).reused.isEmpty())
        val layout = requireNotNull(support.layout).decodeToString().replace("224", "220").toByteArray()
        assertTrue(support.withPart("layout", layout).compile(phone, manifest).reused.isEmpty())
        val extra = support.withPart("resources/extra.png", support.resources.getValue("headset.png"))
        assertFailsWith<IllegalArgumentException> { extra.compile(phone, manifest) }
    }
}
