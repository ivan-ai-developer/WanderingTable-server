package ru.gohasoft.wanderingtable.remoteui

import com.fasterxml.jackson.annotation.JsonSubTypes
import com.fasterxml.jackson.annotation.JsonTypeInfo

data class Template(val version: Int, val root: Node)

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes(
    JsonSubTypes.Type(Node.Column::class, name = "column"),
    JsonSubTypes.Type(Node.Image::class, name = "image"),
    JsonSubTypes.Type(Node.Text::class, name = "text"),
    JsonSubTypes.Type(Node.Button::class, name = "button")
)
sealed interface Node {
    data class Column(val align: Align, val children: List<Node>) : Node
    data class Image(val source: ResourceRef, val description: StringRef, val width: Int, val height: Int) : Node
    data class Text(
        val text: StringRef,
        val size: Int,
        val weight: Weight,
        val color: ColorToken,
        val align: Align,
        val top: Int,
        val bottom: Int
    ) : Node

    data class Button(
        val label: StringRef,
        val action: Action,
        val background: ColorToken,
        val color: ColorToken
    ) : Node
}

data class StringRef(val key: String, val parameters: List<Parameter> = emptyList())
data class ResourceRef(val name: String)

enum class Align { start, center, end }
enum class Weight { normal, bold }
enum class ColorToken { onSurface, onSurfaceVariant, secondary, onSecondary }
enum class Action { dial }
enum class Parameter { phone }
