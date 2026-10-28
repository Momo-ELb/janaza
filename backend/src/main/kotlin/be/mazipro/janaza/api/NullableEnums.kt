package be.mazipro.janaza.api

import io.swagger.v3.oas.models.OpenAPI
import io.swagger.v3.oas.models.media.Schema
import java.util.Collections
import java.util.IdentityHashMap

/**
 * Adds null to the enum of every nullable schema of the document, properties, items and oneOf/anyOf/allOf members
 * included (D2 of StageKamp's M1-10 e2e run). Under JSON Schema 2020-12 (OpenAPI 3.1) an enum also constrains null, so
 * `{"type": ["string", "null"], "enum": ["SENT"]}` would refuse the null the API returns. Runs after
 * [KotlinRequiredPropertiesConverter.removeNullability], so that a property that refuses null keeps an enum without it.
 */
fun allowNullInNullableEnums(openApi: OpenAPI) {
    val seen = Collections.newSetFromMap(IdentityHashMap<Schema<*>, Boolean>())
    openApi.components
        ?.schemas
        ?.values
        ?.forEach { allowNull(it, seen) }
}

private fun allowNull(
    schema: Schema<*>?,
    seen: MutableSet<Schema<*>>,
) {
    if (schema == null || !seen.add(schema)) return
    val nullable = schema.nullable == true || "null" in schema.types.orEmpty()
    val values = schema.enum
    if (nullable && !values.isNullOrEmpty() && null !in values) {
        @Suppress("UNCHECKED_CAST")
        (schema as Schema<Any?>).enum = values + listOf(null)
    }
    schema.properties?.values?.forEach { allowNull(it, seen) }
    allowNull(schema.items, seen)
    allowNull(schema.additionalProperties as? Schema<*>, seen)
    listOfNotNull(schema.oneOf, schema.anyOf, schema.allOf).flatten().forEach { allowNull(it, seen) }
}
