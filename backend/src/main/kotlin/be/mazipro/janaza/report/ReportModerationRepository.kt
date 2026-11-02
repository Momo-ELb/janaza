package be.mazipro.janaza.report

import be.mazipro.janaza.announcement.AnnouncementStatus
import be.mazipro.janaza.announcement.AnnouncementSummaryRecord
import be.mazipro.janaza.announcement.Prayer
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

/** The position of the last report of a page of the queue: its queue, its creation and its id. */
data class ReportQueueKey(
    val queue: ReportQueue,
    val createdAt: Instant,
    val id: UUID,
)

/** A report locked for the team's decision: its status, and whether it is about an announcement. */
data class LockedReport(
    val status: ReportStatus,
    val onAnnouncement: Boolean,
)

/**
 * The team's access to the report table (F3, S1; M2-21 spec, section 7): the queue, the decision and the erasure of a
 * comment. The anonymous reports themselves are written by [ReportRepository]. Every value is a bound parameter; an absent
 * filter is a NULL that the statement skips.
 */
@Repository
class ReportModerationRepository(
    private val jdbc: JdbcClient,
) {
    /**
     * A page of [limit] reports of [status] and [queue] if given: the reports on an announcement first (the team decides
     * them first, privacy review of the sprint 3 specs, P12), then by created_at and id ascending, after [after] if given.
     * The status says whether a report is decided, never purged_at: the S1 purge of a masking sets it on a pending report.
     */
    fun queue(
        status: ReportStatus?,
        queue: ReportQueue?,
        after: ReportQueueKey?,
        limit: Int,
    ): List<ReportRow> =
        jdbc
            .sql(
                """
                $REPORT_SELECT
                WHERE (CAST(:status AS text) IS NULL OR r.status = CAST(:status AS text))
                  AND (CAST(:queue AS text) IS NULL OR (CAST(:queue AS text) = 'ANNOUNCEMENT') = (r.announcement_id IS NOT NULL))
                  AND (CAST(:afterCreatedAt AS timestamptz) IS NULL
                       OR (r.announcement_id IS NULL, r.created_at, r.id)
                          > (CAST(:afterDirectory AS boolean), CAST(:afterCreatedAt AS timestamptz), CAST(:afterId AS uuid)))
                ORDER BY r.announcement_id IS NULL, r.created_at, r.id
                LIMIT :limit
                """,
            ).param("status", status?.name)
            .param("queue", queue?.name)
            .param("afterDirectory", after?.let { it.queue == ReportQueue.DIRECTORY })
            .param("afterCreatedAt", after?.createdAt?.atOffset(ZoneOffset.UTC))
            .param("afterId", after?.id)
            .param("limit", limit)
            .query { rs, _ -> row(rs) }
            .list()

    /** The report [id], as the queue reads it. */
    fun find(id: UUID): ReportRow? =
        jdbc
            .sql("$REPORT_SELECT WHERE r.id = :id")
            .param("id", id)
            .query { rs, _ -> row(rs) }
            .optional()
            .orElse(null)

    /** The report [id], locked until the transaction ends: two decisions on one report run one after the other. */
    fun lock(id: UUID): LockedReport? =
        jdbc
            .sql("SELECT status, announcement_id IS NOT NULL AS on_announcement FROM report WHERE id = :id FOR UPDATE")
            .param("id", id)
            .query { rs, _ -> LockedReport(ReportStatus.valueOf(rs.getString("status")), rs.getBoolean("on_announcement")) }
            .optional()
            .orElse(null)

    /**
     * Decides the pending report [id] at [now] (M2-21 spec, section 7). On an announcement, the comment is erased in the
     * same statement (S1), and purged_at set unless an earlier purge (a masking, a withdrawal) set it already; on a
     * directory entry, the comment stays until the hourly job purges it (M2-20, section 3.4).
     */
    fun decide(
        id: UUID,
        status: ReportStatus,
        now: Instant,
    ) {
        jdbc
            .sql(
                """
                UPDATE report
                SET status = :status, reviewed_at = :now,
                    comment = CASE WHEN announcement_id IS NULL THEN comment ELSE NULL END,
                    purged_at = CASE WHEN announcement_id IS NULL THEN purged_at ELSE COALESCE(purged_at, :now) END
                WHERE id = :id AND status = 'PENDING'
                """,
            ).param("id", id)
            .param("status", status.name)
            .param("now", now.atOffset(ZoneOffset.UTC))
            .update()
    }

    /**
     * Erases the comment of the report [id] at [now] (the button "erase the comment"; M2-14 spec, section 8); false when
     * its comment was already purged, or the report is unknown.
     */
    fun eraseComment(
        id: UUID,
        now: Instant,
    ): Boolean =
        jdbc
            .sql("UPDATE report SET comment = NULL, purged_at = :now WHERE id = :id AND purged_at IS NULL")
            .param("id", id)
            .param("now", now.atOffset(ZoneOffset.UTC))
            .update() == 1

    /** True when the report [id] exists. */
    fun exists(id: UUID): Boolean =
        jdbc
            .sql("SELECT EXISTS (SELECT 1 FROM report WHERE id = :id)")
            .param("id", id)
            .query { rs, _ -> rs.getBoolean(1) }
            .single()

    private fun row(rs: ResultSet): ReportRow {
        val announcementId = rs.getObject("announcement_id", UUID::class.java)
        return ReportRow(
            id = rs.getObject("id", UUID::class.java),
            type = ReportType.valueOf(rs.getString("type")),
            status = ReportStatus.valueOf(rs.getString("status")),
            comment = rs.getString("comment"),
            organizationId = rs.getObject("organization_id", UUID::class.java),
            cemeteryKey = rs.getString("cemetery_key"),
            announcement =
                announcementId?.let {
                    AnnouncementSummaryRecord(
                        id = it,
                        shortId = rs.getString("short_id"),
                        mosqueId = rs.getObject("mosque_id", UUID::class.java),
                        mosqueName = rs.getString("mosque_name"),
                        prayerDate = rs.getObject("prayer_date", LocalDate::class.java),
                        prayer = Prayer.valueOf(rs.getString("prayer")),
                        status = AnnouncementStatus.valueOf(rs.getString("announcement_status")),
                    )
                },
            createdAt = rs.getObject("created_at", OffsetDateTime::class.java).toInstant(),
            reviewedAt = rs.getObject("reviewed_at", OffsetDateTime::class.java)?.toInstant(),
            expiresAt = rs.getObject("expires_at", OffsetDateTime::class.java).toInstant(),
            purgedAt = rs.getObject("purged_at", OffsetDateTime::class.java)?.toInstant(),
        )
    }
}

/** The columns of a [ReportRow]: the report, and what the queue says of its announcement (never the name). */
private const val REPORT_SELECT = """
    SELECT r.id, r.type, r.status, r.comment, r.organization_id, r.cemetery_key, r.announcement_id, r.created_at,
           r.reviewed_at, r.expires_at, r.purged_at, a.short_id, a.mosque_id, m.name AS mosque_name, a.prayer_date, a.prayer,
           a.status AS announcement_status
    FROM report r
    LEFT JOIN announcement a ON a.id = r.announcement_id
    LEFT JOIN organization m ON m.id = a.mosque_id
"""
