package be.mazipro.janaza.api

import com.fasterxml.jackson.annotation.JsonSetter
import com.fasterxml.jackson.annotation.Nulls
import io.swagger.v3.core.converter.AnnotatedType
import io.swagger.v3.core.converter.ModelConverter
import io.swagger.v3.core.converter.ModelConverterContext
import io.swagger.v3.core.util.Json
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode
import io.swagger.v3.oas.models.OpenAPI
import io.swagger.v3.oas.models.media.Schema
import java.util.concurrent.ConcurrentHashMap
import kotlin.reflect.KParameter
import kotlin.reflect.full.findAnnotation
import kotlin.reflect.full.primaryConstructor
import io.swagger.v3.oas.annotations.media.Schema as SchemaAnnotation

/**
 * Marks as required the properties of a Kotlin class whose constructor parameter is neither nullable nor optional
 * (without a default value): a client must send them, and the API always returns them. springdoc documents a `Type?`
 * as nullable but leaves `required` empty, so a generated client (mobile app, web admin) would otherwise see every field as optional.
 *
 * A `Type? = null` parameter with `@JsonSetter(nulls = Nulls.FAIL)` is an optional property that refuses null (the body
 * of a PATCH). springdoc's Kotlin support marks it nullable after this converter, so [removeNullability] corrects it on
 * the finished document.
 *
 * A `Type? = null` parameter with `@Schema(requiredMode = REQUIRED)` is a required property that the code reads leniently,
 * so that its absence is reported with the other errors of the body (the type of a report, M2-14): it is documented as
 * required and not nullable.
 */
class KotlinRequiredPropertiesConverter : ModelConverter {
    /**
     * Properties that refuse null, by schema name, shared by every instance: swagger's global ModelConverters resolves a
     * schema referenced from an annotation (a request body documented by @Schema(implementation = ...)) with the converter
     * of whichever application context registered first in the JVM, not necessarily this one. The map derives from the
     * classes only, so sharing it is safe.
     */
    private val neverNull = NEVER_NULL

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
        val declaredRequired = parameters.orEmpty().filter { it.findAnnotation<SchemaAnnotation>()?.requiredMode == RequiredMode.REQUIRED }
        if (parameters != null && definition?.properties != null) {
            val required =
                (parameters.filter { !it.isOptional && !it.type.isMarkedNullable } + declaredRequired).mapNotNull { it.name }.toSet()
            definition.required =
                definition.properties.keys
                    .filter { it in required }
                    .ifEmpty { null }
        }
        // Recorded whether or not the definition is resolved yet: a class referenced first from an annotation (a request
        // body documented by @Schema(implementation = ...)) may be resolved before its definition is registered.
        val refusingNull =
            (parameters.orEmpty().filter { it.findAnnotation<JsonSetter>()?.nulls == Nulls.FAIL } + declaredRequired).mapNotNull { it.name }
        if (name != null && refusingNull.isNotEmpty()) neverNull[name] = refusingNull.toSet()
        return schema
    }

    /** Documents the properties that refuse null, and the required ones, as not nullable. */
    fun removeNullability(openApi: OpenAPI) {
        // A required property is never null either: a Kotlin parameter required by type is not nullable, and one declared
        // required is read leniently only to report its absence with the other errors.
        openApi.components?.schemas.orEmpty().forEach { (schema, definition) ->
            val properties = definition.properties.orEmpty()
            val names = definition.required.orEmpty() + neverNull[schema].orEmpty()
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

private val NEVER_NULL = ConcurrentHashMap<String, Set<String>>()
