package be.mazipro.janaza.api

import com.fasterxml.jackson.annotation.JsonSetter
import com.fasterxml.jackson.annotation.Nulls
import io.swagger.v3.core.converter.AnnotatedType
import io.swagger.v3.core.converter.ModelConverter
import io.swagger.v3.core.converter.ModelConverterContext
import io.swagger.v3.core.util.Json
import io.swagger.v3.oas.models.OpenAPI
import io.swagger.v3.oas.models.media.Schema
import java.util.concurrent.ConcurrentHashMap
import kotlin.reflect.KParameter
import kotlin.reflect.full.findAnnotation
import kotlin.reflect.full.primaryConstructor

/**
 * Marks as required the properties of a Kotlin class whose constructor parameter is neither nullable nor optional
 * (without a default value): a client must send them, and the API always returns them. springdoc documents a `Type?`
 * as nullable but leaves `required` empty, so a generated client (mobile app, web admin) would otherwise see every field as optional.
 *
 * A `Type? = null` parameter with `@JsonSetter(nulls = Nulls.FAIL)` is an optional property that refuses null (the body
 * of a PATCH). springdoc's Kotlin support marks it nullable after this converter, so [removeNullability] corrects it on
 * the finished document.
 */
class KotlinRequiredPropertiesConverter : ModelConverter {
    /** Properties that refuse null, by schema name. */
    private val neverNull = ConcurrentHashMap<String, Set<String>>()

    override fun resolve(
        type: AnnotatedType,
        context: ModelConverterContext,
        chain: Iterator<ModelConverter>,
    ): Schema<*>? {
        val schema = if (chain.hasNext()) chain.next().resolve(type, context, chain) else null
        val parameters = constructorParameters(Json.mapper().constructType(type.type).rawClass)
        // Classes are usually defined once as a component and referenced from their uses.
        val name = schema?.`$ref`?.substringAfterLast('/') ?: schema?.name
        val definition = name?.let { context.definedModels[it] } ?: schema
        if (parameters != null && definition?.properties != null) {
            val required = parameters.filter { !it.isOptional && !it.type.isMarkedNullable }.mapNotNull { it.name }.toSet()
            definition.required =
                definition.properties.keys
                    .filter { it in required }
                    .ifEmpty { null }
            val refusingNull = parameters.filter { it.findAnnotation<JsonSetter>()?.nulls == Nulls.FAIL }.mapNotNull { it.name }
            if (name != null && refusingNull.isNotEmpty()) neverNull[name] = refusingNull.toSet()
        }
        return schema
    }

    /** Documents the properties that refuse null as not nullable. */
    fun removeNullability(openApi: OpenAPI) {
        neverNull.forEach { (schema, names) ->
            val properties =
                openApi.components
                    ?.schemas
                    ?.get(schema)
                    ?.properties
                    .orEmpty()
            names.mapNotNull { properties[it] }.forEach { property ->
                property.nullable = null
                property.types = property.types?.minus("null")
                // A property that refers to a schema is documented as oneOf [that schema, null]: only the reference is left.
                property.oneOf
                    ?.filterNot { "null" in it.types.orEmpty() }
                    ?.singleOrNull()
                    ?.`$ref`
                    ?.let { ref ->
                        property.oneOf = null
                        property.`$ref` = ref
                    }
            }
        }
    }

    /** Null for anything but a Kotlin class with a primary constructor. */
    private fun constructorParameters(type: Class<*>): List<KParameter>? =
        type
            .takeIf { it.isAnnotationPresent(Metadata::class.java) && !it.isEnum }
            ?.kotlin
            ?.primaryConstructor
            ?.parameters
}
