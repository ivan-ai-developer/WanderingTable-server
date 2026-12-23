package ru.gohasoft.wanderingtable.controllers

import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException
import ru.gohasoft.wanderingtable.service.SupportDocumentService

@RestController
class SupportController(private val documents: SupportDocumentService) {
    @GetMapping("/support", produces = [MediaType.APPLICATION_OCTET_STREAM_VALUE])
    fun support(
        @RequestParam(defaultValue = "en") language: String,
        @RequestParam(defaultValue = "false") dark: String
    ): ByteArray = documents.get(
        language,
        dark.toBooleanStrictOrNull() ?: throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid dark value")
    )
}
