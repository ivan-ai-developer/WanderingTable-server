package ru.gohasoft.wanderingtable.remoteui

@DslMarker
annotation class RemoteUiDsl

fun string(key: String, vararg parameters: Parameter) = StringRef(key, parameters.toList())
fun resource(name: String) = ResourceRef(name)

fun layout(align: Align = Align.center, block: ColumnBuilder.() -> Unit): Template =
    Template(version = 1, root = ColumnBuilder().apply(block).build(align))

@RemoteUiDsl
class ColumnBuilder internal constructor() {
    private val children = mutableListOf<Node>()

    fun column(align: Align = Align.center, block: ColumnBuilder.() -> Unit) {
        children += ColumnBuilder().apply(block).build(align)
    }

    fun image(source: ResourceRef, description: StringRef, width: Int, height: Int) {
        children += Node.Image(source, description, width, height)
    }

    fun text(
        text: StringRef,
        size: Int,
        color: ColorToken = ColorToken.onSurface,
        weight: Weight = Weight.normal,
        align: Align = Align.center,
        top: Int = 0,
        bottom: Int = 0
    ) {
        children += Node.Text(text, size, weight, color, align, top, bottom)
    }

    fun callButton(
        label: StringRef,
        background: ColorToken = ColorToken.secondary,
        color: ColorToken = ColorToken.onSecondary
    ) {
        children += Node.Button(label, Action.dial, background, color)
    }

    internal fun build(align: Align) = Node.Column(align, children.toList())
}
