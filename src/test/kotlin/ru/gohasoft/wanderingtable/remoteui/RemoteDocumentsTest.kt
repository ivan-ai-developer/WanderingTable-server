package ru.gohasoft.wanderingtable.remoteui

import androidx.compose.remote.core.CoreDocument
import androidx.compose.remote.core.RemoteComposeBuffer
import org.junit.jupiter.api.Test
import java.security.MessageDigest
import ru.gohasoft.wanderingtable.service.SupportDocumentService
import kotlin.test.*

class RemoteDocumentsTest {
    private fun bytes(name: String) = requireNotNull(javaClass.getResourceAsStream("/$name")).use { it.readBytes() }
    private val json = bytes("remote-ui/support/layout.json").decodeToString()
    private val ru = bytes("remote-ui/support/ru.properties").decodeToString()
    private val en = bytes("remote-ui/support/en.properties")
    private val png = bytes("support/headset.png")

    private fun documents(
        layout: String = json,
        russian: String = ru,
        image: ByteArray = png,
        phone: String = "+1 202 555 0142"
    ) = RemoteDocuments(
        layout.toByteArray(),
        mapOf("ru" to russian.toByteArray(), "en" to en),
        mapOf("headset.png" to image),
        phone
    )

    @Test
    fun `local Kotlin layout round trips without embedding text or a phone number`() {
        val template = supportLayout()
        val generated = TemplateJson.encode(template)
        assertEquals(template, TemplateJson.decode(generated.toByteArray()))
        assertEquals(template, TemplateJson.decode(json.toByteArray()))
        assertFalse(generated.contains("Чем можем помочь"))
        assertFalse(generated.contains("12025550142"))
    }

