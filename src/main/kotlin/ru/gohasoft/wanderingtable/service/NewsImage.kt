package ru.gohasoft.wanderingtable.service

import org.springframework.http.HttpStatus
import org.springframework.web.server.ResponseStatusException
import java.io.IOException
import java.util.Base64
import javax.imageio.ImageIO
import javax.imageio.stream.MemoryCacheImageInputStream

private const val MAX_BYTES = 2 * 1024 * 1024
private const val MAX_BASE64_LENGTH = (MAX_BYTES + 2) / 3 * 4
private const val MAX_EDGE = 4096

/** Проверяем размер до выделения буфера и габариты до декодирования пикселей. */
internal fun decodeNewsImage(encoded: String): ByteArray {
    if (encoded.length > MAX_BASE64_LENGTH) tooLarge()
    val jpeg = try {
        Base64.getDecoder().decode(encoded)
    } catch (_: IllegalArgumentException) {
        invalidImage()
    }
    if (jpeg.size > MAX_BYTES) tooLarge()
    if (jpeg.size < 4 || jpeg[jpeg.lastIndex - 1] != 0xff.toByte() || jpeg.last() != 0xd9.toByte()) {
        invalidImage()
    }

    val reader = ImageIO.getImageReadersByFormatName("JPEG").next()
    try {
        MemoryCacheImageInputStream(jpeg.inputStream()).use { input ->
            reader.setInput(input, true, true)
            if (reader.getWidth(0) !in 1..MAX_EDGE || reader.getHeight(0) !in 1..MAX_EDGE) invalidImage()
            reader.read(0).flush()
        }
    } catch (_: IOException) {
        invalidImage()
    } catch (_: IllegalArgumentException) {
        invalidImage()
    } finally {
        reader.dispose()
    }
    return jpeg
}

private fun tooLarge(): Nothing =
    throw ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE, "Note image must not exceed 2 MiB.")

private fun invalidImage(): Nothing =
    throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Expected a JPEG image up to 4096 x 4096 pixels.")
