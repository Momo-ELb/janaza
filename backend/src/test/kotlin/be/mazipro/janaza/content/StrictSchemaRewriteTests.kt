package be.mazipro.janaza.content

import com.networknt.schema.SchemaRegistry
import com.networknt.schema.dialect.Dialects
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.Arguments.arguments
import org.junit.jupiter.params.provider.MethodSource
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.node.JsonNodeFactory
import tools.jackson.databind.node.ObjectNode
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/**
 * The rewrite of the schemas v1 for the strict mode of ajv (sprint 3 spec, part B.2) changes no validation result.
 *
 * Each subschema it rewrote accepts and refuses the same objects as the form it replaced, on every combination of the
 * properties they name. Each one sits next to `"type": "object"`, so a value that is not an object is refused either
 * way. Replacing a subschema with an equivalent one keeps the whole schema equivalent, as long as no keyword reads the
 * annotations of `properties` (`unevaluatedProperties`): the files of content/ and the examples validate as before.
 * The architect checked the same with ajv 8.20 on 2026-10-31 (26 files of content/, 4 examples, 2 mutations).
 */
class StrictSchemaRewriteTests {
    private val mapper = JsonMapper.builder().build()
    private val schemas: Map<String, JsonNode> =
        REPOSITORY_SCHEMAS.associate { it.path.removePrefix("schema/") to mapper.readTree(it.bytes.decodeToString()) }
    private val registry = SchemaRegistry.withDialect(Dialects.getDraft202012())

    @ParameterizedTest(name = "{0}#{1}{2}")
    @MethodSource("rewrites")
    fun `B2 a rewritten subschema accepts and refuses the objects its former form did`(
        file: String,
        owner: String,
        at: String,
        before: String,
    ) {
        val schema = schemas.getValue(file)
        val after = schema.at(owner + at)
        val former = mapper.readTree(before)

        assertFalse(after.isMissingNode, "$file#$owner$at")
        assertEquals("object", schema.at(owner)["type"]?.asString(), "$file#$owner applies to objects only")
        probes(namesIn(former) + namesIn(after)).forEach { probe ->
            assertEquals(accepts(former, probe), accepts(after, probe), "$file#$owner$at on $probe")
        }
    }

    @Test
    fun `B2 every schema object that has required declares those properties in its own properties (strictRequired)`() {
        val undeclared =
            schemas.flatMap { (file, schema) ->
                objectsOf(schema, "").flatMap { (pointer, node) ->
                    val declared = node["properties"]?.propertyNames()?.toSet().orEmpty()
                    node["required"]
                        ?.takeIf { it.isArray }
                        ?.values()
                        ?.map { it.asString() }
                        .orEmpty()
                        .filter { it !in declared }
                        .map { "$file#$pointer: $it" }
                }
            }

        assertEquals(emptyList(), undeclared)
    }

    @Test
    fun `B2 no schema reads the annotations of properties, so an equivalent subschema keeps its schema equivalent`() {
        val readers =
            schemas.flatMap { (file, schema) ->
                objectsOf(schema, "").filter { (_, node) -> node.has("unevaluatedProperties") }.map { (pointer, _) -> "$file#$pointer" }
            }

        assertEquals(emptyList(), readers)
    }

    /** Whether [schema], a subschema without `$ref`, accepts [instance] under the draft 2020-12. */
    private fun accepts(
        schema: JsonNode,
        instance: JsonNode,
    ): Boolean {
        val standalone =
            if (schema.isObject) {
                (schema.deepCopy() as ObjectNode).put("\$schema", "https://json-schema.org/draft/2020-12/schema")
            } else {
                schema
            }
        return registry.getSchema(standalone).validate(instance).isEmpty()
    }

    /** The property names that [schema] requires or describes, at any depth. */
    private fun namesIn(schema: JsonNode): Set<String> =
        objectsOf(schema, "")
            .flatMap { (_, node) ->
                node["required"]?.values()?.map { it.asString() }.orEmpty() + node["properties"]?.propertyNames().orEmpty()
            }.toSet()

    /** Every object of [node] with its JSON pointer, [node] included. */
    private fun objectsOf(
        node: JsonNode,
        at: String,
    ): List<Pair<String, JsonNode>> =
        when {
            node.isObject -> listOf(at to node) + node.properties().flatMap { (name, value) -> objectsOf(value, at.child(name)) }
            node.isArray -> node.values().flatMapIndexed { index, value -> objectsOf(value, at.child(index)) }
            else -> emptyList()
        }

    /** One object per subset of [names] and of another property, each present property set to a string. */
    private fun probes(names: Set<String>): List<ObjectNode> {
        val all = (names + "fictif_autre").toList()
        return (0 until (1 shl all.size)).map { subset ->
            JsonNodeFactory.instance.objectNode().also { probe ->
                all.forEachIndexed { index, name -> if (subset and (1 shl index) != 0) probe.put(name, "Fictif") }
            }
        }
    }

    companion object {
        /** The table of part B.2: the file, the schema object that applies the subschema, its location there, its former form. */
        @JvmStatic
        fun rewrites(): List<Arguments> =
            listOf(
                arguments("checklist.schema.json", "", "/allOf/0/then", """{"not": {"required": ["summary"]}}"""),
                arguments("checklist.schema.json", "", "/allOf/0/else", """{"required": ["summary"]}"""),
                arguments("checklist.schema.json", "/\$defs/cost", "/then", """{"required": ["min_eur", "max_eur"]}"""),
                arguments(
                    "checklist.schema.json",
                    "/\$defs/cost",
                    "/else",
                    """{"not": {"anyOf": [{"required": ["min_eur"]}, {"required": ["max_eur"]}]}}""",
                ),
                arguments(
                    "common.schema.json",
                    "/\$defs/translation",
                    "/allOf/1/then",
                    """{"required": ["text", "fr_hash"], """ +
                        """"not": {"anyOf": [{"required": ["reviewed_by"]}, {"required": ["reviewed_at"]}]}}""",
                ),
                arguments(
                    "common.schema.json",
                    "/\$defs/translation",
                    "/allOf/2/then",
                    """{"required": ["text", "fr_hash", "reviewed_by", "reviewed_at"]}""",
                ),
                arguments("common.schema.json", "/\$defs/call_target", "/then", """{"not": {"required": ["key"]}}"""),
                arguments("common.schema.json", "/\$defs/phone", "/not", """{"required": ["always_open", "hours"]}"""),
                arguments(
                    "cemetery.schema.json",
                    "/properties/conditions/properties/residents",
                    "/then",
                    """{"required": ["communes"]}""",
                ),
                arguments("cemetery.schema.json", "", "/then", """{"required": ["location"]}"""),
                arguments("authority.schema.json", "", "/then", """{"required": ["commune"]}"""),
            )
    }
}
