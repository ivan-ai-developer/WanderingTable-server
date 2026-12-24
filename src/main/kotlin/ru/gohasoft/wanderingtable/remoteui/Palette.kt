package ru.gohasoft.wanderingtable.remoteui

// WanderingTableTheme v1. The bytes are also part of a publication's input revisions.
internal val DEFAULT_PALETTE = """
    light.onSurface=FF1B1830
    light.onSurfaceVariant=FF6B6485
    light.secondary=FFE8A33D
    light.onSecondary=FF332960
    dark.onSurface=FFF5F2FF
    dark.onSurfaceVariant=FFA79FC8
    dark.secondary=FFE8A33D
    dark.onSecondary=FF332960
""".trimIndent().encodeToByteArray()

internal class Palette private constructor(private val colors: Map<String, Long>) {
    fun color(token: ColorToken, dark: Boolean) = colors.getValue(if (dark) "dark.$token" else "light.$token")

    companion object {
        const val MAX_BYTES = 2048

        fun parse(bytes: ByteArray): Palette {
            require(bytes.size <= MAX_BYTES) { "palette: too large" }
            val props = readProperties("palette", bytes)
            val keys = listOf("light", "dark").flatMap { mode -> ColorToken.entries.map { "$mode.$it" } }
            val colors = keys.associateWith { key ->
                val color = props.getProperty(key).orEmpty()
                require(color.matches(Regex("FF[0-9A-Fa-f]{6}"))) { "palette.$key: expected FFRRGGBB" }
                color.toLong(16)
            }
            require(props.size == keys.size) { "palette: unknown token" }
            return Palette(colors)
        }
    }
}
