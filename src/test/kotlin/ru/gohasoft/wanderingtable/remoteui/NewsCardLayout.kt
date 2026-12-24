package ru.gohasoft.wanderingtable.remoteui

import java.io.File

/** A self-contained, non-interactive card. The Android host owns navigation to the post. */
internal fun newsCardLayout() = layout(Align.start) {
    text(string("title"), 28, weight = Weight.bold, align = Align.center, bottom = 16)
    text(string("excerpt"), 16, color = ColorToken.onSurfaceVariant, align = Align.start)
}

fun main(args: Array<String>) {
    val directory = File(args.single()).apply { mkdirs() }
    val template = TemplateJson.encode(newsCardLayout()).encodeToByteArray()
    val locales = mapOf(
        "en" to "title=Saturday at the club\nexcerpt=Bring a friend and learn a new board game together.",
        "ru" to "title=Суббота в клубе\nexcerpt=Приходите с друзьями. Мы поможем выбрать настольную игру и объясним правила перед началом партии.",
    ).mapValues { it.value.encodeToByteArray() }
    val card = RemoteUiSources(layout = template, locales = locales)
    val compiled = card.compile("+12025550142")
    directory.resolve("layout.json").writeBytes(template)
    for ((language, dictionary) in locales) {
        directory.resolve("messages_$language.properties").writeBytes(dictionary)
        val variants = compiled.rendered.getValue(language)
        directory.resolve("card-$language-light.rc").writeBytes(variants.getValue(false))
        directory.resolve("card-$language-dark.rc").writeBytes(variants.getValue(true))
    }
}
