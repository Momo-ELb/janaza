package be.mazipro.janaza.announcement

import be.mazipro.janaza.api.ParameterError
import be.mazipro.janaza.api.unknownPropertyErrors
import com.fasterxml.jackson.annotation.JsonAnySetter
import io.swagger.v3.oas.annotations.media.Schema
import tools.jackson.databind.JsonNode
import java.util.UUID

/**
 * Body of POST /api/v1/publisher/announcements and of its test mode (M2-17 spec, section 5.1). Read leniently and checked
 * by announcement.rules, so that every error is reported at once (as ReportRequest, M2-14): the fields with a closed set
 * of values are read as any JSON value; unknown properties are rejected, never dropped. Anonymous by default (C2).
 */
@Schema(
    description = "An announcement of a funeral prayer, anonymous by default (C2)",
    additionalProperties = Schema.AdditionalPropertiesValue.FALSE,
)
data class AnnouncementRequest(
    @Schema(
        description = "The mosque or the funeral home that publishes: the account must be an active publisher of it",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val organizationId: UUID? = null,
    @Schema(
        description = "The mosque of the prayer, an organization of type MOSQUE of the directory",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val mosqueId: UUID? = null,
    @Schema(
        description = "Date of the prayer in Brussels, YYYY-MM-DD: today or within the next 10 days (Europe/Brussels)",
        format = "date",
        example = "2026-12-03",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val prayerDate: String? = null,
    @Schema(
        description = "The prayer after which the janaza is held; JUMUA on a Friday only. No prayer time is computed (N12).",
        implementation = String::class,
        allowableValues = ["FAJR", "DHUHR", "JUMUA", "ASR", "MAGHRIB", "ISHA"],
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val prayer: JsonNode? = null,
    @Schema(
        description = "Optional estimated time in Brussels, HH:MM from 00:00 to 23:59",
        pattern = "^([01][0-9]|2[0-3]):[0-5][0-9]$",
        example = "13:30",
    )
    val estimatedTime: String? = null,
    @Schema(
        description = "Chooses the anonymous formula (a brother or a sister of the community), written by each client in its language",
        implementation = String::class,
        allowableValues = ["MALE", "FEMALE"],
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val gender: JsonNode? = null,
    @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    val burial: BurialRequest? = null,
    @Schema(description = "Optional language of the ceremony, an ISO 639-1 code in lower case", pattern = "^[a-z]{2}$", example = "ar")
    val ceremonyLanguage: String? = null,
    @Schema(
        description =
            "The box \"the family agrees that the name is shown\" (C2, R18), false by default: without it, the announcement " +
                "is anonymous and deceasedName is refused",
    )
    val consentName: Boolean? = null,
    @Schema(
        description = "Version of the consent box text the publisher saw: required with consentName, refused without it",
        pattern = "^[0-9]{4}-[0-9]{2}-[0-9]{2}$",
        example = "2026-10-28",
    )
    val consentTextVersion: String? = null,
    @Schema(
        description =
            "Name of the deceased, only with consentName; never shown in notifications; erased the day after the prayer. " +
                "First and last name only: 2 to 80 letters, spaces, apostrophes, hyphens or periods, starting with a letter; " +
                "no digit. Never a cause of death, an age or a relative's name.",
        minLength = 2,
        maxLength = 80,
        example = "Fictif Exemple",
    )
    val deceasedName: String? = null,
) {
    // The properties of the body that the API does not know, collected by Jackson to be rejected.
    @JsonAnySetter
    private val unknownProperties: MutableMap<String, Any?> = linkedMapOf()

    // Functions, not properties: the OpenAPI document and Jackson see the fields of the body only.

    /** The unknown properties of the body and of its burial. */
    fun propertyErrors(): List<ParameterError> = unknownPropertyErrors(unknownProperties.keys) + burial?.propertyErrors().orEmpty()

    // The name is the reason this class exists; a free text sent in another field could hold one too (ADR 0003, point 1).
    override fun toString(): String =
        "AnnouncementRequest(organizationId=$organizationId, mosqueId=$mosqueId, consentName=$consentName, " +
            "burial=${burial?.kind?.let { known(it, BurialKind.entries) }}, deceasedName=${redacted(deceasedName)}, " +
            "other fields=<redacted>)"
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
    @Schema(description = "With CEMETERY only: an existing cemetery of the directory, not withdrawn", example = "cimetiere-fictif-exemple")
    val cemeteryKey: String? = null,
    @Schema(description = "With REPATRIATION only: ISO 3166-1 alpha-2 code of the country", pattern = "^[A-Z]{2}$", example = "MA")
    val country: String? = null,
) {
    @JsonAnySetter
    private val unknownProperties: MutableMap<String, Any?> = linkedMapOf()

    /** The unknown properties of the burial, on `burial.<name>`, or on `burial` when the name may hold a value. */
    fun propertyErrors(): List<ParameterError> =
        unknownPropertyErrors(unknownProperties.keys).map {
            it.copy(parameter = if (it.parameter == "body") "burial" else "burial.${it.parameter}")
        }

    override fun toString(): String = "BurialRequest(kind=${kind?.let { known(it, BurialKind.entries) }}, other fields=<redacted>)"
}

/** A value of a closed field by its name when it is one of [values]; any other value, which may hold a name, never. */
private fun known(
    node: JsonNode,
    values: List<Enum<*>>,
): String = node.takeIf { it.isString }?.asString()?.takeIf { text -> values.any { it.name == text } } ?: "<redacted>"

private fun redacted(value: String?): String = if (value == null) "null" else "<redacted>"
