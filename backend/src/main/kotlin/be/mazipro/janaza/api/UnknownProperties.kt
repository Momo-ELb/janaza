package be.mazipro.janaza.api

/**
 * A property name worth quoting back (M2-14 amendment of 2026-10-29, point 4): any other name could carry a value written
 * as a key, a name included, and is reported on `body`.
 */
private val PROPERTY_NAME = Regex("^[A-Za-z][A-Za-z0-9_]{0,31}$")

private val UNKNOWN_PROPERTY = ParameterError("body", "unknown property")

/**
 * The errors of the properties of a request body that the API does not know, collected by a `@JsonAnySetter` to be
 * rejected rather than dropped: one per name that looks like a property name, and one on `body` for all the others.
 */
fun unknownPropertyErrors(names: Collection<String>): List<ParameterError> =
    names.map { if (PROPERTY_NAME.matches(it)) ParameterError(it, "unknown property") else UNKNOWN_PROPERTY }.distinct()
