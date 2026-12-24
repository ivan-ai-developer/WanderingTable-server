package ru.gohasoft.wanderingtable.remoteui

// Authoring example. The server reads only the resulting JSON, never Kotlin source.
internal fun supportLayout() = layout {
    image(resource("headset.png"), string("image"), width = 224, height = 168)
    text(string("heading"), size = 24, weight = Weight.bold, top = 24)
    text(
        string("description", Parameter.phone),
        size = 16,
        color = ColorToken.onSurfaceVariant,
        top = 12,
        bottom = 24
    )
    callButton(string("call"))
}

fun main(args: Array<String>) {
    val output = java.io.File(args.single())
    output.parentFile.mkdirs()
    output.writeText(TemplateJson.encode(supportLayout()).replace("\r\n", "\n") + "\n")
}
