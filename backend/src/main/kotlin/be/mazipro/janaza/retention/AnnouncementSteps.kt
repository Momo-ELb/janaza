package be.mazipro.janaza.retention

import be.mazipro.janaza.announcement.lifecycle.AnnouncementTransitions
import be.mazipro.janaza.announcement.lifecycle.DeadlineOutcome
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.time.Instant
import java.util.UUID

// Steps 1 to 3 of the pass (M2-20 spec, sections 3.1 to 3.3): they find the announcements due, and write them through
// AnnouncementTransitions, the only service that writes to the announcement table (ADR 0003, point 5), which checks again
// that each row is due.

/** Step 1: the end of the names at name_expires_at, with the comments of their reports (S1). */
@Component
class NameEndStep(
    private val jdbc: JdbcClient,
    private val transitions: AnnouncementTransitions,
    batches: RetentionBatches,
) : BatchedStep(batches, BATCH_SIZE) {
    override val name = "names"
    override val order = 10

    override fun due(
        now: Instant,
        excluded: Set<UUID>,
        limit: Int,
    ): List<UUID> =
        jdbc
            .sql(
                """
                SELECT id FROM announcement
                WHERE deceased_display IS NOT NULL AND name_expires_at <= :now AND id <> ALL (CAST(:excluded AS uuid[]))
                ORDER BY name_expires_at, id LIMIT :limit FOR UPDATE SKIP LOCKED
                """,
            ).param("now", utc(now))
            .param("excluded", uuidArray(excluded))
            .param("limit", limit)
            .query { rs, _ -> rs.getObject("id", UUID::class.java) }
            .list()

    override fun process(
        now: Instant,
        ids: List<UUID>,
    ): Map<RetentionCounter, Int> = counts(RetentionCounter.NAMES_ENDED, transitions.endNamesDue(now, ids))
}

/** Step 2: the expiry and the purge at expires_at (C5), with the comments of their reports (S1). */
@Component
class ExpiryStep(
    private val jdbc: JdbcClient,
    private val transitions: AnnouncementTransitions,
    batches: RetentionBatches,
) : BatchedStep(batches, BATCH_SIZE) {
    override val name = "expiry"
    override val order = 20

    override fun due(
        now: Instant,
        excluded: Set<UUID>,
        limit: Int,
    ): List<UUID> =
        jdbc
            .sql(
                """
                SELECT id FROM announcement
                WHERE purged_at IS NULL AND expires_at <= :now AND id <> ALL (CAST(:excluded AS uuid[]))
                ORDER BY expires_at, id LIMIT :limit FOR UPDATE SKIP LOCKED
                """,
            ).param("now", utc(now))
            .param("excluded", uuidArray(excluded))
            .param("limit", limit)
            .query { rs, _ -> rs.getObject("id", UUID::class.java) }
            .list()

    override fun process(
        now: Instant,
        ids: List<UUID>,
    ): Map<RetentionCounter, Int> = counts(RetentionCounter.EXPIRED, transitions.expireDue(now, ids))
}

/**
 * Step 3: the end of the private log, 12 months after the prayer date (C5). Only a purged row is deleted: step 2 runs
 * before. Its reports go in cascade.
 */
@Component
class PrivateLogStep(
    private val jdbc: JdbcClient,
    private val transitions: AnnouncementTransitions,
    batches: RetentionBatches,
) : BatchedStep(batches, BATCH_SIZE) {
    override val name = "privateLog"
    override val order = 30

    override fun due(
        now: Instant,
        excluded: Set<UUID>,
        limit: Int,
    ): List<UUID> =
        jdbc
            .sql(
                """
                SELECT id FROM announcement
                WHERE purged_at IS NOT NULL AND prayer_date <= :lastPrayerDate AND id <> ALL (CAST(:excluded AS uuid[]))
                ORDER BY prayer_date, id LIMIT :limit FOR UPDATE SKIP LOCKED
                """,
            ).param("lastPrayerDate", lastPrivateLogDate(now))
            .param("excluded", uuidArray(excluded))
            .param("limit", limit)
            .query { rs, _ -> rs.getObject("id", UUID::class.java) }
            .list()

    override fun process(
        now: Instant,
        ids: List<UUID>,
    ): Map<RetentionCounter, Int> =
        mapOf(RetentionCounter.PRIVATE_LOG_DELETED to transitions.deletePrivateLogDue(now, lastPrivateLogDate(now), ids).size)
}

private fun counts(
    written: RetentionCounter,
    outcome: DeadlineOutcome,
): Map<RetentionCounter, Int> = mapOf(written to outcome.ids.size, RetentionCounter.REPORT_COMMENTS_PURGED to outcome.reportComments)
