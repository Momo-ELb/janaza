package be.mazipro.janaza.content

import com.networknt.schema.Error
import com.networknt.schema.Schema
import com.networknt.schema.SchemaLocation
import com.networknt.schema.SchemaRegistry
import com.networknt.schema.SchemaRegistryConfig
import com.networknt.schema.dialect.Dialect
import com.networknt.schema.dialect.Dialects
import com.networknt.schema.keyword.DisallowUnknownKeywordFactory
import com.networknt.schema.path.PathType
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

// Rule `schema` (M2-11 spec, section 3): each file against the schema of its folder, JSON Schema 2020-12, with the
// schemas of content/schema/ preloaded by their $id (a .invalid domain, never fetched). A keyword unknown to 2020-12 in a
// schema (a typo such as "requried") fails the loading instead of being ignored. The messages are built here from the
// keyword and the schema, never from the library's text, which may quote the value found.

/** The rule id of the schema problems. */
const val SCHEMA_RULE = "schema"

/** Where the schemas' $id point to: `https://janaza.invalid/content/schema/v1/checklist.schema.json`. */
const val SCHEMA_ID_BASE = "https://janaza.invalid/content/schema/v1/"

/** A problem of a file against its schema: the JSON pointer of the value and the message. */
data class SchemaProblem(
    val pointer: String,
    val message: String,
)

/** The schemas of content/schema/, ready to validate the four kinds of files. */
class ContentSchemas(
    schemaFiles: List<ContentFile>,
) {
    private val mapper = JsonMapper.builder().build()

    private val byId: Map<String, String> =
        schemaFiles.associate { file ->
            val text = file.bytes.decodeToString()
            val id = mapper.readTree(text)["\$id"]?.asString()
            requireNotNull(id) { "${file.path} has no \$id" } to text
        }

    private val registry =
        SchemaRegistry.withDialect(
            Dialect.builder(Dialects.getDraft202012()).unknownKeywordFactory(DisallowUnknownKeywordFactory.getInstance()).build(),
        ) { builder ->
            builder
                .schemas(byId)
                .schemaLoader { it.fetchRemoteResources(false) }
                .schemaRegistryConfig(SchemaRegistryConfig.builder().pathType(PathType.JSON_POINTER).build())
        }

    private val schemas: Map<ContentKind, Schema> =
        ContentKind.entries.associateWith { kind ->
            val id = SCHEMA_ID_BASE + kind.schemaFile
            require(id in byId) { "content/schema/${kind.schemaFile} is missing or has another \$id" }
            registry.getSchema(SchemaLocation.of(id)).also { it.initializeValidators() }
        }

    /** The problems of [tree] against the schema of [kind], sorted, each one once. */
    fun validate(
        kind: ContentKind,
        tree: JsonNode,
    ): List<SchemaProblem> =
        schemas
            .getValue(kind)
            .validate(tree)
            .map { it.toProblem() }
            .distinct()
            .sortedWith(compareBy({ it.pointer }, { it.message }))

    private fun Error.toProblem(): SchemaProblem {
        val at = instanceLocation.toString()
        val where = schemaLocation.toString().removePrefix(SCHEMA_ID_BASE)
        return when (keyword) {
            "required" -> SchemaProblem(at.child(property), "is required")

            "additionalProperties" -> SchemaProblem(at.child(safeKey(property)), "is not allowed here")

            // A forbidden property, written "x": false (common.schema.json, rule of writing for the strict mode of ajv).
            "false" -> SchemaProblem(at, "is not allowed here")

            "not" -> notProblem(at, schemaNode, where)

            "contains", "minContains" -> SchemaProblem(at, containsMessage(where))

            "type" -> SchemaProblem(at, typeMessage(at, schemaNode))

            else -> SchemaProblem(at, KEYWORD_MESSAGES[keyword]?.invoke(schemaNode) ?: "breaks $where")
        }
    }

    /** `not: {required: [a, b]}`, the form the schemas use ("not both"), said plainly; any other `not` by its location. */
    private fun notProblem(
        at: String,
        schema: JsonNode,
        where: String,
    ): SchemaProblem {
        val required = schema["required"]?.values()?.map { it.asString() }
        return if (required != null && required.size > 1) {
            SchemaProblem(at, "must not have ${required.joinToString(" and ")} together")
        } else {
            SchemaProblem(at, "must not match $where")
        }
    }

    /**
     * The expected type; for a fingerprint, why it is not a string: YAML reads `1234567890123456` as an integer and
     * `12e4567890123456` as a float when they are not between quotes (sprint 3 spec, part C).
     */
    private fun typeMessage(
        at: String,
        schema: JsonNode,
    ): String {
        val expected = "must be ${if (schema.isArray) schema.values().joinToString(" or ") { it.asString() } else schema.asString()}"
        return if (at.substringAfterLast('/') == "fr_hash") "$expected: write it between quotes" else expected
    }

    /** `contains: {properties: {type: {const: MOSQUE}}}` says "must contain an item whose type is MOSQUE". */
    private fun containsMessage(where: String): String {
        val contains = schemaAt(where.removeSuffix("/contains") + "/contains")
        val constants =
            contains
                ?.path("properties")
                ?.properties()
                ?.mapNotNull { (name, property) -> property["const"]?.let { "$name is ${it.asString()}" } }
                .orEmpty()
        return if (constants.isEmpty()) {
            "must contain an item that matches $where"
        } else {
            "must contain an item whose ${constants.joinToString(
                " and ",
            )}"
        }
    }

    /** The node of a schema at `<file>#<pointer>`, such as `checklist.schema.json#/allOf/1/then`. */
    private fun schemaAt(where: String): JsonNode? {
        val file = where.substringBefore('#')
        val fragment = where.substringAfter('#', "")
        return byId[SCHEMA_ID_BASE + file]?.let { mapper.readTree(it).at(fragment) }?.takeUnless { it.isMissingNode }
    }

    /** A key outside the schema is shown only when it looks like a property name: it is written by hand in the file. */
    private fun safeKey(key: String?): String = key?.takeIf { PROPERTY_NAME.matches(it) } ?: "<key>"

    private companion object {
        val PROPERTY_NAME = Regex("[a-z][a-z0-9_]{0,63}")

        /** The message of a keyword, from the value it has in the schema (never from the value found in the file). */
        val KEYWORD_MESSAGES: Map<String, (JsonNode) -> String> =
            mapOf(
                "enum" to { schema -> "must be one of ${schema.values().joinToString { it.asString() }}" },
                "const" to { schema -> "must be $schema" },
                "pattern" to { schema -> "must match ${schema.asString()}" },
                "minLength" to { schema -> "must have at least $schema characters" },
                "maxLength" to { schema -> "must have at most $schema characters" },
                "minimum" to { schema -> "must be at least $schema" },
                "maximum" to { schema -> "must be at most $schema" },
                "minItems" to { schema -> "must have at least $schema items" },
                "maxItems" to { schema -> "must have at most $schema items" },
                "uniqueItems" to { _ -> "must not repeat an item" },
                "minProperties" to { schema -> "must have at least $schema properties" },
                "maxProperties" to { schema -> "must have at most $schema ${if (schema.asInt() == 1) "property" else "properties"}" },
            )
    }
}
