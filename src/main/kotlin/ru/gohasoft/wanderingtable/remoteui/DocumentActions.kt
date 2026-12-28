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

private enum class HostActionType(val id: Int, val valid: (String) -> Boolean) {
    DIAL(1, Regex("""\+[1-9][0-9]{6,14}""")::matches),
    OPEN_URL(2, ::isRemoteUrl),
    // Keep in sync with the Android DeepLinkCodec. No external schemes or arbitrary routes.
    NAVIGATE(3, Regex("wanderingtable://(?:news|events)/[A-Za-z0-9_-]{1,128}")::matches),
}

private fun isRemoteUrl(value: String): Boolean {
    if (value.length !in 9..2048 || value.any { it !in '!'..'~' || it == '\\' }) return false
    val uri = try {
        java.net.URI(value)
    } catch (_: java.net.URISyntaxException) {
        return false
    }
    val host = uri.host ?: return false
    return uri.scheme == "https" && uri.rawUserInfo == null &&
        (uri.rawAuthority == host || uri.rawAuthority == "$host:443")
}

/** Structural checks are shared. Support additionally pins its single target to the club phone. */
internal class DocumentActions(private val supportPhone: String? = null) {
    private val actions = mutableListOf<Pair<HostActionType, Int>>()
    private val texts = mutableMapOf<Int, String>()
    private val displayed = mutableSetOf<Int>()
    private val components = mutableSetOf<Int>()
    private val dimensions = mutableSetOf<Int>()
    private enum class Click { OUTSIDE, ACTION, END }
    private var click = Click.OUTSIDE

    // A click is a container. Do not admit additional actions, nested layouts or state changes.
    fun accepts(code: Int): Boolean {
        when (click) {
            Click.ACTION -> {
                require(code == HOST_METADATA_ACTION) { "expected a host action" }
                click = Click.END
                return true
            }
            Click.END -> {
                require(code == CONTAINER_END) { "expected the end of the click" }
                click = Click.OUTSIDE
            }
            Click.OUTSIDE -> if (code == MODIFIER_CLICK) {
                click = Click.ACTION
                return true
            }
        }
        return code == COMPONENT_VALUE
    }

    fun record(op: Operation) {
        when (op) {
            is HostActionMetadataOperation -> {
                val type = requireNotNull(HostActionType.entries.find { it.id == op.actionId }) {
                    "unknown host action"
                }
                actions.add(type to op.metadataId)
            }
            is Component -> {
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
        require(click == Click.OUTSIDE) { "incomplete click" }
        for ((type, id) in actions) {
            require(type.id !in components) { "component id collides with action" }
            require(type.valid(requireNotNull(texts[id]) { "missing literal metadata" })) { "invalid action metadata" }
        }
        val phone = supportPhone ?: return
        val (type, id) = requireNotNull(actions.singleOrNull()) { "support requires one click" }
        require(type == HostActionType.DIAL && texts[id] == phone.replace(" ", "")) {
            "dial number differs from configuration"
        }
        val formatted = Regex("(?<![+0-9])" + Regex.escape(phone) + "(?![0-9])")
        require(displayed.any { formatted.containsMatchIn(texts[it].orEmpty()) }) {
            "missing configured phone in displayed text"
        }
    }
}
