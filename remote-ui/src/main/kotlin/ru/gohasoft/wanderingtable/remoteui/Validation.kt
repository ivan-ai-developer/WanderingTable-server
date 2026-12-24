package ru.gohasoft.wanderingtable.remoteui

private val key = Regex("[a-z][A-Za-z0-9_]{0,63}")
private val png = Regex("[a-zA-Z0-9][a-zA-Z0-9_-]{0,63}\\.png")

internal fun Template.validate() {
    require(version == 1) { "version: expected 1" }
    require(root is Node.Column) { "root.type: expected column" }
    var count = 0
    var imageCount = 0
    val keys = mutableMapOf<String, List<Parameter>>()

    fun checkString(ref: StringRef, path: String) {
        require(key.matches(ref.key)) { "$path.key: invalid string key" }
        require(ref.parameters.distinct() == ref.parameters) { "$path.parameters: duplicate parameter" }
        val previous = keys.putIfAbsent(ref.key, ref.parameters)
        require(previous == null || previous == ref.parameters) { "$path.parameters: conflicting parameters" }
    }

    fun visit(node: Node, path: String, depth: Int) {
        require(depth <= 8) { "$path: depth exceeds 8" }
        require(++count <= 64) { "$path: more than 64 nodes" }
        when (node) {
            is Node.Column -> {
                require(node.children.isNotEmpty()) { "$path.children: empty column" }
                node.children.forEachIndexed { index, child -> visit(child, "$path.children[$index]", depth + 1) }
            }
            is Node.Image -> {
                require(++imageCount <= 4) { "$path: more than 4 images" }
                require(png.matches(node.source.name)) { "$path.source.name: expected a PNG file name" }
                require(node.width in 1..360) { "$path.width: expected 1..360 dp" }
                require(node.height in 1..512) { "$path.height: expected 1..512 dp" }
                checkString(node.description, "$path.description")
            }
            is Node.Text -> {
                require(node.size in 12..48) { "$path.size: expected 12..48 sp" }
                require(node.top in 0..96) { "$path.top: expected 0..96 dp" }
                require(node.bottom in 0..96) { "$path.bottom: expected 0..96 dp" }
                checkString(node.text, "$path.text")
            }
            is Node.Button -> checkString(node.label, "$path.label")
        }
    }

    visit(root, "root", 1)
}

fun Node.walk(visit: (Node) -> Unit) {
    visit(this)
    if (this is Node.Column) children.forEach { it.walk(visit) }
}
