package ru.gohasoft.wanderingtable.controllers

import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.CacheControl
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.*
import org.springframework.web.server.ResponseStatusException
import ru.gohasoft.wanderingtable.controllers.dto.RemoteUiDraftResponse
import ru.gohasoft.wanderingtable.controllers.utils.getCurrentObjectId
import ru.gohasoft.wanderingtable.remoteui.partLimit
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

    @PutMapping("/{part:layout|palette}", "/{part:locales|resources}/{name}")
    fun put(
        @PathVariable id: String,
        @PathVariable part: String,
        @PathVariable(required = false) name: String?,
        @RequestHeader(HttpHeaders.IF_MATCH, required = false) match: String?,
        request: HttpServletRequest,
    ): ResponseEntity<RemoteUiDraftResponse> {
        val path = if (name == null) part else "$part/$name"
        val limit = validateRemoteUi { partLimit(path) }
        fun tooLarge(): Nothing = throw ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Too large: $path")
        if (request.contentLengthLong > limit) tooLarge()
        // Also bound chunked requests. Never buffer the request body in a message converter.
        val bytes = request.inputStream.readNBytes(limit + 1)
        if (bytes.size > limit) tooLarge()
        return response(service.edit(id, actor(), match, path, bytes))
    }

    @DeleteMapping("/{part:locales|resources}/{name}")
    fun delete(
        @PathVariable id: String,
        @PathVariable part: String,
        @PathVariable name: String,
        @RequestHeader(HttpHeaders.IF_MATCH, required = false) match: String?,
    ) = response(service.edit(id, actor(), match, "$part/$name", null))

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
