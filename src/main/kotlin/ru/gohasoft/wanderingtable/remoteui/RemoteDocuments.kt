package ru.gohasoft.wanderingtable.remoteui

import androidx.compose.remote.core.CoreDocument
import androidx.compose.remote.core.RemoteComposeBuffer
import java.util.Locale

internal const val MAX_DOCUMENT_BYTES = 1024 * 1024

/** Build the complete set before exposing any variant. No per-request parsing or unbounded cache. */
internal class RemoteDocuments(
    layout: ByteArray,
    dictionaries: Map<String, ByteArray>,
    resources: Map<String, ByteArray>,
    phone: String,
    palette: Palette = Palette.parse(DEFAULT_PALETTE),
    // Only languages with identical, previously validated dependencies may be skipped.
    reuse: Set<String> = emptySet()
) {
    val variants: Map<String, Map<Boolean, ByteArray>>

    init {
        val number = phone.replace(" ", "")
        require(phone.length <= 32 && number.matches(Regex("""\+[1-9][0-9]{6,14}"""))) {
            "app.support.phone-number: invalid phone number"
        }
        require("en" in dictionaries) { "locales.en: default language required" }
        val root = TemplateJson.decode(layout).root
        val images = mutableMapOf<String, Png>()
        root.walk { node ->
            if (node is Node.Image) {
                val name = node.source.name
                images.getOrPut(name) {
                    readPng(name, requireNotNull(resources[name]) { "resources.$name: missing PNG" })
                }
            }
        }
        require(images.values.sumOf { it.bytes.size } < MAX_DOCUMENT_BYTES) { "document: image budget exceeded" }
        variants = dictionaries.filterKeys { it !in reuse }.mapValues { (language, dictionary) ->
            require(Locale.forLanguageTag(language).toLanguageTag() == language && language != "und") {
                "locales.$language: invalid language tag"
            }
            val strings = readStrings(root, language, dictionary, phone)
            listOf(false, true).associateWith { dark ->
                val bytes = render(root, strings, images, number, dark, palette)
                require(bytes.size in 1..MAX_DOCUMENT_BYTES) { "document.$language.$dark: exceeds 1 MiB" }
                val document = CoreDocument()
                document.initFromBuffer(RemoteComposeBuffer.fromInputStream(bytes.inputStream()))
                require(document.rootLayoutComponent != null &&
                    document.canBeDisplayed(CoreDocument.MAJOR_VERSION, CoreDocument.MINOR_VERSION, 0L)
                ) { "document.$language.$dark: incompatible with player" }
                bytes
            }
        }
    }

    fun get(language: String, dark: Boolean): ByteArray {
        val pair = variants.localized(language)
        return pair.getValue(dark)
    }
}

internal fun <T : Any> Map<String, T>.localized(language: String): T {
    val locale = Locale.forLanguageTag(language)
    return get(locale.toLanguageTag()) ?: get(locale.language) ?: getValue("en")
}
