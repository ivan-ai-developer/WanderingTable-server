package ru.gohasoft.wanderingtable.service

import androidx.compose.remote.core.WireBuffer
import androidx.compose.remote.core.operations.TextData
import org.springframework.beans.factory.annotation.Value
import org.springframework.core.io.ClassPathResource
import org.springframework.stereotype.Service
import ru.gohasoft.wanderingtable.remoteui.*
import java.io.ByteArrayOutputStream

private const val EXPORT_PHONE = "+7 910 820 26 00"

@Service
class SupportDocumentService(
    @Value("\${app.support.phone-number:$EXPORT_PHONE}") val phone: String
) {
    private val dial = phone.replace(" ", "")

    init {
        require(phone.length <= 32 && dial.matches(Regex("""\+[1-9][0-9]{6,14}"""))) {
            "app.support.phone-number: invalid phone number"
        }
    }

    // Capture once with :remote-ui:publisher:exportSupport in the Android project.
    // No layout, rendering engine, Android runtime or writable filesystem on the server.
    internal val sources = RemoteUiSources(
        documents = componentKeys.associateWith { key ->
            val resource = ClassPathResource("remote-ui/support/$key.rc")
            val original = resource.inputStream.use { it.readNBytes(MAX_DOCUMENT_BYTES + 1) }
            require(original.size in 1..MAX_DOCUMENT_BYTES) { "Invalid bundled support document: $key" }
            val document = if (phone == EXPORT_PHONE) original else configurePhone(original)
            ComponentValidation.check(key, document, phone)
            document
        },
        formatVersion = ComponentValidation.FORMAT
    )

    private val variants = sources.documents.entries.groupBy { it.key.substringBefore('-') }
        .mapValues { (_, entries) -> entries.associate { it.key.endsWith("-dark") to it.value } }

    fun get(language: String, dark: Boolean): ByteArray = variants.localized(language).getValue(dark)

    // Bind only the two literal text records in the packaged document, once at startup.
    // AndroidX writes variable-length UTF-8. Preserve all remaining operations verbatim.
    // Published snapshots, including historical numbers, never go through this path.
    private fun configurePhone(original: ByteArray): ByteArray {
        val output = ByteArrayOutputStream(original.size + 64)
        var cursor = 0
        var replacements = 0
        ComponentValidation.visitSupportText(original, EXPORT_PHONE) { text, start, end ->
            val value = when {
                text.mText == EXPORT_PHONE.replace(" ", "") -> dial
                EXPORT_PHONE in text.mText -> text.mText.replace(EXPORT_PHONE, phone)
                else -> return@visitSupportText
            }
            output.write(original, cursor, start - cursor)
            val record = WireBuffer(4096)
            TextData.apply(record, text.mTextId, value)
            output.write(record.buffer, 0, record.size)
            cursor = end
            replacements++
        }
        check(replacements == 2) { "Expected display and dial numbers in bundled support" }
        output.write(original, cursor, original.size - cursor)
        return output.toByteArray()
    }
}
