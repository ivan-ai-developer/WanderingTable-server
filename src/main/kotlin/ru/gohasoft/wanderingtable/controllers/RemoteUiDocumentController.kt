package ru.gohasoft.wanderingtable.controllers

import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.context.request.WebRequest
import org.springframework.web.server.ResponseStatusException
import ru.gohasoft.wanderingtable.service.RemoteUiReader

@RestController
internal class RemoteUiDocumentController(private val documents: RemoteUiReader) {
    @GetMapping("/remote-ui/{id}", produces = [MediaType.APPLICATION_OCTET_STREAM_VALUE])
    fun download(
        @PathVariable id: String,
        @RequestParam(defaultValue = "en") language: String,
        @RequestParam(defaultValue = "false") dark: String,
        request: WebRequest,
        response: HttpServletResponse,
    ): ByteArray? {
        val mode = dark.toBooleanStrictOrNull()
            ?: throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid dark value")
        val content = documents.get(id, language, mode)
        response.setHeader(HttpHeaders.CACHE_CONTROL, "private, no-cache")
        if (request.checkNotModified("\"${content.tag}\"")) return null
        return content.bytes
    }
}
