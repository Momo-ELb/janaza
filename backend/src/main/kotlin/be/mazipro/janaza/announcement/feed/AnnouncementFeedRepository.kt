package be.mazipro.janaza.announcement.feed

import be.mazipro.janaza.announcement.AnnouncementStatus
import be.mazipro.janaza.announcement.Gender
import be.mazipro.janaza.announcement.Prayer
import be.mazipro.janaza.announcement.PublicAnnouncementRow
import be.mazipro.janaza.announcement.PublicMosqueRecord
import be.mazipro.janaza.content.Location
import be.mazipro.janaza.directory.CommuneRef
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

/**
 * The public feed in SQL (C3; M2-21 spec, section 3): published and live announcements whose prayer is today or later in
 * Brussels, on every page whatever the cursor, by prayer date, rank of the prayer in the day, then short id, drawn at
 * random: never the id, a UUID v7 whose order is the order of creation (privacy review of M2-23, M2). The short ids compare
 * byte by byte (COLLATE "C"), whatever the locale of the database. Only the columns of the formula are read, and the short
 * id for the encrypted cursor: never the name, the publisher nor a time of creation or publication (P1). Every value is a
 * bound parameter; the criterion of place picks one of three fixed conditions.
 */
@Repository
class AnnouncementFeedRepository(
    private val jdbc: JdbcClient,
) {
    /** Up to `limit + 1` rows after the cursor of [query], at [now] (whose date in Brussels is [today]). */
    fun search(
        query: FeedQuery,
        now: Instant,
        today: LocalDate,
    ): List<PublicAnnouncementRow> {
        val params =
            mutableMapOf<String, Any>(
                "now" to now.atOffset(ZoneOffset.UTC),
                "today" to today,
                "prayers" to PRAYER_ORDER,
                "limit" to query.limit + 1,
            )
        val (condition, distance) =
            when (val criterion = query.criterion) {
                is FeedCriterion.Commune -> {
                    params["commune"] = criterion.nisCode
                    "m.commune_nis = :commune" to NO_DISTANCE
                }

                is FeedCriterion.Position -> {
                    params["lat"] = criterion.circle.lat
                    params["lon"] = criterion.circle.lon
                    params["radius"] = criterion.circle.radiusMeters
                    "ST_DWithin(m.location, $ORIGIN, :radius)" to "ST_Distance(m.location, $ORIGIN)"
                }

                is FeedCriterion.Organization -> {
                    params["organizationId"] = criterion.organizationId
                    "(a.mosque_id = :organizationId OR a.organization_id = :organizationId)" to NO_DISTANCE
                }
            }
        val keyset =
            query.cursor?.let {
                params["cursorDate"] = it.prayerDate
                params["cursorRank"] = it.prayerRank
                params["cursorShortId"] = it.shortId
                "(a.prayer_date, $PRAYER_RANK, $SHORT_ID_ORDER) > (:cursorDate, :cursorRank, CAST(:cursorShortId AS text) COLLATE \"C\")"
            } ?: "true"
        val sql =
            """
            SELECT a.short_id, a.status, a.prayer_date, a.prayer, a.estimated_time, a.gender, a.expires_at,
                   m.id AS mosque_id, m.name AS mosque_name, m.address AS mosque_address, m.commune_nis,
                   cm.name_fr AS commune_name_fr, cm.name_nl AS commune_name_nl,
                   ST_Y(m.location::geometry) AS lat, ST_X(m.location::geometry) AS lon, $distance AS distance_m
            FROM announcement a
            JOIN organization m ON m.id = a.mosque_id
            LEFT JOIN commune cm ON cm.nis_code = m.commune_nis
            WHERE a.status = 'PUBLISHED' AND :now < a.expires_at AND a.prayer_date >= :today AND $condition AND $keyset
            ORDER BY a.prayer_date, $PRAYER_RANK, $SHORT_ID_ORDER
            LIMIT :limit
            """
        return jdbc
            .sql(sql)
            .params(params)
            .query { rs, _ -> row(rs) }
            .list()
    }

    private fun row(rs: ResultSet): PublicAnnouncementRow =
        PublicAnnouncementRow(
            shortId = rs.getString("short_id"),
            status = AnnouncementStatus.valueOf(rs.getString("status")),
            mosque =
                PublicMosqueRecord(
                    id = rs.getObject("mosque_id", UUID::class.java),
                    name = rs.getString("mosque_name"),
                    address = rs.getString("mosque_address"),
                    commune =
                        rs.getString("commune_nis")?.let {
                            CommuneRef(it, rs.getString("commune_name_fr"), rs.getString("commune_name_nl"))
                        },
                    location = Location(rs.getDouble("lat"), rs.getDouble("lon")),
                ),
            prayerDate = rs.getObject("prayer_date", LocalDate::class.java),
            prayer = Prayer.valueOf(rs.getString("prayer")),
            estimatedTime = rs.getObject("estimated_time", LocalTime::class.java),
            gender = rs.getString("gender")?.let(Gender::valueOf),
            expiresAt = rs.getObject("expires_at", OffsetDateTime::class.java).toInstant(),
            distanceMeters = rs.getObject("distance_m") as Double?,
        )
}

/** The rank of the prayer in the day, from 1 ([prayerRank]). */
private const val PRAYER_RANK = "array_position(CAST(:prayers AS text[]), a.prayer)"

/** The short id as the tie-breaker of the feed: byte order, the same whatever the locale of the database. */
private const val SHORT_ID_ORDER = "a.short_id COLLATE \"C\""

/** The origin of a search by position, as a geography point; the parameters :lat and :lon. */
private const val ORIGIN = "CAST(ST_SetSRID(ST_MakePoint(:lon, :lat), 4326) AS geography)"

private const val NO_DISTANCE = "CAST(NULL AS double precision)"
