package ru.gohasoft.wanderingtable.remoteui

import androidx.compose.remote.core.Operation
import androidx.compose.remote.core.Operations.COMPONENT_VALUE
import androidx.compose.remote.core.Operations.CONTAINER_END
import androidx.compose.remote.core.Operations.HOST_METADATA_ACTION
import androidx.compose.remote.core.Operations.MODIFIER_CLICK
import androidx.compose.remote.core.operations.ComponentValue
import androidx.compose.remote.core.operations.TextData
import androidx.compose.remote.core.operations.layout.Component
import androidx.compose.remote.core.operations.layout.managers.CoreText
import androidx.compose.remote.core.operations.layout.modifiers.HostActionMetadataOperation

/** The sole extension to the passive profile is one click with literal dial metadata. */
internal class SupportAction(private val phone: String) {
    private val texts = mutableMapOf<Int, String>()
    private val displayed = mutableSetOf<Int>()
    private val components = mutableSetOf<Int>()
    private val dimensions = mutableSetOf<Int>()
    private var metadata: Int? = null
    private var inClick = false

    // A click is a container. Do not admit additional actions, nested layouts or state changes.
    fun accepts(code: Int): Boolean {
        if (inClick) {
            if (metadata == null) {
                require(code == HOST_METADATA_ACTION) { "expected a dial action" }
                return true
            }
            require(code == CONTAINER_END) { "expected the end of the dial action" }
            inClick = false
        } else if (code == MODIFIER_CLICK) {
            require(metadata == null) { "multiple click targets" }
            inClick = true
            return true
        }
        return code == COMPONENT_VALUE
    }

    fun record(op: Operation) {
        when (op) {
            is HostActionMetadataOperation -> {
                require(op.actionId == 1) { "unexpected host action" }
                metadata = op.metadataId
            }
            is Component -> {
                require(op.componentId != 1) { "component id collides with dial action" }
                components.add(op.componentId)
                if (op is CoreText) op.textId?.let(displayed::add)
            }
            // Rounded clipping emits width and height references even for a fixed radius.
            is ComponentValue -> require(
                (op.type == ComponentValue.WIDTH || op.type == ComponentValue.HEIGHT) &&
                    op.componentId in components && op.valueId in 42..10000 && dimensions.add(op.valueId)
            ) { "invalid layout dimension" }
            is TextData -> require(texts.put(op.mTextId, op.mText) == null) { "duplicate text id" }
        }
    }

    fun finish() {
        require(dimensions.none(texts::containsKey)) { "dimension shadows a text id" }
        val id = requireNotNull(metadata) { "missing dial action" }
        require(!inClick && texts[id] == phone.replace(" ", "")) { "dial number differs from configuration" }
        val formatted = Regex("(?<![+0-9])" + Regex.escape(phone) + "(?![0-9])")
        require(displayed.any { formatted.containsMatchIn(texts[it].orEmpty()) }) {
            "missing configured phone in displayed text"
        }
    }
}
