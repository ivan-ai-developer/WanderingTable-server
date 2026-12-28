package ru.gohasoft.wanderingtable.remoteui

import java.util.Base64
import tools.jackson.core.JacksonException
import tools.jackson.core.StreamReadConstraints
import tools.jackson.core.StreamReadFeature
import tools.jackson.core.json.JsonFactory
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.MapperFeature
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinFeature
import tools.jackson.module.kotlin.kotlinModule

internal const val MAX_UPLOAD_BYTES = 6 * 1024 * 1024
internal val componentKeys = setOf("en-light", "en-dark", "ru-light", "ru-dark")

internal data class BinaryIndex(val formatVersion: String, val variants: Map<String, String>)
internal data class VariantInput(val sha256: String, val data: String? = null)
internal data class DetailUpload(val id: String, val tag: String, val binary: BinaryIndex)

internal data class NewsUpload(
    val binary: BinaryIndex,
    val title: String,
    val content: String,
    val imageBase64: String? = null,
    val detail: DetailUpload? = null,
    val removeDetail: Boolean = false,
) {
    companion object {
        const val MAX_BYTES = 3 * 1024 * 1024
        private val mapper = uploadMapper(MAX_BYTES)
        fun decode(bytes: ByteArray): NewsUpload = try {
            mapper.readValue(bytes, NewsUpload::class.java)
        } catch (error: JacksonException) {
            throw IllegalArgumentException("Invalid publication JSON", error)
        }
    }
}

private fun uploadMapper(maxString: Int): JsonMapper {
    val factory = JsonFactory.builder()
        .streamReadConstraints(
            StreamReadConstraints.builder().maxNestingDepth(5).maxNameLength(64).maxTokenCount(64)
                .maxStringLength(maxString).build()
        ).build()
    return JsonMapper.builder(factory)
        .addModule(kotlinModule { enable(KotlinFeature.StrictNullChecks) })
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
        .build()
}

internal data class VariantUpload(
    val id: String,
    val kind: String,
    val formatVersion: String,
    val variants: Map<String, VariantInput>,
    val supportPhone: String? = null,
) {
    companion object {
        private val mapper = uploadMapper(1400000)

        fun decode(bytes: ByteArray): VariantUpload = try {
            mapper.readValue(bytes, VariantUpload::class.java)
        } catch (error: JacksonException) {
            throw IllegalArgumentException("Invalid variants JSON", error)
        }
    }

    fun resolve(
        documentId: String,
        previous: ReleaseManifest?,
        supportPhone: String?,
        read: (String) -> ByteArray
    ): RemoteUiSources {
        val expectedKind = if (supportPhone != null) "SCREEN" else "COMPONENT"
        require(id == documentId && kind == expectedKind && (id == "support") == (supportPhone != null)) {
            "Wrong id or kind"
        }
        require(this.supportPhone == null || supportPhone != null) { "Unexpected supportPhone on a component" }
        val phone = this.supportPhone ?: supportPhone
        require(formatVersion == ComponentValidation.FORMAT) { "Unsupported formatVersion" }
        require(variants.keys == componentKeys) { "Expected exactly $componentKeys" }
        val documents = variants.mapValues { (key, input) ->
            val bytes = if (input.data == null) {
                val reference = previous?.matchingBinary(key, input.sha256)
                read(requireNotNull(reference) { "$key: bytes required" })
            } else {
                try {
                    Base64.getDecoder().decode(input.data)
                } catch (_: IllegalArgumentException) {
                    throw IllegalArgumentException("$key: invalid base64")
                }
            }
            require(bytes.size in 1..MAX_DOCUMENT_BYTES) { "$key: expected 1..$MAX_DOCUMENT_BYTES bytes" }
            require(bytes.digest() == input.sha256) { "$key: SHA-256 mismatch" }
            // The final role is checked under lock when activating a publication.
            ComponentValidation.check(key, bytes, phone, interactive = documentId.endsWith("-detail"))
            bytes
        }
        return RemoteUiSources(documents = documents, formatVersion = formatVersion, supportPhone = phone)
    }
}

internal fun ReleaseManifest.matchingBinary(key: String, hash: String): String? {
    val index = inputs.binary ?: return null
    if (index.formatVersion != ComponentValidation.FORMAT || index.variants[key] != hash) return null
    val pair = binaries[key.substringBefore('-')] ?: return null
    return if (key.endsWith("-dark")) pair.dark else pair.light
}
