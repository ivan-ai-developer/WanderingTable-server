package ru.gohasoft.wanderingtable.remoteui

import androidx.compose.remote.core.CoreDocument
import androidx.compose.remote.core.Operation
import androidx.compose.remote.core.Operations
import androidx.compose.remote.core.Operations.*
import androidx.compose.remote.core.RemoteComposeBuffer
import androidx.compose.remote.core.RemoteContext
import androidx.compose.remote.core.WireBuffer
import androidx.compose.remote.core.operations.BitmapData
import androidx.compose.remote.core.operations.FloatExpression
import androidx.compose.remote.core.operations.Header
import androidx.compose.remote.core.operations.TextData
import androidx.compose.remote.core.operations.Utils
import androidx.compose.remote.core.operations.utilities.AnimatedFloatExpression
import java.nio.ByteBuffer

/**
 * Cards, interactive documents and the reserved support screen, AndroidX alpha26. Gate opcodes BEFORE dispatch, including nested ones.
 * AndroidX owns each wire decoder. Do not inflate arbitrary actions, compressed documents,
 * embedded programs, external resources, shaders or custom players, even for an owner.
 */
internal object ComponentValidation {
    const val FORMAT = "1.1.0"
    private const val PROFILE = 512 // AndroidX, API 7
    private val layouts = setOf(
        LAYOUT_ROOT, LAYOUT_CONTENT, LAYOUT_COLUMN, LAYOUT_ROW, LAYOUT_BOX, LAYOUT_FIT_BOX,
        LAYOUT_COLLAPSIBLE_COLUMN, LAYOUT_COLLAPSIBLE_ROW, LAYOUT_FLOW, CORE_TEXT, LAYOUT_IMAGE
    )
    private val allowed = layouts + setOf(
        CONTAINER_END, DATA_TEXT, DATA_BITMAP, ANIMATED_FLOAT, COLOR_CONSTANT, ACCESSIBILITY_SEMANTICS,
        MODIFIER_WIDTH, MODIFIER_HEIGHT, MODIFIER_WIDTH_IN, MODIFIER_HEIGHT_IN, MODIFIER_PADDING,
        MODIFIER_OFFSET, MODIFIER_BACKGROUND, MODIFIER_BORDER, MODIFIER_CLIP_RECT,
        MODIFIER_ROUNDED_CLIP_RECT, MODIFIER_ZINDEX, MODIFIER_VISIBILITY, MODIFIER_ALIGN_BY,
        MODIFIER_COLLAPSIBLE_PRIORITY, MODIFIER_DIMENSION_CONSTRAINTS
    )
    private val readers = requireNotNull(Operations.getOperations(7, PROFILE))

    fun check(key: String, bytes: ByteArray, supportPhone: String? = null, interactive: Boolean = false) {
        try {
            require(bytes.size in 17..MAX_DOCUMENT_BYTES) { "invalid length" }
            val actions = when {
                supportPhone != null -> {
                    require(supportPhone.length <= 32) { "supportPhone too long" }
                    DocumentActions(supportPhone)
                }
                interactive -> DocumentActions()
                else -> null
            }
            scan(bytes, actions)
            // Same final compatibility check as :core:remote-compose. No rendering on the server.
            val doc = CoreDocument()
            doc.initFromBuffer(RemoteComposeBuffer.fromInputStream(bytes.inputStream()))
            require(doc.rootLayoutComponent != null &&
                doc.canBeDisplayed(CoreDocument.MAJOR_VERSION, CoreDocument.MINOR_VERSION, 0L)
            ) { "incompatible document" }
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException("$key: ${e.message?.take(160) ?: "invalid document"}", e)
        } catch (e: Exception) {
            throw IllegalArgumentException("$key: malformed Remote Compose document", e)
        }
    }

    // The packed fallback is a trusted AndroidX export. Locate its text records using
    // the same bounded readers as upload validation, independent of operation offsets.
    fun visitSupportText(
        bytes: ByteArray, phone: String, visit: (TextData, Int, Int) -> Unit
    ) = scan(bytes, DocumentActions(phone), visit)

