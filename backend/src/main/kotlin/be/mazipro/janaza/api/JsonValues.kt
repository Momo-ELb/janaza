package be.mazipro.janaza.api

import tools.jackson.databind.JsonNode
import java.util.UUID

// Request bodies read leniently (D4 of the sprint 2 e2e run; D-S3-2 of the sprint 3 e2e run): a property is bound as any
// JSON value, then read by these functions, so that a value of the wrong JSON type is reported with the other errors of
// the body instead of hiding them. None of them ever quotes the value.

private val CANONICAL_UUID = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

/** True when the body holds the property with a value: neither absent nor JSON null. */
fun JsonNode?.isSent(): Boolean = this != null && !isNull

/** The text of a JSON string; null for any other JSON value, or none. */
fun JsonNode?.textOrNull(): String? = this?.takeIf { it.isString }?.asString()

/** The text of a JSON string that matches [pattern] whole; null for any other value. */
fun JsonNode?.textMatching(pattern: Regex): String? = textOrNull()?.takeIf(pattern::matches)

/** A UUID from a JSON string in its canonical form only (UUID.fromString would read "1-1-1-1-1" too); else null. */
fun JsonNode?.uuidOrNull(): UUID? = textOrNull()?.takeIf(CANONICAL_UUID::matches)?.let(UUID::fromString)

/** The value of a JSON boolean; null for any other JSON value, or none. */
fun JsonNode?.booleanOrNull(): Boolean? = this?.takeIf { it.isBoolean }?.asBoolean()

/**
 * The error of a required UUID [node] on [parameter]: "is required" when absent or null, "invalid value" when of another
 * JSON type or format; null when it is a UUID.
 */
fun uuidError(
    parameter: String,
    node: JsonNode?,
): ParameterError? =
    when {
        !node.isSent() -> ParameterError(parameter, "is required")
        node.uuidOrNull() == null -> ParameterError(parameter, "invalid value")
        else -> null
    }
