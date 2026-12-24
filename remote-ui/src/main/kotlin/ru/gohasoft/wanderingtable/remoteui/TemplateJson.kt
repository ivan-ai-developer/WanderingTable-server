package ru.gohasoft.wanderingtable.remoteui

import tools.jackson.core.JacksonException
import tools.jackson.core.StreamReadConstraints
import tools.jackson.core.StreamReadFeature
import tools.jackson.core.json.JsonFactory
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.MapperFeature
import tools.jackson.databind.cfg.EnumFeature
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinFeature
import tools.jackson.module.kotlin.kotlinModule

object TemplateJson {
    const val MAX_BYTES = 64 * 1024
    // Bound nesting during parsing, before Kotlin objects are constructed. Each column
    // uses two levels (the object and its children array). The semantic limit is 8 nodes.
    private val factory = JsonFactory.builder()
        .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(24).build())
        .build()
    private val mapper = JsonMapper.builder(factory)
        .addModule(kotlinModule { enable(KotlinFeature.StrictNullChecks) })
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
        .enable(EnumFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
        .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
        .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
        .build()

    fun encode(template: Template): String {
        template.validate()
        val json = mapper.writerWithDefaultPrettyPrinter().writeValueAsString(template)
        require(json.toByteArray().size <= MAX_BYTES) { "layout exceeds $MAX_BYTES bytes" }
        return json
    }

    fun decode(bytes: ByteArray): Template {
        require(bytes.size in 1..MAX_BYTES) { "layout must be 1..$MAX_BYTES bytes" }
        val template = try {
            mapper.readValue(bytes, Template::class.java)
        } catch (e: JacksonException) {
            throw IllegalArgumentException("layout: ${e.message}", e)
        }
        requireNotNull(template) { "layout must be an object" }
        template.validate()
        return template
    }
}
