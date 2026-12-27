package ru.gohasoft.wanderingtable

import androidx.compose.remote.core.Operations
import org.junit.jupiter.api.Test
import ru.gohasoft.wanderingtable.remoteui.*
import kotlin.test.assertContains
import kotlin.test.assertFailsWith

class ComponentValidationTest {
    private fun fixture(key: String) =
        requireNotNull(javaClass.getResource("/remote-ui/components/$key.rc")).readBytes()

    @Test
    fun `Robolectric alpha26 exports with text and inline PNGs are compatible`() {
        for (key in componentKeys + "alternative") ComponentValidation.check(key, fixture(key))
    }

    @Test
    fun `reject invalid header truncated blocks malformed PNG and embedded actions before activation`() {
        val raw = fixture("en-light")
        fun mutate(offset: Int, value: Int) = raw.copyOf().apply { this[offset] = value.toByte() }
        // In the pinned fixture the header ends at 57, column starts at 62 and PNG at 114.
        val malformed = listOf(
            raw.copyOf(16), mutate(0, 1), mutate(4, 2), mutate(8, 2), mutate(12, 1), mutate(16, 200),
            mutate(48, 1), mutate(57, Operations.HOST_ACTION), mutate(62, Operations.HOST_NAMED_ACTION),
            mutate(97, 255), mutate(110, 127), mutate(114, 0), raw.copyOf(160), raw.copyOf(raw.size - 1),
            raw + 0.toByte(), ByteArray(MAX_DOCUMENT_BYTES + 1),
        )
        for ((index, bytes) in malformed.withIndex()) {
            val failure = assertFailsWith<IllegalArgumentException>("sample $index") {
                ComponentValidation.check("en-light", bytes)
            }
            assertContains(failure.message.orEmpty(), "en-light")
        }
    }

    @Test
    fun `support alone can dial the configured number from exactly one click`() {
        val phone = "+1 202 555 0142"
        for (key in componentKeys) {
            val doc = requireNotNull(javaClass.getResource("/remote-ui/support/$key.rc")).readBytes()
            ComponentValidation.check(key, doc, phone)
            fun rejected(bytes: ByteArray, expected: String? = phone) {
                assertFailsWith<IllegalArgumentException> { ComponentValidation.check(key, bytes, expected) }
            }
            rejected(doc, null)
            rejected(doc, "+1 202 555 0143")
            rejected(doc, "+12025550142") // action matches, displayed text does not
            rejected(fixture(key))
            val raw = doc.toString(Charsets.ISO_8859_1)
            val dial = raw.lastIndexOf("+12025550142")
            val click = raw.lastIndexOf(Operations.MODIFIER_CLICK.toChar().toString() + Operations.HOST_METADATA_ACTION.toChar())
            require(dial > 0 && click > dial)
            fun change(index: Int, value: Int) = doc.copyOf().apply { this[index] = value.toByte() }
            rejected(change(dial + 11, '9'.code))
            rejected(change(click + 1, Operations.HOST_NAMED_ACTION))
            rejected(change(click + 5, 2)) // wrong action ID
            rejected(change(click + 9, 0)) // wrong text reference
            val before = doc.copyOf(click)
            val action = doc.copyOfRange(click, click + 11)
            val after = doc.copyOfRange(click + 11, doc.size)
            rejected(before + after)
            rejected(before + action + action + after)
            rejected(before + action.copyOfRange(1, 10) + after)
            rejected(before + action.copyOf(10) + action.copyOfRange(1, 11) + after)
        }
    }

    @Test
    fun `scale operations reject animation data and forward references`() {
        val bytes = fixture("en-light")
        // Insert an expression inside the root before the first column.
        val head = bytes.copyOf(62)
        val tail = bytes.copyOfRange(62, bytes.size)
        fun inserted(length: Int, operand: Int) = head + java.nio.ByteBuffer.allocate(13)
            .put(Operations.ANIMATED_FLOAT.toByte()).putInt(99).putInt(length).putInt(operand).array() + tail
        for (invalid in listOf(inserted(0x10001, 0), inserted(33, 0), inserted(1, 0xff800063.toInt()))) {
            val failure = assertFailsWith<IllegalArgumentException> { ComponentValidation.check("en-light", invalid) }
            assertContains(failure.message.orEmpty(), "expression")
        }
    }

    @Test
    fun `depth and operation count are bounded before AndroidX constructs a tree`() {
        val raw = fixture("en-light")
        fun repeatOperation(offset: Int, size: Int, count: Int) = raw.copyOf(offset) +
            ByteArray(size * count) { raw[offset + it % size] } + raw.copyOfRange(offset, raw.size)
        val deep = assertFailsWith<IllegalArgumentException> {
            ComponentValidation.check("en-light", repeatOperation(62, 21, 24))
        }
        assertContains(deep.message.orEmpty(), "layout budget")
        val many = assertFailsWith<IllegalArgumentException> {
            ComponentValidation.check("en-light", repeatOperation(83, 9, 512))
        }
        assertContains(many.message.orEmpty(), "operation budget")
    }
}
