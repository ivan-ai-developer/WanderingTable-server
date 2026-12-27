package ru.gohasoft.wanderingtable.remoteui

import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.UUID

private const val USAGE = """remoteUi --args="COMMAND ..."
  draft ID
  revisions ID [PAGE]
  rollback ID VERSION REVISION
Use REMOTE_UI_URL and REMOTE_UI_TOKEN for HTTP commands. VERSION = editVersion from the last response."""

fun main(args: Array<String>) {
    println(remoteUiCommand(args.toList(), System.getenv()))
}

internal fun remoteUiCommand(args: List<String>, env: Map<String, String>): String {
    val command = args.firstOrNull() ?: "help"
    if (command == "help") return USAGE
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