    @Test
    fun `all variants match pre-migration alpha26 documents byte for byte`() {
        // SHA-256 snapshots from the original SupportDocumentService with the demo phone.
        val expected = mapOf(
            ("ru" to false) to "326e8514b5a4f0af2a2e1429178c8abda24a0f50194bf9a348b0ec8dd2510d0d",
            ("ru" to true) to "3ce45c50128a9aae3992459137790524cf83f7bc39b26a91dc9971f6164b3e03",
            ("en" to false) to "7e0a680b39ffb4c6ff0e6e35bd68faf999f59e1c831488b5d6728b9ea5902fea",
            ("en" to true) to "b5c20c4c1d1f8c34ee8c8e605ed38c6bb6d0f9f27876eadc1dcaade148c1801c"
        )
        val docs = documents(TemplateJson.encode(supportLayout()))
        val endpoint = SupportDocumentService("+1 202 555 0142")
        expected.forEach { (variant, digest) ->
            val bytes = docs.get(variant.first, variant.second)
            assertContentEquals(bytes, endpoint.get(variant.first, variant.second))
            val doc = CoreDocument()
            doc.initFromBuffer(RemoteComposeBuffer.fromInputStream(bytes.inputStream()))
            assertNotNull(doc.rootLayoutComponent)
            assertEquals(CoreDocument.DENSITY_BEHAVIOR_DP, doc.densityBehavior)
            assertContains(bytes.decodeToString(), if (variant.first == "ru") "Позвонить в клуб" else "Call the club")
            assertEquals(digest, java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)))
        }
    }

    @Test
    fun `replacing only the Russian dictionary leaves English bytes unchanged`() {
        val before = documents()
        val after = documents(russian = ru.replace("Чем можем помочь?", "Нужна помощь?"))
        for (dark in listOf(false, true)) {
            assertFalse(before.get("ru", dark).contentEquals(after.get("ru", dark)))
            assertContains(after.get("ru-RU", dark).decodeToString(), "Нужна помощь?")
            assertSame(after.get("ru", dark), after.get("RU-kz", dark))
            assertSame(after.get("en", dark), after.get("fr-FR", dark))
            assertContentEquals(before.get("en", dark), after.get("en", dark))
        }
    }

    @Test
    fun `only the configured number reaches the body and action`() {
        val doc = documents(phone = "+7 999 123 4567").get("ru", false).decodeToString()
        assertContains(doc, "Тестовый номер — +7 999 123 4567")
        assertContains(doc, "+79991234567")
        rejects("phone-number") { documents(phone = "tel:+71234567890") }
        rejects("phone-number") { documents(phone = "*123#") }
    }

    @Test
    fun `unknown fields versions node types actions and color tokens fail closed`() {
        fun invalid(from: String, to: String, field: String) {
            assertContains(json, from)
            rejects(field) { documents(json.replaceFirst(from, to)) }
        }
        invalid("\"version\": 1", "\"version\": 2", "version")
        invalid("\"version\": 1", "\"version\": \"1\"", "version")
        invalid("\"column\"", "\"webView\"", "webView")
        invalid("\"onSurface\"", "\"#ffffff\"", "color")
        invalid("\"dial\"", "\"intent\"", "action")
        invalid("\"dial\"", "0", "action")
        invalid("\"dial\"", "\"dial\", \"uri\": \"tel:+71234567890\"", "uri")
        invalid("\"image\"", "\"script\"", "script")
        invalid("\"heading\"", "\"bad.key\"", "key")
        invalid("headset.png", "../bad.png", "source.name")
        invalid("headset.png", "absent.png", "absent.png")
        invalid("224", "0", "width")
        invalid("\"top\": 24", "\"top\": -1", "top")
    }

    @Test
    fun `reject incomplete translations invalid parameters and damaged images`() {
        rejects("ru.heading") { documents(russian = ru.replace("heading=", "other=")) }
        rejects("ru.call") { documents(russian = ru.replace("Позвонить в клуб", " ")) }
        rejects("ru.description") { documents(russian = ru.replace("{phone}", "{user}")) }
        rejects("ru.description") { documents(russian = ru.replace("{phone}", "")) }
        rejects("ru.description") { documents(russian = ru.replace("{phone}", "{phone}{phone}")) }
        rejects("ru.heading") { documents(russian = ru + "\nheading=Ещё один") }
        rejects("headset.png") { documents(image = byteArrayOf(1, 2)) }
        rejects("headset.png") { documents(image = ByteArray(MAX_IMAGE_BYTES + 1)) }
        rejects("checksum") { documents(image = png.clone().also { it[18] = 8 }) }
        rejects("end marker") { documents(image = png.copyOf(png.size - 12)) }
        rejects("ending") { documents(image = png + byteArrayOf(1)) }
        val wide = java.awt.image.BufferedImage(1025, 1, java.awt.image.BufferedImage.TYPE_INT_RGB)
        val tooWide = java.io.ByteArrayOutputStream().use {
            javax.imageio.ImageIO.write(wide, "png", it)
            it.toByteArray()
        }
        rejects("dimensions") { documents(image = tooWide) }
    }

    @Test
    fun `bound tree depth node count and template size`() {
        rejects("depth") {
            TemplateJson.encode(layout {
                column { column { column { column { column { column { column { callButton(string("call")) } } } } } } }
            })
        }
        rejects("64 nodes") { TemplateJson.encode(layout { repeat(64) { text(string("heading"), size = 16) } }) }
        rejects("layout") { TemplateJson.decode(ByteArray(TemplateJson.MAX_BYTES + 1)) }
    }

    @Test
    fun `exact locale precedes base locale and English`() {
        val special = ru.replace("Чем можем помочь?", "Как помочь?")
        val docs = RemoteDocuments(
            json.toByteArray(),
            mapOf("ru" to ru.toByteArray(), "ru-RU" to special.toByteArray(), "en" to en),
            mapOf("headset.png" to png),
            "+12025550142"
        )
        assertContains(docs.get("ru-ru", false).decodeToString(), "Как помочь?")
        assertContains(docs.get("ru-KZ", false).decodeToString(), "Чем можем помочь?")
        assertContains(docs.get("zz", false).decodeToString(), "How can we help?")
    }

    @Test
    fun `image budget is bounded before writing AndroidX buffers`() {
        val template = layout {
            repeat(3) { image(resource("img$it.png"), string("image"), 120, 120) }
        }
        // Three valid individually bounded images still exceed the total 1 MiB budget.
        val noisy = java.awt.image.BufferedImage(360, 360, java.awt.image.BufferedImage.TYPE_INT_RGB)
        val random = java.util.Random(1)
        for (y in 0 until noisy.height) for (x in 0 until noisy.width) noisy.setRGB(x, y, random.nextInt())
        val data = java.io.ByteArrayOutputStream().use {
            javax.imageio.ImageIO.write(noisy, "png", it)
            it.toByteArray()
        }
        rejects("document") {
            RemoteDocuments(
                TemplateJson.encode(template).toByteArray(),
                mapOf("en" to "image=Die".toByteArray()),
                (0..2).associate { "img$it.png" to data },
                "+12025550142"
            )
        }
    }

    @Test
    fun `raw JSON rejects ambiguous keys unknown parameters and excessive nesting`() {
        val duplicate = json.replaceFirst("\"version\": 1", "\"version\": 1, \"version\": 1")
        rejects("version") { documents(duplicate) }
        rejects("parameters") { documents(json.replace("\"phone\"", "\"email\"")) }
        rejects("align") { documents(json.replaceFirst("\"center\"", "\"unknown\"")) }
        rejects("weight") { documents(json.replaceFirst("\"bold\"", "\"unknown\"")) }
        val nested = """{"type":"column","align":"center","children":[""".repeat(100) +
            """{"type":"button"}""" + "]}".repeat(100)
        rejects("layout") { documents("""{"version":1,"root":$nested}""") }
    }

    private fun rejects(field: String, block: () -> Unit) {
        val error = assertFailsWith<IllegalArgumentException>(block = block)
        assertContains(error.message.orEmpty(), field)
    }
}