    private fun scan(
        bytes: ByteArray, actions: DocumentActions?, onText: ((TextData, Int, Int) -> Unit)? = null
    ) {
        val wire = BoundedWire(bytes)
        val data = ByteBuffer.wrap(bytes)
        require(Header.peekApiLevel(wire) == 7 && data.getInt(1) and 0xffff == 1 &&
            data.getInt(5) == 1 && data.getInt(9) == 0 && data.getInt(13) in 1..16
        ) { "expected Remote Compose $FORMAT API 7" }
        // peekApiLevel also accepts legacy headers without the version marker.
        require(data.getInt(1) > 0xffff) { "legacy header" }
        val header = Header.readDirect(wire)
        require(header.profiles == PROFILE && header.get(Header.COMPRESS) == null &&
            header.getInt(Header.FEATURE_UNIFIED_POINTER_INPUT.toInt(), 0) == 0 &&
            header.getInt(Header.DOC_WIDTH.toInt(), 0) in 1..4096 &&
            header.getInt(Header.DOC_HEIGHT.toInt(), 0) in 1..4096
        ) { "unsupported profile, dimensions or compression" }

        val inputs = mutableSetOf(RemoteContext.ID_DENSITY, RemoteContext.ID_FONT_SIZE)
        var depth = 0
        var nodes = 0
        var images = 0
        var strings = 0
        var count = 0
        val parsed = ArrayList<Operation>(1)
        while (wire.available()) {
            require(++count <= 512) { "operation budget exceeded" }
            val start = wire.index
            val code = wire.readByte()
            // Inspect every operation, including normally allowed ones inside a click.
            val extension = actions?.accepts(code) == true
            require(code in allowed || extension) { "operation $code is outside the document profile" }
            require((count == 1) == (code == LAYOUT_ROOT) && (depth > 0 || count == 1)) { "invalid root" }
            if (code in layouts || code == MODIFIER_CLICK) {
                require(++nodes <= 128 && ++depth <= 24) { "layout budget exceeded" }
            } else if (code == CONTAINER_END) {
                require(--depth >= 0) { "unbalanced layout" }
            }
            // Host density/font scaling uses bounded RPN expressions. Disallow animation payloads.
            if (code == ANIMATED_FLOAT) {
                require(data.getInt(wire.index + 4) in 1..32) { "invalid or animated expression" }
            }
            wire.opcode = code
            parsed.clear()
            requireNotNull(readers.get(code)) { "unsupported opcode" }.read(wire, parsed)
            require(wire.index <= bytes.size) { "truncated operation" }
            val op = parsed.single()
            actions?.record(op)
            when (op) {
                is FloatExpression -> checkExpression(op, inputs)
                is BitmapData -> {
                    require(++images <= 4 && op.encoding == BitmapData.ENCODING_INLINE &&
                        op.type in 0..1 && op.width in 1..1024 && op.height in 1..1024
                    ) { "only bounded inline PNGs allowed" }
                    val image = readPng("bitmap-$images", op.bitmap)
                    require(image.width == op.width && image.height == op.height) { "bitmap dimensions disagree" }
                }
                is TextData -> {
                    onText?.invoke(op, start, wire.index)
                    strings += op.mText.length
                    require(op.mText.length <= 2048 && strings <= 16384) { "text budget exceeded" }
                }
            }
        }
        require(count > 1 && depth == 0 && wire.index == bytes.size) { "incomplete layout" }
        actions?.finish()
    }

    // Only host scale, finite constants, earlier results and scalar arithmetic. No array
    // access, functions supplied by the document, time, randomness or cyclic references.
    private val binaryMath = listOf(
        AnimatedFloatExpression.ADD, AnimatedFloatExpression.SUB, AnimatedFloatExpression.MUL,
        AnimatedFloatExpression.DIV, AnimatedFloatExpression.MIN, AnimatedFloatExpression.MAX
    ).mapTo(mutableSetOf()) { it.toRawBits() }

    private fun checkExpression(op: FloatExpression, inputs: MutableSet<Int>) {
        var stack = 0
        for (value in op.mSrcValue) {
            val bits = value.toRawBits()
            val arguments = when {
                value.isFinite() && value in -10000f..10000f -> 0
                value.isNaN() && Utils.idFromNan(value) in inputs -> 0
                bits in binaryMath -> 2
                bits == AnimatedFloatExpression.MAD.toRawBits() ||
                    bits == AnimatedFloatExpression.IFELSE.toRawBits() -> 3
                else -> throw IllegalArgumentException("unsupported scale expression")
            }
            require(stack >= arguments) { "missing scale operand" }
            stack += 1 - arguments
        }
        require(stack == 1 && op.id in 42..10000 && inputs.add(op.id)) { "invalid scale result" }
    }

    // WireBuffer.readBuffer may otherwise pad a truncated block. Bound every variable-length
    // read before allocation, including the unqualified overload used by command parameters.
    private class BoundedWire(private val bytes: ByteArray) : WireBuffer(bytes, bytes.size) {
        var opcode = HEADER

        override fun readBuffer() = readBuffer(4000)

        override fun readBuffer(maxSize: Int): ByteArray {
            val limit = if (opcode == DATA_BITMAP) MAX_IMAGE_BYTES else 4000
            require(peekInt() in 0..minOf(limit, maxSize, bytes.size - index - 4)) { "invalid block size" }
            return super.readBuffer(maxSize)
        }

        override fun readShort(): Int = super.readShort().also {
            if (opcode == CORE_TEXT) require(it <= 256) { "text parameter budget exceeded" }
        }

        override fun readId(): Int = boundedId(super.readId())
        override fun declareId(): Int = boundedId(super.declareId())

        private fun boundedId(id: Int) = id.also {
            require(it in -10000..10000) { "invalid identifier" }
        }
    }
}
