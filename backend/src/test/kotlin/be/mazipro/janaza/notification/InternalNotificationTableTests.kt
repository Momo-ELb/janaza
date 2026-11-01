package be.mazipro.janaza.notification

import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.TEST_NOW
import be.mazipro.janaza.inSavepoint
import be.mazipro.janaza.insertAccount
import be.mazipro.janaza.insertAnnouncement
import be.mazipro.janaza.insertAnnouncementReport
import be.mazipro.janaza.insertOrganization
import be.mazipro.janaza.insertPublisher
import be.mazipro.janaza.notifications
import be.mazipro.janaza.reference.SqlStates
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.postgresql.util.PSQLException
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import java.sql.Timestamp
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * The internal notifications (V11; M2-19 spec, section 8): identifiers only, never a name nor a comment, by
 * construction; an audience that matches its organization; the report of the kinds that have one; gone with their
 * announcement. Rolled back.
 */
@Transactional
class InternalNotificationTableTests
    @Autowired
    constructor(
        private val jdbc: JdbcTemplate,
        private val notifications: InternalNotifications,
    ) : PostgisIntegrationTest() {
        private lateinit var mosque: UUID
        private lateinit var announcement: UUID
        private lateinit var report: UUID

        @BeforeEach
        fun givenAnAnnouncementAndAReport() {
            mosque = jdbc.insertOrganization("Fictif Mosquée des notifications")
            val publisher =
                jdbc.insertPublisher(
                    mosque,
                    accountId = jdbc.insertAccount(UID),
                    testAnnouncementAt = TEST_NOW,
                    trustedAt = TEST_NOW,
                )
            announcement = jdbc.insertAnnouncement(mosque, publisher, "Notifie000", deceasedDisplay = "Fictif Exemple")
            report = jdbc.insertAnnouncementReport(announcement, TEST_NOW.plusSeconds(86_400))
        }

        @Test
        fun `C6 ADR 0003 the table has exactly the columns of V11, none of free text`() {
            val columns =
                jdbc.queryForList(
                    """
                    SELECT column_name || ' ' || data_type FROM information_schema.columns
                    WHERE table_name = 'internal_notification' ORDER BY ordinal_position
                    """,
                    String::class.java,
                )

            assertEquals(
                listOf(
                    "id uuid",
                    "audience text",
                    "organization_id uuid",
                    "kind text",
                    "announcement_id uuid",
                    "report_id uuid",
                    "created_at timestamp with time zone",
                    "read_at timestamp with time zone",
                ),
                columns,
            )
        }

        @Test
        fun `M2-19 records one row per audience, identifiers only, never the name nor the comment`() {
            notifications.record(
                InternalNotificationKind.NAME_MASKED,
                announcement,
                report,
                listOf(NotificationAudience.Team, NotificationAudience.Organization(mosque)),
                TEST_NOW,
            )
            notifications.record(InternalNotificationKind.ANNOUNCEMENT_WITHDRAWN, announcement, null, emptyList(), TEST_NOW)

            assertEquals(
                listOf("TEAM null NAME_MASKED $report", "ORGANIZATION $mosque NAME_MASKED $report"),
                jdbc.notifications(announcement),
            )
            val rows = jdbc.queryForList("SELECT * FROM internal_notification").toString()
            listOf("Fictif", "Commentaire").forEach { assertEquals(false, it in rows, rows) }
            assertEquals(
                TEST_NOW,
                jdbc.queryForObject("SELECT DISTINCT created_at FROM internal_notification", Timestamp::class.java)?.toInstant(),
            )
        }

        @Test
        fun `M2-19 refuses an audience without its organization, a team row with one, a report on the wrong kind, a read before`() {
            listOf(
                Triple("ORGANIZATION", null, "ANNOUNCEMENT_WITHDRAWN") to "internal_notification_audience",
                Triple("TEAM", mosque, "ANNOUNCEMENT_WITHDRAWN") to "internal_notification_audience",
                Triple("TEAM", null, "NAME_MASKED") to "internal_notification_report",
            ).forEach { (row, constraint) ->
                val refused =
                    assertFailsWith<DataIntegrityViolationException> {
                        jdbc.inSavepoint {
                            jdbc.update(
                                """
                            INSERT INTO internal_notification (audience, organization_id, kind, announcement_id, created_at)
                            VALUES (?, ?, ?, ?, ?)
                            """,
                                row.first,
                                row.second,
                                row.third,
                                announcement,
                                Timestamp.from(TEST_NOW),
                            )
                        }
                    }
                assertEquals(constraint, (refused.mostSpecificCause as PSQLException).serverErrorMessage?.constraint)
                assertEquals(SqlStates.CHECK, (refused.mostSpecificCause as PSQLException).sqlState)
            }
            val readBefore =
                assertFailsWith<DataIntegrityViolationException> {
                    jdbc.inSavepoint {
                        jdbc.update(
                            """
                        INSERT INTO internal_notification (audience, kind, announcement_id, created_at, read_at)
                        VALUES ('TEAM', 'ANNOUNCEMENT_WITHDRAWN', ?, ?, ?)
                        """,
                            announcement,
                            Timestamp.from(TEST_NOW),
                            Timestamp.from(TEST_NOW.minusSeconds(1)),
                        )
                    }
                }
            assertEquals(
                "internal_notification_read_after_creation",
                (readBefore.mostSpecificCause as PSQLException).serverErrorMessage?.constraint,
            )
        }

        @Test
        fun `M2-19 the notifications go with their announcement`() {
            notifications.record(
                InternalNotificationKind.ANNOUNCEMENT_REPORTED,
                announcement,
                report,
                listOf(NotificationAudience.Team),
                TEST_NOW,
            )

            jdbc.update("DELETE FROM announcement WHERE id = ?", announcement)

            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM internal_notification", Int::class.java))
        }

        private companion object {
            const val UID = "test-uid-notifications"
        }
    }
