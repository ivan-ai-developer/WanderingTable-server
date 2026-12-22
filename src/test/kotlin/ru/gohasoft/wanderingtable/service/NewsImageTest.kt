package ru.gohasoft.wanderingtable.service

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.web.server.ResponseStatusException
import java.util.Base64

class NewsImageTest {
    @Test
    fun `rejects files larger than two MiB even when Base64 length fits the limit`() {
        for (extra in listOf(1, 4)) {
            val encoded = Base64.getEncoder().encodeToString(ByteArray(2 * 1024 * 1024 + extra))
            val error = assertThrows<ResponseStatusException> { decodeNewsImage(encoded) }
            assertThat(error.statusCode.value()).isEqualTo(413)
        }
    }

    @Test
    fun `JPEG markers alone are not a valid image`() {
        val bytes = byteArrayOf(-1, -40, -1, -39)
        val error = assertThrows<ResponseStatusException> {
            decodeNewsImage(Base64.getEncoder().encodeToString(bytes))
        }
        assertThat(error.statusCode.value()).isEqualTo(400)
    }
}
