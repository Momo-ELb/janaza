package be.mazipro.janaza.announcement

import be.mazipro.janaza.announcement.lifecycle.RECORD_SELECT
import be.mazipro.janaza.announcement.lifecycle.announcementRecord
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

/** The filters of the team's list of announcements (M2-21 spec, section 6): never a name. */
data class AdminAnnouncementFilter(
    val reviewed: Boolean?,
    val status: AnnouncementStatus?,
    val shortId: String?,
    val mosqueId: UUID?,
    val prayerDate: LocalDate?,
) {
    override fun toString(): String =
        "AdminAnnouncementFilter(reviewed=$reviewed, status=$status, shortId=${if (shortId == null) "null" else "<redacted>"}, " +
            "mosqueId=$mosqueId, prayerDate=$prayerDate)"
}

/**
 * The reads of the announcement table for the page, the private log and the moderation (M2-21 spec, sections 4 to 6), with
 * the columns of [RECORD_SELECT]; the writes go through AnnouncementTransitions only. Every value is a bound parameter: an
 * absent filter is a NULL that the statement skips, so that one statement serves every combination.
 */
@Repository
class AnnouncementReadRepository(
    private val jdbc: JdbcClient,
) {
    /** The announcement of [shortId], whatever its status: the page decides what it shows (AnnouncementViews.page). */
    fun byShortId(shortId: String): AnnouncementRecord? =
        jdbc
            .sql("$RECORD_SELECT WHERE a.short_id = :shortId")
            .param("shortId", shortId)
            .query { rs, _ -> announcementRecord(rs) }
            .optional()
            .orElse(null)

    /**
     * A page of the private log of [organizations] (C5; M2-21 spec, section 5): their announcements chosen by
     * announcement.organization_id, never by mosque_id (P6), whatever their status, purged rows included; of [status] only
     * if given. By prayer date, then id, both descending, after ([afterDate], [afterId]) if given.
     */
    fun privateLog(
        organizations: Collection<UUID>,
        status: AnnouncementStatus?,
        afterDate: LocalDate?,
        afterId: UUID?,
        limit: Int,
    ): List<AnnouncementRecord> =
        jdbc
            .sql(
                """
                $RECORD_SELECT
                WHERE a.organization_id = ANY (CAST(:organizations AS uuid[]))
                  AND (CAST(:status AS text) IS NULL OR a.status = CAST(:status AS text))
                  AND (CAST(:afterDate AS date) IS NULL OR (a.prayer_date, a.id) < (CAST(:afterDate AS date), CAST(:afterId AS uuid)))
                ORDER BY a.prayer_date DESC, a.id DESC
                LIMIT :limit
                """,
            ).param("organizations", organizations.joinToString(",", "{", "}"))
            .param("status", status?.name)
            .param("afterDate", afterDate)
            .param("afterId", afterId)
            .param("limit", limit)
            .query { rs, _ -> announcementRecord(rs) }
            .list()

    /**
     * A page of the team's list (E1, F3; M2-21 spec, section 6): `reviewed = false` is the queue of the review after the
     * publication, the published announcements live at [now] without reviewed_at. By created_at, then id, both descending,
     * after ([afterCreatedAt], [afterId]) if given.
     */
    fun moderation(
        filter: AdminAnnouncementFilter,
        now: Instant,
        afterCreatedAt: Instant?,
        afterId: UUID?,
        limit: Int,
    ): List<AnnouncementRecord> =
        jdbc
            .sql(
                """
                $RECORD_SELECT
                WHERE (CAST(:reviewed AS boolean) IS NULL
                       OR (CAST(:reviewed AS boolean) AND a.reviewed_at IS NOT NULL)
                       OR (NOT CAST(:reviewed AS boolean) AND a.reviewed_at IS NULL AND a.status = 'PUBLISHED'
                           AND CAST(:now AS timestamptz) < a.expires_at))
                  AND (CAST(:status AS text) IS NULL OR a.status = CAST(:status AS text))
                  AND (CAST(:shortId AS text) IS NULL OR a.short_id = CAST(:shortId AS text))
                  AND (CAST(:mosqueId AS uuid) IS NULL OR a.mosque_id = CAST(:mosqueId AS uuid))
                  AND (CAST(:prayerDate AS date) IS NULL OR a.prayer_date = CAST(:prayerDate AS date))
                  AND (CAST(:afterCreatedAt AS timestamptz) IS NULL
                       OR (a.created_at, a.id) < (CAST(:afterCreatedAt AS timestamptz), CAST(:afterId AS uuid)))
                ORDER BY a.created_at DESC, a.id DESC
                LIMIT :limit
                """,
            ).param("reviewed", filter.reviewed)
            .param("now", now.atOffset(ZoneOffset.UTC))
            .param("status", filter.status?.name)
            .param("shortId", filter.shortId)
            .param("mosqueId", filter.mosqueId)
            .param("prayerDate", filter.prayerDate)
            .param("afterCreatedAt", afterCreatedAt?.atOffset(ZoneOffset.UTC))
            .param("afterId", afterId)
            .param("limit", limit)
            .query { rs, _ -> announcementRecord(rs) }
            .list()
}
