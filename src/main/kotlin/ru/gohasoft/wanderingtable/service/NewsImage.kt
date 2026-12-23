package ru.gohasoft.wanderingtable.service

import org.springframework.http.HttpStatus
import org.springframework.web.server.ResponseStatusException
import java.io.IOException
import java.util.Base64
import javax.imageio.ImageIO
import javax.imageio.stream.MemoryCacheImageInputStream

internal fun decodeNewsImage(encoded: String): ByteArray =
    decodeJpeg(encoded, maxBytes = 2 * 1024 * 1024, maxEdge = 4096)

/** Проверяем размер до выделения буфера и габариты до декодирования пикселей. */
internal fun decodeJpeg(encoded: String, maxBytes: Int, maxEdge: Int): ByteArray {
    if (encoded.length > (maxBytes + 2) / 3 * 4) tooLarge()
    val jpeg = try {
        Base64.getDecoder().decode(encoded)
    } catch (_: IllegalArgumentException) {
        invalidImage()
    }
    if (jpeg.size > maxBytes) tooLarge()
    if (jpeg.size < 4 || jpeg[jpeg.lastIndex - 1] != 0xff.toByte() || jpeg.last() != 0xd9.toByte()) {
        invalidImage()
    }

    val reader = ImageIO.getImageReadersByFormatName("JPEG").next()
    try {
        MemoryCacheImageInputStream(jpeg.inputStream()).use { input ->
            reader.setInput(input, true, true)
            if (reader.getWidth(0) !in 1..maxEdge || reader.getHeight(0) !in 1..maxEdge) invalidImage()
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
    throw ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE, "Image is too large.")

private fun invalidImage(): Nothing =
    throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid JPEG image or dimensions.")
