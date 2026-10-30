package be.mazipro.janaza.api

import com.fasterxml.jackson.annotation.JsonSetter
import com.fasterxml.jackson.annotation.Nulls
import io.swagger.v3.core.converter.AnnotatedType
import io.swagger.v3.core.converter.ModelConverter
import io.swagger.v3.core.converter.ModelConverterContext
import io.swagger.v3.core.converter.ModelConverters
import io.swagger.v3.oas.models.Components
import io.swagger.v3.oas.models.OpenAPI
import io.swagger.v3.oas.models.media.Schema
import org.junit.jupiter.api.Test
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class KotlinRequiredPropertiesConverterTest {
    data class Search(
        val id: UUID,
        val note: String?,
        val limit: Int = 20,
        val tags: List<String> = emptyList(),
        val owner: Owner,
    )

    data class Owner(
        val name: String,
        val website: String? = null,
    )

    data class Patch(
        @JsonSetter(nulls = Nulls.FAIL)
        val name: String? = null,
        val note: String? = null,
    )

    @Test
    fun `documents an optional property that refuses null as not nullable`() {
        val converter = KotlinRequiredPropertiesConverter()
        val converters =
            ModelConverters(true).apply {
                addConverter(converter)
                // Like springdoc's Kotlin support, which marks every Type? as nullable after the converter.
                addConverter(NullableEverything())
            }
        val openApi = OpenAPI().components(Components().schemas(converters.readAll(AnnotatedType(Patch::class.java))))

        converter.removeNullability(openApi)

        val properties =
            openApi.components.schemas
                .getValue("Patch")
                .properties

        assertFalse("null" in properties.getValue("name").types.orEmpty(), "${properties["name"]}")
        assertTrue("null" in properties.getValue("note").types.orEmpty(), "${properties["note"]}")
    }

    data class ObjectPatch(
        @JsonSetter(nulls = Nulls.FAIL)
        val owner: Owner? = null,
    )

    @Test
    fun `documents an optional object property that refuses null as its schema alone`() {
        val converter = KotlinRequiredPropertiesConverter()
        val converters =
            ModelConverters(true).apply {
                addConverter(converter)
                addConverter(NullableEverything())
            }
        val openApi = OpenAPI().components(Components().schemas(converters.readAll(AnnotatedType(ObjectPatch::class.java))))

        converter.removeNullability(openApi)

        val owner =
            openApi.components.schemas
                .getValue("ObjectPatch")
                .properties
                .getValue("owner")
        assertEquals("#/components/schemas/Owner", owner.`$ref`, "$owner")
        assertEquals(null, owner.oneOf, "$owner")
    }

    @Test
    fun `keeps a oneOf whose member is an inline schema, which has no reference to put in its place`() {
        val converter = KotlinRequiredPropertiesConverter()
        val converters = ModelConverters(true).apply { addConverter(converter) }
        val openApi = OpenAPI().components(Components().schemas(converters.readAll(AnnotatedType(Patch::class.java))))
        val inline = Schema<Any>().types(setOf("string")).pattern("^[A-Z]+$")
        openApi.components.schemas
            .getValue("Patch")
            .addProperty("name", Schema<Any>().oneOf(listOf(inline, Schema<Any>().types(setOf("null")))))

        converter.removeNullability(openApi)

        val name =
            openApi.components.schemas
                .getValue("Patch")
                .properties
                .getValue("name")
        assertEquals(null, name.`$ref`, "$name")
        assertEquals(listOf<Schema<*>>(inline), name.oneOf.filterNot { "null" in it.types.orEmpty() }, "not an untyped {}: $name")
    }

    /**
     * Marks every property as nullable, as springdoc's KotlinNullablePropertyCustomizer does for Kotlin's Type?: a
     * property that refers to another schema becomes oneOf [that schema, null].
     */
    private class NullableEverything : ModelConverter {
        override fun resolve(
            type: AnnotatedType,
            context: ModelConverterContext,
            chain: Iterator<ModelConverter>,
        ): Schema<*>? {
            val schema = if (chain.hasNext()) chain.next().resolve(type, context, chain) else null
            val definition = schema?.`$ref`?.let { context.definedModels[it.substringAfterLast('/')] } ?: schema
            definition?.properties?.values?.forEach { property ->
                val ref = property.`$ref`
                if (ref == null) {
                    property.types = property.types.orEmpty() + "null"
                } else {
                    property.`$ref` = null
                    property.oneOf = listOf(Schema<Any>().`$ref`(ref), Schema<Any>().types(setOf("null")))
                }
            }
            return schema
        }
    }

    @Test
    fun `requires the properties that are neither nullable nor optional, in nested classes too`() {
        val converters = ModelConverters(true).apply { addConverter(KotlinRequiredPropertiesConverter()) }

        val schemas = converters.readAll(AnnotatedType(Search::class.java))

        assertEquals(setOf("id", "owner"), schemas.getValue("Search").required.toSet())
        assertEquals(listOf("name"), schemas.getValue("Owner").required)
    }

    data class LenientBody(
        @io.swagger.v3.oas.annotations.media.Schema(requiredMode = io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED)
        val type: String? = null,
        val note: String? = null,
    )

    @Test
    fun `M2-14 documents a property read leniently but declared required as required and not nullable`() {
        val converter = KotlinRequiredPropertiesConverter()
        val converters =
            ModelConverters(true).apply {
                addConverter(converter)
                addConverter(NullableEverything())
            }
        val openApi = OpenAPI().components(Components().schemas(converters.readAll(AnnotatedType(LenientBody::class.java))))

        converter.removeNullability(openApi)

        val schema = openApi.components.schemas.getValue("LenientBody")
        assertEquals(listOf("type"), schema.required)
        assertFalse(
            "null" in
                schema.properties
                    .getValue("type")
                    .types
                    .orEmpty(),
            "${schema.properties["type"]}",
        )
        assertTrue(
            "null" in
                schema.properties
                    .getValue("note")
                    .types
                    .orEmpty(),
            "${schema.properties["note"]}",
        )
    }

    @Test
    fun `describes the problem details and their invalid parameters`() {
        val converters = ModelConverters(true).apply { addConverter(KotlinRequiredPropertiesConverter()) }

        val schemas = converters.readAll(AnnotatedType(Problem::class.java))

        val problem = schemas.getValue("Problem")
        assertEquals(setOf("type", "title", "status"), problem.required.toSet())
        assertEquals(
            "#/components/schemas/ParameterError",
            problem.properties
                .getValue("errors")
                .items.`$ref`,
        )
        assertEquals(setOf("parameter", "message"), schemas.getValue("ParameterError").required.toSet())
    }
}
