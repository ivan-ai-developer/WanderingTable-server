package ru.gohasoft.wanderingtable.remoteui

import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.UUID

private const val USAGE = """remoteUi --args="COMMAND ..."
  validate DIR
  create ID SCREEN|COMPONENT
  draft ID
  revisions ID [PAGE]
  put ID VERSION PART FILE
  delete ID VERSION PART
  publish ID VERSION
  rollback ID VERSION REVISION
PART = layout | palette | locales/ru | resources/headset.png
Use REMOTE_UI_URL and REMOTE_UI_TOKEN for HTTP commands. VERSION = editVersion from the last response."""

fun main(args: Array<String>) {
    println(remoteUiCommand(args.toList(), System.getenv()))
}

private fun readPart(path: String, file: File): ByteArray {
    val limit = partLimit(path)
    val bytes = file.inputStream().use { it.readNBytes(limit + 1) }
    require(bytes.size in 1..limit) { "$path: expected 1..$limit bytes" }
    return bytes
}

private fun validateDirectory(dir: File): String {
    var sources = RemoteUiSources()
    for (file in requireNotNull(dir.listFiles()) { "Expected a directory" }.sortedBy { it.name }) {
        val path = when {
            file.name == "layout.json" -> "layout"
            file.name == "palette.properties" -> "palette"
            file.name.startsWith("messages_") && file.extension == "properties" ->
                "locales/" + file.nameWithoutExtension.removePrefix("messages_")
            file.extension == "png" -> "resources/" + file.name
            else -> continue
        }
        sources = sources.withPart(path, readPart(path, file))
    }
    val result = sources.compile("+1 202 555 0142")
    return "Validated ${result.rendered.size * 2} variants: ${result.inputs}"
}

internal fun remoteUiCommand(args: List<String>, env: Map<String, String>): String {
    val command = args.firstOrNull() ?: "help"
    if (command == "help") return USAGE
    if (command == "validate") {
        require(args.size == 2) { USAGE }
        return validateDirectory(File(args[1]))
    }
    val id = requireNotNull(args.getOrNull(1)) { USAGE }
    checkDocumentId(id)
    val base = URI.create(requireNotNull(env["REMOTE_UI_URL"]) { "Set REMOTE_UI_URL" }.trimEnd('/'))
    require(base.host != null && base.userInfo == null && base.query == null && base.fragment == null &&
        (base.scheme == "https" || base.scheme == "http" && base.host in setOf("localhost", "127.0.0.1", "[::1]"))
    ) { "Use HTTPS or HTTP on loopback" }
    val token = requireNotNull(env["REMOTE_UI_TOKEN"]?.takeIf { it.isNotBlank() }) { "Set REMOTE_UI_TOKEN" }
    val request = HttpRequest.newBuilder()
        .timeout(Duration.ofSeconds(60))
        .header("Authorization", "Bearer $token")

    fun editVersion(count: Int) {
        require(args.size == count) { USAGE }
        val version = requireNotNull(args[2].toLongOrNull()?.takeIf { it > 0 }) { USAGE }
        request.header("If-Match", "\"draft-$version\"")
    }

    val suffix = when (command) {
        "draft" -> {
            require(args.size == 2) { USAGE }
            "/draft"
        }
        "revisions" -> {
            require(args.size in 2..3) { USAGE }
            val page = args.getOrNull(2)?.toInt() ?: 0
            "/revisions?page=$page"
        }
        "create" -> {
            require(args.size == 3 && args[2] in setOf("SCREEN", "COMPONENT")) { USAGE }
            request.POST(HttpRequest.BodyPublishers.noBody())
            "?kind=${args[2]}"
        }
        "put" -> {
            editVersion(5)
            val path = args[3]
            val bytes = readPart(path, File(args[4]))
            RemoteUiSources().withPart(path, bytes)
            request.header("Content-Type", "application/octet-stream").PUT(HttpRequest.BodyPublishers.ofByteArray(bytes))
            "/$path"
        }
        "delete" -> {
            editVersion(4)
            partLimit(args[3])
            require('/' in args[3]) { USAGE }
            request.DELETE()
            "/${args[3]}"
        }
        "publish" -> {
            editVersion(3)
            request.POST(HttpRequest.BodyPublishers.noBody())
            "/publish"
        }
        "rollback" -> {
            editVersion(4)
            request.POST(HttpRequest.BodyPublishers.noBody())
            "/rollback?revision=${UUID.fromString(args[3])}"
        }
        else -> throw IllegalArgumentException(USAGE)
    }
    val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()
    val result = client.send(
        request.uri(URI.create("$base/remote-ui/$id$suffix")).build(), HttpResponse.BodyHandlers.ofString()
    )
    check(result.statusCode() in 200..299) { "HTTP ${result.statusCode()}: ${result.body().take(1024)}" }
    return result.body()
}
