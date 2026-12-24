package ru.gohasoft.wanderingtable.remoteui

import java.security.MessageDigest
import java.util.HexFormat
import java.util.Locale
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.kotlinModule

private const val MAX_LOCALES = 16
private const val MAX_RESOURCES = 4
private val pngName = Regex("[a-zA-Z0-9][a-zA-Z0-9_-]{0,63}\\.png")

internal fun checkDocumentId(id: String) {
    require(id.matches(Regex("[a-z][a-z0-9-]{0,63}"))) { "id: expected a lowercase slug" }
}

internal fun partLimit(path: String): Int = when {
    path == "layout" -> TemplateJson.MAX_BYTES
    path == "palette" -> Palette.MAX_BYTES
    path.startsWith("locales/") -> {
        val tag = path.substringAfter('/')
        val locale = Locale.forLanguageTag(tag)
        require(tag.length <= 35 && locale.language.isNotEmpty() && locale.toLanguageTag() == tag) {
            "locales: invalid or non-canonical language tag"
        }
        MAX_DICTIONARY_BYTES
    }
    path.startsWith("resources/") && pngName.matches(path.substringAfter('/')) -> MAX_IMAGE_BYTES
    else -> throw IllegalArgumentException("Expected layout, palette, locales/{language} or resources/{name}.png")
}

internal fun ByteArray.digest(): String =
    HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(this))

internal data class SourceRevisions(
    val schemaVersion: Int?,
    val layout: String?,
    val palette: String,
    val locales: Map<String, String>,
    val resources: Map<String, String>,
)

internal data class BinaryPair(val light: String, val dark: String)

internal data class ReleaseManifest(
    val inputs: SourceRevisions,
    val renderKey: String,
    val binaries: Map<String, BinaryPair>,
)

/** Server-owned persistence format. Uploaded layout JSON always goes through TemplateJson. */
internal object RemoteUiCodec {
    private val mapper = JsonMapper.builder().addModule(kotlinModule()).build()
    fun encode(sources: RemoteUiSources): ByteArray = mapper.writeValueAsBytes(sources)
    fun decode(bytes: ByteArray): RemoteUiSources = mapper.readValue(bytes, RemoteUiSources::class.java)
    fun encode(manifest: ReleaseManifest): String = mapper.writeValueAsString(manifest)
    fun manifest(json: String): ReleaseManifest = mapper.readValue(json, ReleaseManifest::class.java)
}

internal data class RemoteUiSources(
    val layout: ByteArray? = null,
    val locales: Map<String, ByteArray> = emptyMap(),
    val resources: Map<String, ByteArray> = emptyMap(),
    val palette: ByteArray = DEFAULT_PALETTE,
) {
    fun withPart(path: String, bytes: ByteArray): RemoteUiSources {
        require(bytes.size in 1..partLimit(path)) { "$path: invalid size" }
        val name = path.substringAfter('/')
        return when {
            path == "layout" -> {
                TemplateJson.decode(bytes)
                copy(layout = bytes)
            }
            path == "palette" -> {
                Palette.parse(bytes)
                copy(palette = bytes)
            }
            path.startsWith("locales/") -> {
                require(name in locales || locales.size < MAX_LOCALES) { "locales: limit $MAX_LOCALES" }
                readProperties("locales.$name", bytes)
                copy(locales = locales + (name to bytes))
            }
            else -> {
                require(name in resources || resources.size < MAX_RESOURCES) { "resources: limit $MAX_RESOURCES" }
                readPng(name, bytes)
                copy(resources = resources + (name to bytes))
            }
        }
    }

    fun withoutPart(path: String): RemoteUiSources {
        partLimit(path)
        val name = path.substringAfter('/')
        return when {
            path.startsWith("locales/") && name in locales -> copy(locales = locales - name)
            path.startsWith("resources/") && name in resources -> copy(resources = resources - name)
            else -> throw IllegalArgumentException("Missing dictionary or resource")
        }
    }

    fun revisions() = SourceRevisions(
        layout?.let { TemplateJson.decode(it).version }, layout?.digest(), palette.digest(),
        locales.mapValues { it.value.digest() }, resources.mapValues { it.value.digest() }
    )

    fun compile(phone: String, previous: ReleaseManifest? = null): Compilation {
        val layoutBytes = requireNotNull(layout) { "layout: required" }
        val names = mutableSetOf<String>()
        TemplateJson.decode(layoutBytes).root.walk { if (it is Node.Image) names += it.source.name }
        require(resources.keys == names) { "resources: expected exactly $names" }

        val inputs = revisions()
        // Bump when rendering changes. Previously published bytes remain immutable on restart.
        val key = "alpha26-v1:$phone".encodeToByteArray().digest()
        val reusable = if (previous != null && previous.renderKey == key &&
            previous.inputs.copy(locales = inputs.locales) == inputs
        ) {
            previous.binaries.filterKeys { it in inputs.locales && inputs.locales[it] == previous.inputs.locales[it] }
        } else emptyMap()

        val compiled = RemoteDocuments(layoutBytes, locales, resources, phone, Palette.parse(palette), reusable.keys)
        return Compilation(inputs, key, reusable, compiled.variants)
    }
}

internal data class Compilation(
    val inputs: SourceRevisions,
    val renderKey: String,
    val reused: Map<String, BinaryPair>,
    val rendered: Map<String, Map<Boolean, ByteArray>>,
)
