package ru.gohasoft.wanderingtable.service

import org.springframework.beans.factory.annotation.Value
import org.springframework.core.io.ClassPathResource
import org.springframework.stereotype.Service
import ru.gohasoft.wanderingtable.remoteui.MAX_DICTIONARY_BYTES
import ru.gohasoft.wanderingtable.remoteui.MAX_IMAGE_BYTES
import ru.gohasoft.wanderingtable.remoteui.RemoteDocuments
import ru.gohasoft.wanderingtable.remoteui.RemoteUiSources
import ru.gohasoft.wanderingtable.remoteui.TemplateJson

@Service
class SupportDocumentService(
    @Value("\${app.support.phone-number:+1 202 555 0142}") val phone: String
) {
    // All paths come from the packaged resource list, never from a template or request.
    internal val sources = RemoteUiSources(
        layout = read("layout.json", TemplateJson.MAX_BYTES),
        locales = listOf("en", "ru").associateWith { read("messages_$it.properties", MAX_DICTIONARY_BYTES) },
        resources = mapOf("headset.png" to read("headset.png", MAX_IMAGE_BYTES)),
    )
    private val documents = RemoteDocuments(requireNotNull(sources.layout), sources.locales, sources.resources, phone)

    fun get(language: String, dark: Boolean): ByteArray = documents.get(language, dark)

    private fun read(name: String, limit: Int): ByteArray =
        ClassPathResource("support/$name").inputStream.use { it.readNBytes(limit + 1) }
}
