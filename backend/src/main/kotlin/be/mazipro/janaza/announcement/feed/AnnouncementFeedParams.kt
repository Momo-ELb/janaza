package be.mazipro.janaza.announcement.feed

import be.mazipro.janaza.announcement.Prayer
import be.mazipro.janaza.announcement.PublicAnnouncementRow
import be.mazipro.janaza.api.InvalidParameterException
import be.mazipro.janaza.directory.GeoCircle
import be.mazipro.janaza.directory.SearchChecks
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Schema
import java.util.UUID

// Query parameters of GET /api/v1/announcements (M2-21 spec, section 3), as sent by the client: exactly one criterion of
// place, checked with the messages of the directory search (M2-13), every invalid parameter reported together.

/** The one criterion of place of a search of the public feed. [search] names it in the cursor. */
sealed interface FeedCriterion {
    val search: String

    /** The mosque of the prayer is in the commune [nisCode]. */
    data class Commune(
        val nisCode: String,
    ) : FeedCriterion {
        override val search: String get() = "c:$nisCode"
    }

    /** The mosque of the prayer is within [circle]; the items carry their distance. */
    data class Position(
        val circle: GeoCircle,
    ) : FeedCriterion {
        // The origin, not the radius: the order does not depend on the radius (M2-13 compares the origin only too).
        override val search: String get() = "p:${circle.lat}@${circle.lon}"
    }

    /** The mosque of the prayer, or the organization that published the announcement, is [organizationId]. */
    data class Organization(
        val organizationId: UUID,
    ) : FeedCriterion {
        override val search: String get() = "o:$organizationId"
    }
}

/** A validated search of the public feed: after [cursor] if any, [limit] items at most. */
data class FeedQuery(
    val criterion: FeedCriterion,
    val cursor: FeedCursor?,
    val limit: Int,
)

/**
 * The rank of [prayer] in the day: its place in the declaration of [Prayer], from 1, as array_position(:prayers, prayer)
 * computes it in SQL ([PRAYER_ORDER]).
 */
fun prayerRank(prayer: Prayer): Int = prayer.ordinal + 1

/** The prayers in the order of a day, as a PostgreSQL text[] literal bound as one parameter. */
val PRAYER_ORDER: String = Prayer.entries.joinToString(",", "{", "}")

/** The cursor after [this] row in a search by [criterion]. */
fun PublicAnnouncementRow.cursor(criterion: FeedCriterion): FeedCursor =
    FeedCursor(criterion.search, prayerDate, prayerRank(prayer), shortId)

data class AnnouncementFeedParams(
    @Parameter(description = "NIS code of the commune of the mosque, e.g. 21004 for Bruxelles. Exactly one criterion of place.")
    val commune: String? = null,
    @Parameter(description = "Latitude of the search origin (WGS 84). Goes with lon. Exactly one criterion of place.")
    val lat: Double? = null,
    @Parameter(description = "Longitude of the search origin (WGS 84). Goes with lat.")
    val lon: Double? = null,
    @Parameter(description = "Search radius around lat/lon, in km: greater than 0, at most 50. Default: 10.")
    val radiusKm: Double? = null,
    @Parameter(
        description =
            "An organization of the directory: the announcements whose mosque, or whose publishing organization, it is. " +
                "Exactly one criterion of place.",
        schema = Schema(type = "string", format = "uuid"),
    )
    val organizationId: String? = null,
    @Parameter(
        description = "Page size, from 1 to 100. Default: 50.",
        schema = Schema(type = "integer", format = "int32", defaultValue = "50", minimum = "1", maximum = "100"),
    )
    val limit: Int = SearchChecks.DEFAULT_LIMIT,
    @Parameter(
        description =
            "Encrypted cursor from the previous page (pagination.nextCursor), of the same search. It no longer works after a " +
                "restart of the API: start again from the first page.",
    )
    val cursor: String? = null,
) {
    /** Validates the parameters, all of them before reporting; [cursors] decrypts the cursor. */
    fun toQuery(cursors: FeedCursors): FeedQuery {
        val checks = SearchChecks()
        val criterion = criterion(checks)
        val limit = checks.limit(limit)
        val after = cursor?.let { decode(it, cursors, checks) }
        if (after != null && criterion != null && after.search != criterion.search) {
            checks.invalid("cursor", "does not match the current search")
        }
        checks.throwIfAny()
        // Every invalid parameter was reported above: a search without a criterion has one at least.
        return FeedQuery(criterion ?: throw IllegalStateException("a valid search has a criterion"), after, limit)
    }

    /** The one criterion of place, or null with its errors added to [checks]: none, several, or an invalid one. */
    private fun criterion(checks: SearchChecks): FeedCriterion? {
        val nisCode = checks.nisCode("commune", commune)
        val origin = checks.origin(lat, lon, radiusKm)
        val organization = organizationId?.takeIf { UUID_FORMAT.matches(it) }?.let(UUID::fromString)
        if (organizationId != null && organization == null) checks.invalid("organizationId", "must be a UUID")
        val given = listOf(commune != null, lat != null || lon != null, organizationId != null).count { it }
        if (given != 1) checks.invalid("location", "exactly one of commune, lat/lon and organizationId is required")
        return when {
            given != 1 -> null
            nisCode != null -> FeedCriterion.Commune(nisCode)
            origin != null -> FeedCriterion.Position(origin)
            organization != null -> FeedCriterion.Organization(organization)
            else -> null
        }
    }

    private fun decode(
        value: String,
        cursors: FeedCursors,
        checks: SearchChecks,
    ): FeedCursor? =
        try {
            cursors.decode(value)
        } catch (exception: InvalidParameterException) {
            checks.invalid(exception.parameter, exception.errors.first().message)
            null
        }
}

private val UUID_FORMAT = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
