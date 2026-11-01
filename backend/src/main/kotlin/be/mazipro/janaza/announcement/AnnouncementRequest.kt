package be.mazipro.janaza.announcement

import be.mazipro.janaza.api.ParameterError
import be.mazipro.janaza.api.booleanOrNull
import be.mazipro.janaza.api.textOrNull
import be.mazipro.janaza.api.unknownPropertyErrors
import be.mazipro.janaza.api.uuidOrNull
import com.fasterxml.jackson.annotation.JsonAnySetter
import io.swagger.v3.oas.annotations.media.Schema
import tools.jackson.databind.JsonNode
import java.util.UUID

/**
 * Body of POST /api/v1/publisher/announcements and of its test mode (M2-17 spec, section 5.1). Read leniently and checked
 * by announcement.rules, so that every error is reported at once (as ReportRequest, M2-14): every field is read as any
 * JSON value, so that one of the wrong JSON type no longer hides the others (D-S3-2); unknown properties are rejected,
 * never dropped. Anonymous by default (C2).
 */
@Schema(
    description = "An announcement of a funeral prayer, anonymous by default (C2)",
    additionalProperties = Schema.AdditionalPropertiesValue.FALSE,
)
data class AnnouncementRequest(
    @Schema(
        description = "The mosque or the funeral home that publishes: the account must be an active publisher of it",
        implementation = UUID::class,
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val organizationId: JsonNode? = null,
    @Schema(
        description = "The mosque of the prayer, an organization of type MOSQUE of the directory",
        implementation = UUID::class,
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val mosqueId: JsonNode? = null,
    @Schema(
        description = "Date of the prayer in Brussels, YYYY-MM-DD: today or within the next 10 days (Europe/Brussels)",
        implementation = String::class,
        format = "date",
        example = "2026-12-03",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val prayerDate: JsonNode? = null,
    @Schema(
        description = "The prayer after which the janaza is held; JUMUA on a Friday only. No prayer time is computed (N12).",
        implementation = String::class,
        allowableValues = ["FAJR", "DHUHR", "JUMUA", "ASR", "MAGHRIB", "ISHA"],
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val prayer: JsonNode? = null,
    @Schema(
        description = "Optional estimated time in Brussels, HH:MM from 00:00 to 23:59",
        implementation = String::class,
        pattern = "^([01][0-9]|2[0-3]):[0-5][0-9]$",
        example = "13:30",
    )
    val estimatedTime: JsonNode? = null,
    @Schema(
        description = "Chooses the anonymous formula (a brother or a sister of the community), written by each client in its language",
        implementation = String::class,
        allowableValues = ["MALE", "FEMALE"],
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val gender: JsonNode? = null,
    @Schema(implementation = BurialRequest::class, requiredMode = Schema.RequiredMode.REQUIRED)
    val burial: JsonNode? = null,
    @Schema(
        description = "Optional language of the ceremony, an ISO 639-1 code in lower case",
        implementation = String::class,
        pattern = "^[a-z]{2}$",
        example = "ar",
    )
    val ceremonyLanguage: JsonNode? = null,
    @Schema(
        description =
            "The box \"the family agrees that the name is shown\" (C2, R18), false by default: without it, the announcement " +
                "is anonymous and deceasedName is refused",
        implementation = Boolean::class,
    )
    val consentName: JsonNode? = null,
    @Schema(
        description = "Version of the consent box text the publisher saw: required with consentName, refused without it",
        implementation = String::class,
        pattern = "^[0-9]{4}-[0-9]{2}-[0-9]{2}$",
        example = "2026-10-28",
    )
    val consentTextVersion: JsonNode? = null,
    @Schema(
        description =
            "Name of the deceased, only with consentName; never shown in notifications; erased the day after the prayer. " +
                "First and last name only: 2 to 80 letters, spaces, apostrophes, hyphens or periods, starting with a letter; " +
                "no digit. Never a cause of death, an age or a relative's name.",
        implementation = String::class,
        minLength = 2,
        maxLength = 80,
        example = "Fictif Exemple",
    )
    val deceasedName: JsonNode? = null,
) {
    // The properties of the body that the API does not know, collected by Jackson to be rejected.
    @JsonAnySetter
    private val unknownProperties: MutableMap<String, Any?> = linkedMapOf()

    // Functions, not properties: the OpenAPI document and Jackson see the fields of the body only.

    /** The burial, when it is a JSON object; null otherwise. */
    fun burialRequest(): BurialRequest? = burial?.let(BurialRequest::from)

    /** The unknown properties of the body and of its burial. */
    fun propertyErrors(): List<ParameterError> = unknownPropertyErrors(unknownProperties.keys) + burialRequest()?.propertyErrors().orEmpty()

    // The name is the reason this class exists; a free text sent in another field could hold one too (ADR 0003, point 1):
    // a value is shown only when it is a UUID or a boolean.
    override fun toString(): String =
        "AnnouncementRequest(organizationId=${organizationId.uuidOrNull()}, mosqueId=${mosqueId.uuidOrNull()}, " +
            "consentName=${consentName.booleanOrNull()}, burial=${burialRequest()?.kind?.let { known(it, BurialKind.entries) }}, " +
            "deceasedName=${redacted(deceasedName)}, other fields=<redacted>)"
}

@Schema(
    description =
        "Where the deceased is buried: UNKNOWN alone, CEMETERY with the key of a cemetery of the directory, REPATRIATION with " +
            "the country",
    additionalProperties = Schema.AdditionalPropertiesValue.FALSE,
)
data class BurialRequest(
    @Schema(
        implementation = String::class,
        allowableValues = ["UNKNOWN", "CEMETERY", "REPATRIATION"],
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val kind: JsonNode? = null,
    @Schema(
        description = "With CEMETERY only: an existing cemetery of the directory, not withdrawn",
        implementation = String::class,
        example = "cimetiere-fictif-exemple",
    )
    val cemeteryKey: JsonNode? = null,
    @Schema(
        description = "With REPATRIATION only: ISO 3166-1 alpha-2 code of the country",
        implementation = String::class,
        pattern = "^[A-Z]{2}$",
        example = "MA",
    )
    val country: JsonNode? = null,
) {
    @JsonAnySetter
    private val unknownProperties: MutableMap<String, Any?> = linkedMapOf()

    /** The text of the cemetery key, when it is a JSON string. */
    fun cemeteryKeyText(): String? = cemeteryKey.textOrNull()

    /** The text of the country, when it is a JSON string. */
    fun countryText(): String? = country.textOrNull()

    /** The unknown properties of the burial, on `burial.<name>`, or on `burial` when the name may hold a value. */
    fun propertyErrors(): List<ParameterError> =
        unknownPropertyErrors(unknownProperties.keys).map {
            it.copy(parameter = if (it.parameter == "body") "burial" else "burial.${it.parameter}")
        }

    override fun toString(): String = "BurialRequest(kind=${kind?.let { known(it, BurialKind.entries) }}, other fields=<redacted>)"

    companion object {
        private val FIELDS = setOf("kind", "cemeteryKey", "country")

        /** [node] read as a burial, its unknown properties kept to be rejected; null when it is not a JSON object. */
        fun from(node: JsonNode): BurialRequest? =
            node.takeIf { it.isObject }?.let { burial ->
                BurialRequest(burial.get("kind"), burial.get("cemeteryKey"), burial.get("country")).also { request ->
                    burial.propertyNames().filter { it !in FIELDS }.forEach { request.unknownProperties[it] = null }
                }
            }
    }
}

/** A value of a closed field by its name when it is one of [values]; any other value, which may hold a name, never. */
private fun known(
    node: JsonNode,
    values: List<Enum<*>>,
): String = node.takeIf { it.isString }?.asString()?.takeIf { text -> values.any { it.name == text } } ?: "<redacted>"

private fun redacted(value: JsonNode?): String = if (value == null) "null" else "<redacted>"
