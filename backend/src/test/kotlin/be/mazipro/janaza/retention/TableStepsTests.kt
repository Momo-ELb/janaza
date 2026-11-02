package be.mazipro.janaza.retention

import be.mazipro.janaza.BRUSSELS
import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.REFERENCE_NAME
import be.mazipro.janaza.TEST_NOW
import be.mazipro.janaza.announcement.rules.Deadlines
import be.mazipro.janaza.insertAccount
import be.mazipro.janaza.insertPublisher
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.simple.JdbcClient
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.Period
import java.time.ZoneOffset
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Steps 4 to 7 of the hourly pass (M2-20 spec, sections 3.4 to 3.7 and 10; S3, N7; ADR 0003, points 7 and 8; privacy review
 * P3): the reports, the reference persons of the publishers and their pseudonymous rows, the audit trail, the internal
 * notifications. Each step runs alone, at the bounds of its deadlines. Committed rows, removed after each test; fictitious
 * names only.
 */
class TableStepsTests
    @Autowired
    constructor(
        private val jdbc: JdbcTemplate,
        private val reportComments: ReportCommentStep,
        private val reportDeletion: ReportDeletionStep,
        private val publisherPurge: PublisherPurgeStep,
        private val publisherDeletion: PublisherDeletionStep,
        private val auditDeletion: AuditDeletionStep,
        private val notificationDeletion: NotificationDeletionStep,
    ) : PostgisIntegrationTest() {
        private val rows = RetentionRows(jdbc)

        @BeforeEach
        @AfterEach
        fun clean() = rows.clean()

        @Test
        fun `S3 purges a directory report's comment at 90 days or 30 days after the decision, an announcement's at its expires_at`() {
            val now = TEST_NOW
            val ninetyDays = Duration.ofDays(90)
            val notYet = rows.directoryReport(now.minus(ninetyDays).plusSeconds(60))
            val due = rows.directoryReport(now.minus(ninetyDays))
            val late = rows.directoryReport(now.minus(ninetyDays).minus(Duration.ofHours(1)))
            val decided29 = rows.directoryReport(now.minus(Duration.ofDays(40)), reviewedAt = brusselsDaysBefore(now, 29))
            val decided30 = rows.directoryReport(now.minus(Duration.ofDays(40)), reviewedAt = brusselsDaysBefore(now, 30))
            val withoutComment = rows.directoryReport(now.minus(Duration.ofDays(91)), comment = null)
            val prayerDate = LocalDate.of(2026, 11, 3)
            val announcementReport = rows.announcementReport(rows.announcement(prayerDate, name = DECEASED_NAME))

            val result = reportComments.run(now)

            assertEquals(StepResult(mapOf(RetentionCounter.REPORT_COMMENTS_PURGED to 4), 0), result)
            listOf(due, late, decided30, withoutComment).forEach { id ->
                assertNull(rows.column("report", "comment", id, String::class.java))
                assertEquals(now, rows.column("report", "purged_at", id, OffsetDateTime::class.java)?.toInstant(), "purged_at set")
            }
            listOf(notYet, decided29, announcementReport).forEach { id ->
                assertEquals(COMMENT_MARKER, rows.column("report", "comment", id, String::class.java))
                assertTrue(rows.isNull("report", "purged_at", id))
            }

            // At the announcement's expires_at, a week later: the announcement's report, and the two not due before.
            val expiry = Deadlines.expiresAt(prayerDate)
            assertEquals(StepResult(mapOf(RetentionCounter.REPORT_COMMENTS_PURGED to 3), 0), reportComments.run(expiry))
            listOf(notYet, decided29, announcementReport).forEach { assertNull(rows.column("report", "comment", it, String::class.java)) }
            assertEquals(emptyList(), rows.audit(due, decided30, announcementReport), "the job does not audit the reports")
        }

        @Test
        fun `ADR 0003 deletes a report row 12 months after its creation, not the day before`() {
            val now = TEST_NOW
            val twelveMonths = now.atZone(BRUSSELS).minusMonths(12)
            val kept = rows.directoryReport(twelveMonths.plusDays(1).toInstant())
            val deleted = rows.directoryReport(twelveMonths.toInstant())

            val result = reportDeletion.run(now)

            assertEquals(StepResult(mapOf(RetentionCounter.REPORTS_DELETED to 1), 0), result)
            assertTrue(rows.exists("report", kept))
            assertFalse(rows.exists("report", deleted))
        }

        @Test
        fun `ADR 0003 deletes a report row with the notifications that cite it, the others and its announcement kept`() {
            val now = TEST_NOW
            val announcement = rows.purgedAnnouncement(LocalDate.of(2025, 10, 1))
            val report = rows.announcementReport(announcement, comment = null)
            val createdAt = rows.column("report", "created_at", report, OffsetDateTime::class.java)!!.toInstant()
            val cited = rows.notification(announcement, createdAt, report = report)
            val citedForMosque = rows.notification(announcement, createdAt, report = report, organization = rows.mosque)
            val withdrawal = rows.notification(announcement, createdAt.plusSeconds(60), organization = rows.mosque)

            val result = reportDeletion.run(now)

            // V11: internal_notification.report_id is ON DELETE CASCADE, so that the delete is never refused (no row skipped).
            assertEquals(StepResult(mapOf(RetentionCounter.REPORTS_DELETED to 1), 0), result)
            assertFalse(rows.exists("report", report))
            listOf(cited, citedForMosque).forEach { assertFalse(rows.exists("internal_notification", it), "goes with its report") }
            assertTrue(rows.exists("internal_notification", withdrawal))
            assertTrue(rows.exists("announcement", announcement))
        }

        @Test
        fun `N7 purges the reference person at the end of the verification, the deleted account, the revocation and the unused code`() {
            val now = TEST_NOW
            val mosque = rows.mosque
            val expired =
                jdbc.insertPublisher(
                    mosque,
                    accountId = jdbc.insertAccount("test-uid-retention-expired"),
                    verifiedAt = now.minus(Duration.ofDays(366)),
                    expiresAt = now,
                )
            val active = jdbc.insertPublisher(mosque, accountId = jdbc.insertAccount("test-uid-retention-active"))
            val deletedAccount = jdbc.insertAccount("test-uid-retention-deleted")
            val orphan = jdbc.insertPublisher(mosque, accountId = deletedAccount)
            jdbc.update("DELETE FROM account WHERE id = ?", deletedAccount)
            val revoked =
                jdbc.insertPublisher(
                    mosque,
                    accountId = jdbc.insertAccount("test-uid-retention-revoked"),
                    revokedAt = now.minus(Duration.ofHours(1)),
                )
            val unused29 = jdbc.insertPublisher(mosque, code = "FICTIFCODE29", invitationExpiresAt = brusselsDaysBefore(now, 29))
            val unused30 = jdbc.insertPublisher(mosque, code = "FICTIFCODE30", invitationExpiresAt = brusselsDaysBefore(now, 30))
            val waiting = jdbc.insertPublisher(mosque, code = "FICTIFCODEOK", invitationExpiresAt = now.plus(Duration.ofDays(2)))

            val result = publisherPurge.run(now)

            val purged = listOf(expired, orphan, revoked, unused30)
            assertEquals(StepResult(mapOf(RetentionCounter.PUBLISHERS_PURGED to purged.size), 0), result)
            purged.forEach { id ->
                PURGED_PUBLISHER_COLUMNS.forEach { column -> assertTrue(rows.isNull("publisher", column, id), "$column of a purged row") }
                assertEquals(now, rows.column("publisher", "purged_at", id, OffsetDateTime::class.java)?.toInstant())
            }
            listOf(active, unused29, waiting).forEach { id ->
                assertEquals(REFERENCE_NAME, rows.column("publisher", "reference_name", id, String::class.java))
                assertTrue(rows.isNull("publisher", "purged_at", id))
            }
            assertEquals(
                purged.map { AuditRow("PUBLISHER_PURGED", "SYSTEM", PURGED_PUBLISHER_FIELDS, now, it) }.sortedBy { it.targetId },
                rows.audit(*purged.toTypedArray()).sortedBy { it.targetId },
            )
        }

        @Test
        fun `P3 deletes a purged publisher row 12 months after its purge, its announcements kept without it`() {
            val purgedAt = TEST_NOW
            val publisher = jdbc.insertPublisher(rows.mosque, purgedAt = purgedAt)
            val live = rows.announcement(LocalDate.of(2026, 11, 3), publisher = publisher)
            val withdrawn = rows.purgedAnnouncement(LocalDate.of(2026, 11, 3), status = "WITHDRAWN", publisher = publisher)
            // internal_notification cites the organization, never the publisher (V11): it does not hold the delete back.
            val notification = rows.notification(withdrawn, purgedAt, organization = rows.mosque)
            val twelveMonths = purgedAt.atZone(BRUSSELS).plusMonths(12)

            assertEquals(StepResult(emptyMap(), 0), publisherDeletion.run(twelveMonths.minusDays(1).toInstant()))
            assertTrue(rows.exists("publisher", publisher))

            val result = publisherDeletion.run(twelveMonths.toInstant())

            assertEquals(StepResult(mapOf(RetentionCounter.PUBLISHERS_DELETED to 1), 0), result)
            assertFalse(rows.exists("publisher", publisher))
            listOf(live, withdrawn).forEach { id ->
                assertTrue(rows.exists("announcement", id))
                assertTrue(rows.isNull("announcement", "publisher_id", id))
            }
            assertTrue(rows.exists("internal_notification", notification))
            assertEquals(
                listOf(AuditRow("PUBLISHER_DELETED", "SYSTEM", "", twelveMonths.toInstant(), publisher)),
                rows.audit(publisher),
            )
        }

        @Test
        fun `ADR 0003 deletes the audit rows older than 12 months by both clocks, and never fails on a driven clock`() {
            val databaseNow = jdbc.queryForObject("SELECT now()", OffsetDateTime::class.java)!!.toInstant()
            // Whatever an earlier test left that is already deletable.
            auditDeletion.run(databaseNow)
            val old = auditRow(databaseNow.atZone(BRUSSELS).minusMonths(13).toInstant())
            val recent = auditRow(databaseNow.minus(Duration.ofDays(1)))

            assertEquals(StepResult(emptyMap(), 0), auditDeletion.run(databaseNow.atZone(BRUSSELS).minusMonths(2).toInstant()))
            assertTrue(rows.audit(old).isNotEmpty(), "not yet 12 months old by the injected clock")

            val result = auditDeletion.run(databaseNow.atZone(BRUSSELS).plus(Period.ofYears(2)).toInstant())

            assertEquals(StepResult(mapOf(RetentionCounter.AUDIT_DELETED to 1), 0), result)
            assertEquals(emptyList(), rows.audit(old))
            assertEquals(1, rows.audit(recent).size, "kept: younger than 12 months by the database's clock")
        }

        @Test
        fun `M2-20 deletes an internal notification 90 days after its creation in Brussels, not a minute before, without audit`() {
            val now = TEST_NOW
            val announcement = rows.purgedAnnouncement(LocalDate.of(2026, 7, 1), status = "WITHDRAWN")
            // 90 days in Brussels: across the end of summer time, an hour more than 90 times 24 hours.
            val cutoff = brusselsDaysBefore(now, 90)
            val notYet = rows.notification(announcement, cutoff.plusSeconds(60))
            val due = rows.notification(announcement, cutoff)
            val late = rows.notification(announcement, cutoff.minus(Duration.ofHours(1)), organization = rows.mosque)

            val result = notificationDeletion.run(now)

            assertEquals(StepResult(mapOf(RetentionCounter.NOTIFICATIONS_DELETED to 2), 0), result)
            assertEquals(1_000, notificationDeletion.batchSize)
            assertTrue(rows.exists("internal_notification", notYet))
            listOf(due, late).forEach { assertFalse(rows.exists("internal_notification", it)) }
            assertTrue(rows.exists("announcement", announcement), "the announcement is not touched")
            assertEquals(emptyList(), rows.audit(announcement, due, late), "the job does not audit the notifications")

            // A minute later, the last one; then nothing more.
            assertEquals(StepResult(mapOf(RetentionCounter.NOTIFICATIONS_DELETED to 1), 0), notificationDeletion.run(now.plusSeconds(60)))
            assertFalse(rows.exists("internal_notification", notYet))
            assertEquals(StepResult(emptyMap(), 0), notificationDeletion.run(now.plusSeconds(60)))
        }

        private fun auditRow(occurredAt: Instant): UUID {
            val target = UUID.randomUUID()
            JdbcClient
                .create(jdbc)
                .sql(
                    """
                    INSERT INTO audit_log (occurred_at, actor_kind, action, target_kind, target_id)
                    VALUES (:occurredAt, 'SYSTEM', 'ANNOUNCEMENT_EXPIRED', 'ANNOUNCEMENT', :target)
                    """,
                ).param("occurredAt", occurredAt.atOffset(ZoneOffset.UTC))
                .param("target", target)
                .update()
            return target
        }

        private fun brusselsDaysBefore(
            now: Instant,
            days: Long,
        ): Instant = now.atZone(BRUSSELS).minusDays(days).toInstant()

        private companion object {
            val PURGED_PUBLISHER_COLUMNS = listOf("reference_name", "reference_phone", "invitation_code_hash", "invitation_expires_at")
            const val PURGED_PUBLISHER_FIELDS = "invitation_code_hash,invitation_expires_at,purged_at,reference_name,reference_phone"
        }
    }
