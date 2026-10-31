package be.mazipro.janaza.directory

import be.mazipro.janaza.content.CemeteryStatus
import be.mazipro.janaza.content.Language
import be.mazipro.janaza.content.PlotType
import be.mazipro.janaza.content.Region
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Schema
import java.util.UUID

// Query parameters of GET /api/v1/organizations and GET /api/v1/cemeteries (M2-13 spec, sections 2, 3 and 5), as sent
// by the client: the enumerations are read as text, so that every invalid parameter is reported with the values it may
// take, together with the others.

internal const val LANG = "Language of the texts (note, jurisdiction, documents): FR, NL, AR or TR. Required."
internal const val REGION = "Region: BRUSSELS, FLANDERS or WALLONIA."
internal const val LAT = "Latitude of the search origin (WGS 84). Goes with lon; sorts the results by distance."
internal const val LON = "Longitude of the search origin (WGS 84). Goes with lat."
internal const val RADIUS = "Search radius around lat/lon, in km: greater than 0, at most 50. Default: 10."
internal const val LIMIT = "Page size, from 1 to 100. Default: 50."
internal const val CURSOR = "Opaque cursor from the previous page (pagination.nextCursor), of the same kind of search."

/** A validated search of organizations. Sorted by distance when [origin] is set, otherwise by name. */
data class OrganizationQuery(
    val lang: Language,
    val types: List<OrganizationType>,
    val region: Region?,
    val commune: String?,
    val country: String?,
    val onCall: Boolean,
    val origin: GeoCircle?,
    val cursor: DirectoryCursor?,
    val limit: Int,
)

data class OrganizationSearchParams(
    @Parameter(description = LANG, required = true, schema = Schema(type = "string", allowableValues = ["FR", "NL", "AR", "TR"]))
    val lang: String? = null,
    @Parameter(
        description = "Types of organization; repeat the parameter for several (OR).",
        array =
            ArraySchema(
                schema = Schema(type = "string", allowableValues = ["MOSQUE", "FUNERAL_HOME", "COMMUNE", "INTERCOMMUNALE", "CONSULATE"]),
            ),
    )
    val type: List<String>? = null,
    @Parameter(
        description = "$REGION An organization located in the region, or a funeral home that serves it (B3).",
        schema = Schema(type = "string", allowableValues = ["BRUSSELS", "FLANDERS", "WALLONIA"]),
    )
    val region: String? = null,
    @Parameter(description = "NIS code of the organization's commune, e.g. 21001 for Anderlecht.")
    val commune: String? = null,
    @Parameter(
        description =
            "ISO 3166-1 alpha-2 country in upper case, e.g. MA: the consulate of that country, or a funeral home that " +
                "repatriates there (A5, B3, B4).",
    )
    val country: String? = null,
    @Parameter(
        description = "true: reachable 24/7 only (A5, funeral homes on call). Any other value, false included, is refused.",
        schema = Schema(type = "boolean"),
    )
    val onCall: String? = null,
    @Parameter(description = LAT)
    val lat: Double? = null,
    @Parameter(description = LON)
    val lon: Double? = null,
    @Parameter(description = RADIUS)
    val radiusKm: Double? = null,
    @Parameter(
        description = LIMIT,
        schema = Schema(type = "integer", format = "int32", defaultValue = "50", minimum = "1", maximum = "100"),
    )
    val limit: Int = SearchChecks.DEFAULT_LIMIT,
    @Parameter(description = CURSOR)
    val cursor: String? = null,
) {
    /** Validates the parameters, all of them before reporting. */
    fun toQuery(): OrganizationQuery {
        val checks = SearchChecks()
        val lang = checks.lang(lang)
        val types = checks.enumValues("type", type, OrganizationType.entries)
        val region = checks.enumValue("region", region, Region.entries)
        val commune = checks.nisCode("commune", commune)
        if (country != null && !COUNTRY.matches(country)) checks.invalid("country", "must be an ISO 3166-1 alpha-2 code in upper case")
        val onCall = checks.trueWhenPresent("onCall", onCall)
        val origin = checks.origin(lat, lon, radiusKm)
        val limit = checks.limit(limit)
        val cursor = checks.cursor(cursor, lat, lon, validId = ::isUuid)
        checks.throwIfAny()
        return OrganizationQuery(checkNotNull(lang), types, region, commune, country, onCall, origin, cursor, limit)
    }

    private companion object {
        val COUNTRY = Regex("^[A-Z]{2}$")

        fun isUuid(value: String): Boolean = runCatching { UUID.fromString(value) }.isSuccess
    }
}

