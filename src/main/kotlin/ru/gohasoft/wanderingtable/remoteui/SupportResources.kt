package ru.gohasoft.wanderingtable.remoteui

import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.util.Properties
import java.util.zip.CRC32
import javax.imageio.ImageIO
import javax.imageio.stream.MemoryCacheImageInputStream

internal const val MAX_IMAGE_BYTES = 512 * 1024
internal const val MAX_DICTIONARY_BYTES = 32 * 1024

internal data class Png(val bytes: ByteArray, val width: Int, val height: Int)

// ImageIO can decode pixels from a truncated PNG or ignore bad checksums. The original
// bytes also go to Android, so verify every chunk and the end marker before decoding.
private fun validatePngChunks(path: String, bytes: ByteArray) {
    val data = ByteBuffer.wrap(bytes)
    require(data.remaining() >= 8 && data.long == 0x89504E470D0A1A0AuL.toLong()) { "$path: invalid PNG signature" }
    val crc = CRC32()
    while (data.remaining() >= 12) {
        val size = data.int
        require(size in 0..data.remaining() - 8) { "$path: invalid PNG chunk size" }
        crc.reset()
        crc.update(bytes, data.position(), size + 4)
        val type = data.int
        data.position(data.position() + size)
        require(data.int == crc.value.toInt()) { "$path: PNG checksum mismatch" }
        if (type == 0x49454E44) { // IEND
            require(size == 0 && !data.hasRemaining()) { "$path: invalid PNG ending" }
            return
        }
    }
    throw IllegalArgumentException("$path: missing PNG end marker")
}

internal fun readPng(name: String, bytes: ByteArray): Png {
    val path = "resources.$name"
    require(bytes.size in 1..MAX_IMAGE_BYTES) { "$path: expected 1..$MAX_IMAGE_BYTES bytes" }
    validatePngChunks(path, bytes)
    val reader = ImageIO.getImageReadersByFormatName("png").next()
    try {
        MemoryCacheImageInputStream(ByteArrayInputStream(bytes)).use { input ->
            reader.setInput(input, true, true)
            val width = reader.getWidth(0)
            val height = reader.getHeight(0)
            require(width in 1..1024 && height in 1..1024) { "$path: dimensions exceed 1024 px" }
            // Read the pixels only after checking the header. Embed the original compressed bytes.
            reader.read(0)
            return Png(bytes, width, height)
        }
    } catch (e: java.io.IOException) {
        throw IllegalArgumentException("$path: invalid PNG", e)
    } finally {
        reader.dispose()
    }
}

private val placeholder = Regex("""\{([a-zA-Z]+)}""")

internal fun readProperties(path: String, bytes: ByteArray): Properties {
    require(bytes.size in 1..MAX_DICTIONARY_BYTES) { "$path: invalid dictionary size" }
    val properties = object : Properties() {
        override fun put(key: Any, value: Any): Any? {
            require(!containsKey(key)) { "$path.$key: duplicate key" }
            return super.put(key, value)
        }
    }
    try {
        properties.load(bytes.decodeToString(throwOnInvalidSequence = true).reader())
    } catch (e: java.nio.charset.CharacterCodingException) {
        throw IllegalArgumentException("$path: invalid UTF-8", e)
    } catch (e: IllegalArgumentException) {
        throw IllegalArgumentException("$path: ${e.message}", e)
    }

    return properties
}

internal fun readStrings(
    root: Node,
    language: String,
    bytes: ByteArray,
    phone: String
): Map<String, String> {
    val path = "locales.$language"
    val properties = readProperties(path, bytes)
    val strings = mutableMapOf<String, String>()
    root.walk { node ->
        val ref = when (node) {
            is Node.Image -> node.description
            is Node.Text -> node.text
            is Node.Button -> node.label
            is Node.Column -> return@walk
        }
        val field = "$path.${ref.key}"
        val value = properties.getProperty(ref.key)
        require(!value.isNullOrBlank()) { "$field: missing or blank translation" }
        val literal = placeholder.replace(value, "")
        val names = placeholder.findAll(value).map { it.groupValues[1] }.toList()
        require('{' !in literal && '}' !in literal && names == ref.parameters.map { it.name }) {
            "$field: expected parameters ${ref.parameters}"
        }
        val text = value.replace("{phone}", phone)
        require(text.length <= 2048) { "$field: text exceeds 2048 characters" }
        strings[ref.key] = text
    }
    val unknown = properties.stringPropertyNames() - strings.keys
    require(unknown.isEmpty()) { "$path.${unknown.first()}: unused key" }
    return strings
}
