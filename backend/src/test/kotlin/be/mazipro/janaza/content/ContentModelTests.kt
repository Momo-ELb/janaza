package be.mazipro.janaza.content

import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import kotlin.reflect.KClass
import kotlin.reflect.full.primaryConstructor
import kotlin.reflect.jvm.jvmErasure
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * The Kotlin model and the schemas say the same thing (ADR 0006, consequences; StageKamp ADR 0009): at every object of
 * a schema, the properties are the parameters of the class, in snake_case, and the required properties are exactly the
 * parameters that are neither nullable nor optional. A property that the schema requires only under a condition (if/then)
 * stays optional in the model.
 */
class ContentModelTests {
    private val mapper = JsonMapper.builder().build()
    private val schemas: Map<String, JsonNode> =
        REPOSITORY_SCHEMAS.associate { it.path.removePrefix("schema/") to mapper.readTree(it.bytes.decodeToString()) }

    @ParameterizedTest
    @EnumSource(ContentKind::class)
    fun `ADR 0006 the model of each kind has the properties and the required properties of its schema`(kind: ContentKind) {
        val differences = mutableListOf<String>()
        compare(kind.schemaFile, schemas.getValue(kind.schemaFile), MODEL_CLASSES.getValue(kind), kind.schemaFile, differences)

        assertEquals(emptyList(), differences)
    }

    @Test
    fun `the four examples convert to their model`() {
        assertIs<Checklist>(toModel(ContentKind.CHECKLIST, ContentSchemaTests.example(ContentKind.CHECKLIST)))
        assertIs<Cemetery>(toModel(ContentKind.CEMETERY, ContentSchemaTests.example(ContentKind.CEMETERY)))
        assertIs<Consulate>(toModel(ContentKind.CONSULATE, ContentSchemaTests.example(ContentKind.CONSULATE)))
        val authority = assertIs<Authority>(toModel(ContentKind.AUTHORITY, ContentSchemaTests.example(ContentKind.AUTHORITY)))
        assertEquals(
            PhoneLabel.CIVIL_REGISTRY,
            authority.contacts.phones
                .single()
                .label,
        )
    }

    @Test
    fun `N11 a reviewer is named only with its consent, false when name_public is absent`() {
        val checklist = toModel(ContentKind.CHECKLIST, ContentSchemaTests.example(ContentKind.CHECKLIST)) as Checklist

        assertEquals(listOf(true, false), checklist.reviewers.map { it.namePublic })
    }

    @Test
    fun `the translation statuses keep their names of ADR 0008`() {
        val checklist = toModel(ContentKind.CHECKLIST, ContentSchemaTests.example(ContentKind.CHECKLIST)) as Checklist
        val title = checklist.steps.first().title

        assertEquals(TranslationStatus.TO_REVIEW, title.nl.status)
        assertEquals(TranslationStatus.TO_TRANSLATE, title.ar.status)
        assertEquals("0dbe187aab982242", title.nl.frHash)
    }

    /** Compares the object schema [schema] of [file] with [type], then each nested object with the type of its property. */
    private fun compare(
        file: String,
        schema: JsonNode,
        type: KClass<*>,
        at: String,
        differences: MutableList<String>,
    ) {
        val (schemaFile, resolved) = resolve(file, schema)
        val properties = resolved["properties"]?.propertyNames()?.toSet().orEmpty()
        val required =
            resolved["required"]
                ?.values()
                ?.map { it.asString() }
                ?.toSet()
                .orEmpty()
        val parameters = checkNotNull(type.primaryConstructor) { "$type" }.parameters.associateBy { snakeCase(checkNotNull(it.name)) }
        if (properties != parameters.keys) differences += "$at: schema $properties, ${type.simpleName} ${parameters.keys}"
        val notOptional = parameters.filterValues { !it.isOptional && !it.type.isMarkedNullable }.keys
        if (required != notOptional) differences += "$at: schema requires $required, ${type.simpleName} $notOptional"
        (properties intersect parameters.keys).forEach { name ->
            val (propertyFile, property) = resolve(schemaFile, resolved["properties"][name])
            val parameterType = parameters.getValue(name).type
            when {
                property.has("properties") -> {
                    compare(propertyFile, property, parameterType.jvmErasure, "$at/$name", differences)
                }

                property["type"]?.asString() == "array" -> {
                    val (itemsFile, items) = resolve(propertyFile, property["items"])
                    if (items.has("properties")) {
                        val element = checkNotNull(parameterType.arguments.single().type).jvmErasure
                        compare(itemsFile, items, element, "$at/$name[]", differences)
                    }
                }
            }
        }
    }

    /** Follows `$ref` (`#/$defs/x` or `common.schema.json#/$defs/x`) from [file] to the schema it names. */
    private fun resolve(
        file: String,
        schema: JsonNode,
    ): Pair<String, JsonNode> {
        val ref = schema["\$ref"]?.asString() ?: return file to schema
        val target = ref.substringBefore('#').ifEmpty { file }
        return resolve(target, schemas.getValue(target).at(ref.substringAfter('#')))
    }

    private fun snakeCase(name: String): String = name.replace(Regex("([A-Z])")) { "_" + it.value.lowercase() }

    companion object {
        val MODEL_CLASSES =
            mapOf(
                ContentKind.CHECKLIST to Checklist::class,
                ContentKind.CEMETERY to Cemetery::class,
                ContentKind.CONSULATE to Consulate::class,
                ContentKind.AUTHORITY to Authority::class,
            )
    }
}