/** A validated search of cemeteries. Sorted by distance when [origin] is set, otherwise by name. */
data class CemeteryQuery(
    val lang: Language,
    val statuses: List<CemeteryStatus>,
    val plotTypes: List<PlotType>,
    val region: Region?,
    val commune: String?,
    val residentOf: String?,
    val shroudAllowed: Boolean,
    val origin: GeoCircle?,
    val cursor: DirectoryCursor?,
    val limit: Int,
)

data class CemeterySearchParams(
    @Parameter(description = LANG, required = true, schema = Schema(type = "string", allowableValues = ["FR", "NL", "AR", "TR"]))
    val lang: String? = null,
    @Parameter(
        description =
            "Status of the plot; repeat the parameter for both. Default: EXISTING only. A planned plot is listed only " +
                "when asked for.",
        array = ArraySchema(schema = Schema(type = "string", allowableValues = ["EXISTING", "PLANNED"])),
    )
    val status: List<String>? = null,
    @Parameter(
        description = "Type of plot; repeat the parameter for both (OR).",
        array = ArraySchema(schema = Schema(type = "string", allowableValues = ["MUSLIM", "MULTIFAITH"])),
    )
    val plotType: List<String>? = null,
    @Parameter(
        description =
            "$REGION The region of the cemetery's commune, the place, not the manager's: a cemetery that a Brussels commune " +
                "manages in Flanders is FLANDERS. Sync the directory without this filter (N4).",
        schema = Schema(type = "string", allowableValues = ["BRUSSELS", "FLANDERS", "WALLONIA"]),
    )
    val region: String? = null,
    @Parameter(description = "NIS code of the cemetery's commune.")
    val commune: String? = null,
    @Parameter(
        description =
            "NIS code of the commune of residence of the deceased: leaves out only the cemeteries known to accept the " +
                "residents of other communes only. A condition that is UNKNOWN never hides a cemetery.",
    )
    val residentOf: String? = null,
    @Parameter(
        description =
            "true: leaves out only the cemeteries known to refuse a burial in a shroud. Any other value, false included, is refused.",
        schema = Schema(type = "boolean"),
    )
    val shroudAllowed: String? = null,
    @Parameter(description = "$LAT A planned plot without a position is never in a radius.")
    val lat: Double? = null,
    @Parameter(description = LON)
    val lon: Double? = null,
    @Parameter(description = RADIUS)
    val radiusKm: Double? = null,
    @Parameter(
        description = LIMIT,
        schema = Schema(type = "integer", format = "int32", defaultValue = "50", minimum = "1", maximum = "100"),
    )
    val limit: Int = SearchChecks.DEFAULT_LIMIT,
    @Parameter(description = CURSOR)
    val cursor: String? = null,
) {
    /** Validates the parameters, all of them before reporting. */
    fun toQuery(): CemeteryQuery {
        val checks = SearchChecks()
        val lang = checks.lang(lang)
        val statuses = checks.enumValues("status", status, CemeteryStatus.entries).ifEmpty { listOf(CemeteryStatus.EXISTING) }
        val plotTypes = checks.enumValues("plotType", plotType, PlotType.entries)
        val region = checks.enumValue("region", region, Region.entries)
        val commune = checks.nisCode("commune", commune)
        val residentOf = checks.nisCode("residentOf", residentOf)
        val shroudAllowed = checks.trueWhenPresent("shroudAllowed", shroudAllowed)
        val origin = checks.origin(lat, lon, radiusKm)
        val limit = checks.limit(limit)
        val cursor = checks.cursor(cursor, lat, lon, validId = { KEY.matches(it) })
        checks.throwIfAny()
        return CemeteryQuery(checkNotNull(lang), statuses, plotTypes, region, commune, residentOf, shroudAllowed, origin, cursor, limit)
    }

    companion object {
        /** A cemetery key: the file name of its entry in content/directory/cemeteries/. */
        const val KEY_PATTERN = "^[a-z0-9]+(-[a-z0-9]+)*$"
        const val MAX_KEY_LENGTH = 60
        private val KEY = Regex(KEY_PATTERN)
    }
}
