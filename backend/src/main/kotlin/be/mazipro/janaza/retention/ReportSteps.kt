package be.mazipro.janaza.retention

import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.time.Instant

// Step 4 of the pass (M2-20 spec, section 3.4; S3): the reports. The comment, their only personal data, is purged at the
// report's expires_at (an announcement's expires_at, or 90 days after the creation for a directory entry), or 30 days after
// the team's decision on a directory entry, whichever comes first (founder's decision of 2026-10-29). The pseudonymous row
// is deleted 12 months after its creation (ADR 0003, point 7). purged_at is also set on a report without comment: it says
// that the deadline is handled.

private const val DECIDED_REPORT_DAYS = 30L

/** Step 4a: the comments of the reports. */
@Component
class ReportCommentStep(
    jdbc: JdbcClient,
    batches: RetentionBatches,
) : TableStep(jdbc, batches, BATCH_SIZE) {
    override val name = "reportComments"
    override val order = 40
    override val table = "report"
    override val condition =
        "purged_at IS NULL AND (expires_at <= :now OR (announcement_id IS NULL AND reviewed_at <= :decidedBefore))"
    override val write = "UPDATE report SET comment = NULL, purged_at = :now"
    override val counter = RetentionCounter.REPORT_COMMENTS_PURGED

    override fun parameters(now: Instant): Map<String, Any> =
        mapOf("now" to utc(now), "decidedBefore" to utc(daysBefore(now, DECIDED_REPORT_DAYS)))
}

/** Step 4b: the report rows, 12 months after their creation. */
@Component
class ReportDeletionStep(
    jdbc: JdbcClient,
    batches: RetentionBatches,
) : TableStep(jdbc, batches, BATCH_SIZE) {
    override val name = "reports"
    override val order = 41
    override val table = "report"
    override val condition = "created_at <= :createdBefore"
    override val write = "DELETE FROM report"
    override val counter = RetentionCounter.REPORTS_DELETED

    override fun parameters(now: Instant): Map<String, Any> = mapOf("createdBefore" to utc(twelveMonthsBefore(now)))
}
