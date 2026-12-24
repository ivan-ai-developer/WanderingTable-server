package ru.gohasoft.wanderingtable.remoteui

import androidx.compose.remote.creation.dsl.*

private const val CALL_ACTION = 1

internal fun render(
    root: Node,
    strings: Map<String, String>,
    images: Map<String, Png>,
    dialNumber: String,
    dark: Boolean,
    palette: Palette
): ByteArray = createRcBuffer(RcProfile.AndroidX, RcHeaderTag.densityBehavior(RcDensityBehavior.Dp)) {
    val bitmaps = images.mapValues { (_, image) -> remoteBitmap(image.width, image.height, image.bytes) }
    val number = remoteText(dialNumber)

    fun RcScope.draw(node: Node) {
        when (node) {
            is Node.Column -> Column(Modifier.fillMaxWidth(), horizontal = node.align.horizontal()) {
                node.children.forEach { draw(it) }
            }
            is Node.Image -> Image(
                bitmaps.getValue(node.source.name),
                Modifier.size(node.width.toFloat(), node.height.toFloat()),
                contentDescription = strings.getValue(node.description.key)
            )
            is Node.Text -> Text(
                text = strings.getValue(node.text.key),
                modifier = Modifier.fillMaxWidth().padding(top = node.top.toFloat(), bottom = node.bottom.toFloat()),
                fontSize = node.size.rsp,
                fontWeight = if (node.weight == Weight.bold) RcFontWeight.Bold else RcFontWeight.Normal,
                textAlign = node.align.textAlign(),
                color = palette.color(node.color, dark)
            )
            is Node.Button -> Box(
                modifier = Modifier.fillMaxWidth()
                    .clip(RcShape.roundedCorner(28f))
                    .background(palette.color(node.background, dark))
                    .semantics { role(RcRole.Button) }
                    .onClick {
                        when (node.action) {
                            Action.dial -> hostAction(CALL_ACTION, number)
                        }
                    }
                    .padding(24f, 16f, 24f, 16f),
                horizontal = RcHorizontalPositioning.Center,
                vertical = RcVerticalPositioning.Center
            ) {
                Text(
                    text = strings.getValue(node.label.key),
                    fontSize = 16.rsp,
                    fontWeight = RcFontWeight.Bold,
                    textAlign = RcTextAlign.Center,
                    color = palette.color(node.color, dark)
                )
            }
        }
    }

    draw(root)
}

private fun Align.horizontal() = when (this) {
    Align.start -> RcHorizontalPositioning.Start
    Align.center -> RcHorizontalPositioning.Center
    Align.end -> RcHorizontalPositioning.End
}

private fun Align.textAlign() = when (this) {
    Align.start -> RcTextAlign.Start
    Align.center -> RcTextAlign.Center
    Align.end -> RcTextAlign.End
}
