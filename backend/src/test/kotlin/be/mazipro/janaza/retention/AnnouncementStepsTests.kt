package be.mazipro.janaza.retention

import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.announcement.rules.Deadlines
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Steps 1 to 3 of the hourly pass (M2-20 spec, sections 3.1 to 3.3 and 10; C5, N5; ADR 0003, points 4 to 7): the end of
 * the name, the expiry with its purge, the end of the private log, at their bounds, daylight saving time changes included.
 * Committed rows, removed after each test; fictitious names only.
 */
class AnnouncementStepsTests
    @Autowired
    constructor(
        private val jdbc: JdbcTemplate,
        private val pass: RetentionPass,
        private val privateLog: PrivateLogStep,
    ) : PostgisIntegrationTest() {
        private val rows = RetentionRows(jdbc)

        @BeforeEach
        @AfterEach
        fun clean() = rows.clean()

        @ParameterizedTest(name = "prayer of {0}: name ends at {1}")
        @CsvSource(
            // The end of the day after the prayer is the night when summer time starts.
            "2027-03-26, 2027-03-27T23:00:00Z",
            // ... and the night before winter time.
            "2027-10-29, 2027-10-30T22:00:00Z",
        )
        fun `C5 N5 ends the name at name_expires_at`(
            prayerDate: LocalDate,
            nameEnd: Instant,
        ) {
            val announcement = rows.announcement(prayerDate, name = DECEASED_NAME)
            val report = rows.announcementReport(announcement)
            assertEquals(nameEnd, Deadlines.nameExpiresAt(prayerDate))

            val before = pass.runPass(nameEnd.minusSeconds(1))

            assertEquals(0, before.counts.getValue(RetentionCounter.NAMES_ENDED))
            assertEquals(DECEASED_NAME, rows.column("announcement", "deceased_display", announcement, String::class.java))
            assertEquals(COMMENT_MARKER, rows.column("report", "comment", report, String::class.java))

            val at = pass.runPass(nameEnd)

            assertEquals(1, at.counts.getValue(RetentionCounter.NAMES_ENDED))
            assertEquals(1, at.counts.getValue(RetentionCounter.REPORT_COMMENTS_PURGED))
            assertEquals(0, at.counts.getValue(RetentionCounter.EXPIRED))
            assertNull(rows.column("announcement", "deceased_display", announcement, String::class.java))
            assertEquals(true, rows.column("announcement", "consent_name", announcement, Boolean::class.javaObjectType))
            assertEquals("PUBLISHED", rows.column("announcement", "status", announcement, String::class.java))
            assertNull(rows.column("announcement", "purged_at", announcement, OffsetDateTime::class.java))
            assertNull(rows.column("report", "comment", report, String::class.java))
            assertEquals(nameEnd, rows.column("report", "purged_at", report, OffsetDateTime::class.java)?.toInstant())
            assertEquals(
                listOf(AuditRow("ANNOUNCEMENT_ANONYMISED", "SYSTEM", "deceased_display", nameEnd, announcement)),
                rows.audit(announcement, report),
            )
        }

        @ParameterizedTest(name = "prayer of {0}: expires at {1}")
        @CsvSource(
            "2027-03-27, 2027-04-02T22:00:00Z",
            // The 7th day after the prayer starts the night when winter time starts.
            "2027-10-24, 2027-10-30T22:00:00Z",
        )
        fun `C5 expires and purges at expires_at, from PUBLISHED and from DRAFT`(
            prayerDate: LocalDate,
            expiry: Instant,
        ) {
            val published = rows.announcement(prayerDate, name = DECEASED_NAME, cemetery = true)
            val draft = rows.announcement(prayerDate, status = "DRAFT")
            val report = rows.announcementReport(published)
            assertEquals(expiry, Deadlines.expiresAt(prayerDate))

            val before = pass.runPass(expiry.minusSeconds(1))

            assertEquals(0, before.counts.getValue(RetentionCounter.EXPIRED))
            assertEquals(1, before.counts.getValue(RetentionCounter.NAMES_ENDED), "the name ended long before")
            listOf(published, draft).forEach { assertNull(rows.column("announcement", "purged_at", it, OffsetDateTime::class.java)) }

            val at = pass.runPass(expiry)

            assertEquals(2, at.counts.getValue(RetentionCounter.EXPIRED))
            listOf(published, draft).forEach { id -> assertPurged(id, expiry) }
            assertEquals("CEMETERY", rows.column("announcement", "burial_kind", published, String::class.java))
            assertEquals("REPATRIATION", rows.column("announcement", "burial_kind", draft, String::class.java))
            assertNull(rows.column("report", "comment", report, String::class.java))
            assertEquals(
                listOf(
                    AuditRow("ANNOUNCEMENT_EXPIRED", "SYSTEM", EXPIRED_FIELDS, expiry, published),
                    AuditRow("ANNOUNCEMENT_EXPIRED", "SYSTEM", EXPIRED_FIELDS, expiry, draft),
                ).sortedBy { it.targetId },
                rows.audit(published, draft).filter { it.action == "ANNOUNCEMENT_EXPIRED" }.sortedBy { it.targetId },
            )

            val later = pass.runPass(expiry.plus(Duration.ofHours(1)))

            assertEquals(0, later.counts.getValue(RetentionCounter.EXPIRED), "idempotent")
            assertEquals(1, rows.audit(published).count { it.action == "ANNOUNCEMENT_EXPIRED" })
        }

        @Test
        fun `C5 a pass an hour late expires the row then, and a missed pass is caught up`() {
            val prayerDate = LocalDate.of(2027, 3, 27)
            val announcement = rows.announcement(prayerDate, name = DECEASED_NAME)
            val late = Deadlines.expiresAt(prayerDate).plus(Duration.ofHours(1))

            val result = pass.runPass(late)

            assertEquals(1, result.counts.getValue(RetentionCounter.EXPIRED))
            assertEquals(1, result.counts.getValue(RetentionCounter.NAMES_ENDED))
            assertPurged(announcement, late)
        }

        @Test
        fun `C5 never touches again a withdrawn announcement, already purged`() {
            val prayerDate = LocalDate.of(2027, 3, 27)
            val withdrawn = rows.purgedAnnouncement(prayerDate, status = "WITHDRAWN")
            val purgedAt = rows.column("announcement", "purged_at", withdrawn, OffsetDateTime::class.java)

            val result = pass.runPass(Deadlines.expiresAt(prayerDate).plus(Duration.ofHours(1)))

            assertEquals(0, result.counts.getValue(RetentionCounter.EXPIRED))
            assertEquals("WITHDRAWN", rows.column("announcement", "status", withdrawn, String::class.java))
            assertEquals(purgedAt, rows.column("announcement", "purged_at", withdrawn, OffsetDateTime::class.java))
            assertEquals(emptyList(), rows.audit(withdrawn))
        }

        @Test
        fun `C5 keeps the private log 12 months after the prayer date, its reports and notifications deleted with it`() {
            val prayerDate = LocalDate.of(2026, 12, 1)
            val expired = rows.purgedAnnouncement(prayerDate)
            val withdrawn = rows.purgedAnnouncement(prayerDate, status = "WITHDRAWN")
            // A report of the prayer day (a report never outlives its announcement): step 4b keeps it 12 months after its
            // creation, past the end of the private log. Notifications of its last minute: step 7 would keep them. Only the
            // cascade deletes them.
            val report = rows.announcementReport(expired, comment = null, createdAt = Instant.parse("2026-12-01T12:00:00Z"))
            val lastMinute = Instant.parse("2027-11-30T22:59:00Z")
            val notifications =
                listOf(
                    rows.notification(withdrawn, lastMinute),
                    rows.notification(withdrawn, lastMinute, organization = rows.mosque),
                )
            // The eve of 2027-12-01 in Brussels, then its first second.
            val eve = Instant.parse("2027-11-30T22:59:59Z")
            val day = Instant.parse("2027-11-30T23:00:00Z")

            assertEquals(0, pass.runPass(eve).counts.getValue(RetentionCounter.PRIVATE_LOG_DELETED))
            assertTrue(rows.exists("announcement", expired))
            assertTrue(rows.exists("report", report), "step 4b keeps a report of the prayer day")
            notifications.forEach { assertTrue(rows.exists("internal_notification", it)) }

            val result = pass.runPass(day)

            assertEquals(2, result.counts.getValue(RetentionCounter.PRIVATE_LOG_DELETED))
            listOf(expired, withdrawn).forEach { assertFalse(rows.exists("announcement", it)) }
            assertFalse(rows.exists("report", report), "its reports go in cascade")
            assertEquals(0, result.counts.getValue(RetentionCounter.REPORTS_DELETED), "not by step 4b")
            notifications.forEach { assertFalse(rows.exists("internal_notification", it), "its notifications go in cascade") }
            assertEquals(0, result.counts.getValue(RetentionCounter.NOTIFICATIONS_DELETED), "not by step 7")
            val deletions = rows.audit(expired, withdrawn).filter { it.action == "ANNOUNCEMENT_DELETED" && it.fields.isEmpty() }
            assertEquals(listOf(expired, withdrawn).sorted(), deletions.map { it.targetId }.sorted())
            assertTrue(deletions.all { it.actorKind == "SYSTEM" && it.occurredAt == day })
        }

        @Test
        fun `C5 never deletes an announcement that is not purged, whatever its prayer date`() {
            val prayerDate = LocalDate.of(2026, 12, 1)
            val live = rows.announcement(prayerDate, name = DECEASED_NAME)

            val result = privateLog.run(Instant.parse("2028-01-01T08:00:00Z"))

            assertEquals(StepResult(emptyMap(), 0), result)
            assertTrue(rows.exists("announcement", live))
        }

        private fun assertPurged(
            id: java.util.UUID,
            at: Instant,
        ) {
            assertEquals("EXPIRED", rows.column("announcement", "status", id, String::class.java))
            assertEquals(at, rows.column("announcement", "purged_at", id, OffsetDateTime::class.java)?.toInstant())
            PURGED_COLUMNS.forEach { column -> assertTrue(rows.isNull("announcement", column, id), column) }
            // What the private log keeps (R21).
            KEPT_COLUMNS.forEach { column -> assertFalse(rows.isNull("announcement", column, id), column) }
        }

        private companion object {
            val PURGED_COLUMNS =
                listOf(
                    "deceased_display",
                    "gender",
                    "withdrawal_token_hash",
                    "burial_cemetery_key",
                    "repatriation_country",
                    "ceremony_language",
                    "estimated_time",
                )
            val KEPT_COLUMNS = listOf("burial_kind", "prayer_date", "prayer", "mosque_id", "organization_id", "short_id", "created_at")
            const val EXPIRED_FIELDS =
                "burial_cemetery_key,ceremony_language,deceased_display,estimated_time,gender,purged_at,repatriation_country,status," +
                    "withdrawal_token_hash"
        }
    }
