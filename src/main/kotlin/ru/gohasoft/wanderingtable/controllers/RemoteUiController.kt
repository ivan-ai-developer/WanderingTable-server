package ru.gohasoft.wanderingtable.controllers

import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.CacheControl
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.*
import org.springframework.web.server.ResponseStatusException
import ru.gohasoft.wanderingtable.controllers.dto.NewsPublicationResponse
import ru.gohasoft.wanderingtable.controllers.dto.RemoteUiDraftResponse
import ru.gohasoft.wanderingtable.controllers.utils.getCurrentObjectId
import ru.gohasoft.wanderingtable.remoteui.MAX_UPLOAD_BYTES
import ru.gohasoft.wanderingtable.remoteui.NewsUpload
import ru.gohasoft.wanderingtable.service.RemoteUiService
import ru.gohasoft.wanderingtable.service.validateRemoteUi

@RestController
@RequestMapping("/remote-ui/{id}")
internal class RemoteUiController(private val service: RemoteUiService) {
    private fun actor() = getCurrentObjectId().value

    private fun response(draft: RemoteUiDraftResponse) = ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .eTag("\"draft-${draft.editVersion}\"")
        .body(draft)

    @PostMapping
    fun create(@PathVariable id: String, @RequestParam(defaultValue = "SCREEN") kind: String) =
        response(service.create(id, actor(), kind))

    @GetMapping("/draft")
    fun draft(@PathVariable id: String) = response(service.draft(id, actor()))

    @GetMapping("/revisions")
    fun revisions(@PathVariable id: String, @RequestParam(defaultValue = "0") page: String) =
        ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.history(id, actor(), page))

    @PutMapping("/variants", consumes = ["application/json"])
    fun variants(
        @PathVariable id: String,
        @RequestHeader(HttpHeaders.IF_MATCH, required = false) match: String?,
        request: HttpServletRequest,
    ): ResponseEntity<RemoteUiDraftResponse> {
        val user = actor()
        service.authorizeVariants(id, user, match)
        val bytes = readBody(request, MAX_UPLOAD_BYTES, "variants")
        return response(service.uploadVariants(id, user, match, bytes))
    }

    private fun readBody(request: HttpServletRequest, limit: Int, path: String): ByteArray {
        fun tooLarge(): Nothing = throw ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Too large: $path")
        if (request.contentLengthLong > limit) tooLarge()
        // Also bound chunked requests. Never buffer the request body in a message converter.
        val bytes = request.inputStream.readNBytes(limit + 1)
        if (bytes.size > limit) tooLarge()
        return bytes
    }

    @PostMapping("/publish-news", consumes = ["application/json"])
    fun publishNews(
        @PathVariable id: String,
        @RequestHeader(HttpHeaders.IF_MATCH, required = false) match: String?,
        request: HttpServletRequest,
    ): ResponseEntity<NewsPublicationResponse> {
        val user = actor()
        service.authorizeVariants(id, user, match)
        val bytes = readBody(request, NewsUpload.MAX_BYTES, "publish-news")
        val publication = service.publishNews(id, user, match, validateRemoteUi { NewsUpload.decode(bytes) })
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .eTag("\"draft-${publication.document.editVersion}\"").body(publication)
    }

    @PostMapping("/publish")
    fun publish(
        @PathVariable id: String,
        @RequestHeader(HttpHeaders.IF_MATCH, required = false) match: String?,
    ) = response(service.publish(id, actor(), match))

    @PostMapping("/rollback")
    fun rollback(
        @PathVariable id: String,
        @RequestHeader(HttpHeaders.IF_MATCH, required = false) match: String?,
        @RequestParam(defaultValue = "") revision: String,
    ) = response(service.rollback(id, actor(), match, revision))
}
