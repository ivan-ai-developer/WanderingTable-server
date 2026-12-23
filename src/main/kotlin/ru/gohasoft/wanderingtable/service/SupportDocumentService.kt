package ru.gohasoft.wanderingtable.service

import androidx.compose.remote.creation.dsl.*
import org.springframework.beans.factory.annotation.Value
import org.springframework.core.io.ClassPathResource
import org.springframework.stereotype.Service
import java.util.Locale
import java.util.ResourceBundle
import java.util.concurrent.ConcurrentHashMap

@Service
class SupportDocumentService(
    @Value("\${app.support.phone-number:+1 202 555 0142}") private val phone: String
) {
    private val dialNumber = phone.replace(" ", "").also {
        require(it.matches(Regex("""\+[1-9][0-9]{6,14}"""))) { "Invalid support phone number" }
    }
    private val illustration = ClassPathResource("support/headset.png").contentAsByteArray
    private val documents = ConcurrentHashMap<Variant, ByteArray>()

    // Keep at most four immutable variants, regardless of the incoming language tag.
    fun get(language: String, dark: Boolean): ByteArray {
        val locale = if (Locale.forLanguageTag(language).language == "ru") Locale.forLanguageTag("ru") else Locale.ENGLISH
        return documents.computeIfAbsent(Variant(locale, dark), ::create)
    }

    private fun create(variant: Variant): ByteArray {
        val copy = ResourceBundle.getBundle("support.messages", variant.locale)
        val description = copy.getString("description").format(phone)
        return createRcBuffer(
            RcProfile.AndroidX,
            RcHeaderTag.densityBehavior(RcDensityBehavior.Dp)
        ) {
            val image = remoteBitmap(672, 504, illustration)
            val number = remoteText(dialNumber)
            Column(Modifier.fillMaxWidth(), horizontal = RcHorizontalPositioning.Center) {
                Image(image, Modifier.size(224f, 168f), contentDescription = copy.getString("image"))
                Text(
                    text = copy.getString("heading"),
                    modifier = Modifier.fillMaxWidth().padding(top = 24f),
                    fontSize = 24.rsp,
                    fontWeight = RcFontWeight.Bold,
                    textAlign = RcTextAlign.Center,
                    color = if (variant.dark) 0xFFF5F2FF else 0xFF1B1830
                )
                Text(
                    text = description,
                    modifier = Modifier.fillMaxWidth().padding(top = 12f, bottom = 24f),
                    fontSize = 16.rsp,
                    textAlign = RcTextAlign.Center,
                    color = if (variant.dark) 0xFFA79FC8 else 0xFF6B6485
                )
                Box(
                    modifier = Modifier.fillMaxWidth()
                        .clip(RcShape.roundedCorner(28f))
                        .background(0xFFE8A33D)
                        .semantics { role(RcRole.Button) }
                        .onClick { hostAction(CALL_ACTION, number) }
                        .padding(24f, 16f, 24f, 16f),
                    horizontal = RcHorizontalPositioning.Center,
                    vertical = RcVerticalPositioning.Center
                ) {
                    Text(
                        text = copy.getString("call"),
                        fontSize = 16.rsp,
                        fontWeight = RcFontWeight.Bold,
                        textAlign = RcTextAlign.Center,
                        color = 0xFF332960
                    )
                }
            }
        }
    }

    private data class Variant(val locale: Locale, val dark: Boolean)

    private companion object {
        const val CALL_ACTION = 1
    }
}
