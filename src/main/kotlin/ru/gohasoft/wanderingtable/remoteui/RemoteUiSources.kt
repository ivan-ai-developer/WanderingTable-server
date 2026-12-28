package ru.gohasoft.wanderingtable.remoteui

import java.security.MessageDigest
import java.util.HexFormat
import java.util.Locale
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.kotlinModule

internal fun checkDocumentId(id: String) {
    require(id.matches(Regex("[a-z][a-z0-9-]{0,63}"))) { "id: expected a lowercase slug" }
}

// Existing releases may contain regional variants in addition to the current EN/RU pair.
internal fun <T : Any> Map<String, T>.localized(language: String): T {
    val locale = Locale.forLanguageTag(language)
    return get(locale.toLanguageTag()) ?: get(locale.language) ?: getValue("en")
}

internal fun ByteArray.digest(): String =
    HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(this))

internal data class SourceRevisions(
    val schemaVersion: Int?,
    val layout: String?,
    val palette: String?,
    val locales: Map<String, String>,
    val resources: Map<String, String>,
    val binary: BinaryIndex? = null,
)

internal data class BinaryPair(val light: String, val dark: String)

internal data class ReleaseManifest(
    val inputs: SourceRevisions,
    val renderKey: String,
    val binaries: Map<String, BinaryPair>,
    val newsSnapshotId: String? = null,
    val supportPhone: String? = null,
)

/** Persisted releases are immutable. Old manifests need no generator to serve or roll back. */
internal object RemoteUiCodec {
    private val mapper = JsonMapper.builder().addModule(kotlinModule()).build()
    fun encode(sources: RemoteUiSources): ByteArray = mapper.writeValueAsBytes(sources)
    fun decode(bytes: ByteArray): RemoteUiSources = mapper.readValue(bytes, RemoteUiSources::class.java)
    fun encode(manifest: ReleaseManifest): String = mapper.writeValueAsString(manifest)
    fun manifest(json: String): ReleaseManifest = mapper.readValue(json, ReleaseManifest::class.java)
}

internal data class RemoteUiSources(
    val documents: Map<String, ByteArray> = emptyMap(),
    val formatVersion: String? = null,
    val supportPhone: String? = null,
    // Read-only compatibility with persisted drafts. Preserve fingerprints so the
    // publisher can distinguish an unpublished edit from the last active revision.
    private val layout: ByteArray? = null,
    private val locales: Map<String, ByteArray> = emptyMap(),
    private val resources: Map<String, ByteArray> = emptyMap(),
    private val palette: ByteArray? = null,
) {
    fun revisions(): SourceRevisions = if (formatVersion != null) {
        SourceRevisions(null, null, null, emptyMap(), emptyMap(),
            BinaryIndex(formatVersion, documents.mapValues { it.value.digest() }))
    } else {
        SourceRevisions(
            layout?.let { 1 }, layout?.digest(), palette?.digest(),
            locales.mapValues { it.value.digest() }, resources.mapValues { it.value.digest() }
        )
    }
}
