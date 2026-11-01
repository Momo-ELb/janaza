package be.mazipro.janaza.report

import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.TEST_NOW
import be.mazipro.janaza.announcement.AnnouncementTableTests
import be.mazipro.janaza.api.ApiExceptionHandler
import be.mazipro.janaza.insertOrganization
import be.mazipro.janaza.reference.Refusal
import be.mazipro.janaza.reference.RolledBackSql.Companion.rolledBack
import be.mazipro.janaza.reference.SqlStates
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.postgresql.core.BaseConnection
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.transaction.annotation.Transactional
import java.time.Duration
import javax.sql.DataSource
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The report table (V6) keeps nothing about the sender, and a refused row never reaches a message (ADR 0003, point 1;
 * M2-14 spec, sections 2, 5 and 6).
 */
@ExtendWith(OutputCaptureExtension::class)
class ReportTableTests
    @Autowired
    constructor(
        private val jdbc: JdbcTemplate,
        private val dataSource: DataSource,
        private val repository: ReportRepository,
        private val handler: ApiExceptionHandler,
    ) : PostgisIntegrationTest() {
        @Test
        fun `M2-14 N7 the report table has exactly the columns of V6, no IP address, user agent, account or device`() {
            val columns =
                jdbc.queryForList(
                    "SELECT column_name FROM information_schema.columns WHERE table_name = 'report' ORDER BY ordinal_position",
                    String::class.java,
                )

            assertEquals(
                listOf(
                    "id",
                    "organization_id",
                    "cemetery_key",
                    "announcement_id",
                    "type",
                    "comment",
                    "status",
                    "created_at",
                    "reviewed_at",
                    "expires_at",
                    "purged_at",
                ),
                columns,
            )
        }

        @Test
        fun `M2-14 C6 a report of a name published without consent never stores a comment`() {
            rolledBack(dataSource) {
                // On an announcement that exists (M2-16: report_announcement_id_fkey).
                AnnouncementTableTests.givenAnnouncement(this)
                val row =
                    mapOf(
                        "announcement_id" to AnnouncementTableTests.ANNOUNCEMENT,
                        "type" to "NAME_WITHOUT_CONSENT",
                        "created_at" to "2026-11-02T08:00:00Z",
                        "expires_at" to "2026-11-09T08:00:00Z",
                    )
                insert("report", COLUMNS, row)
                insert("report", COLUMNS, row + ("type" to "WITHDRAWAL_REQUEST") + ("comment" to "Fictif commentaire"))

                assertEquals(
                    Refusal(SqlStates.CHECK, "report_name_without_consent_no_comment"),
                    refusal("report", COLUMNS, row + ("comment" to "Fictif commentaire")),
                )
            }
        }

        @Test
        fun `M2-14 R4 every connection of the pool asks the driver not to copy the refused row into its errors`() {
            dataSource.connection.use { assertFalse(it.unwrap(BaseConnection::class.java).logServerErrorDetail) }
        }

        @Test
        @Transactional
        fun `M2-14 R4 a comment refused by the database reaches neither the exception, the answer nor the log`(output: CapturedOutput) {
            val organization = jdbc.insertOrganization("Fictif Mosquée signalée")
            val comment = SECRET + "x".repeat(501 - SECRET.length)

            val refused =
                assertFailsWith<DataIntegrityViolationException> {
                    repository.insert(
                        ReportTarget.Organization(organization),
                        ReportType.OTHER,
                        comment,
                        TEST_NOW,
                        TEST_NOW.plus(Duration.ofDays(90)),
                    )
                }

            val messages = generateSequence<Throwable>(refused) { it.cause }.mapNotNull { it.message }.toList()
            assertTrue(messages.isNotEmpty())
            messages.forEach { message ->
                assertFalse("Failing row" in message, message)
                assertFalse(SECRET in message, message)
            }
            val problem = handler.handleUnexpected(refused, MockHttpServletRequest("POST", "/api/v1/reports"))
            assertEquals(HttpStatus.INTERNAL_SERVER_ERROR.value(), problem.status)
            assertEquals("/problems/internal-error", problem.type.toString())
            assertEquals("Internal error", problem.title)
            assertEquals("An unexpected error occurred", problem.detail)
            val logged = output.out.lines().single { "Unexpected error on POST" in it }
            assertTrue("org.springframework.dao.DataIntegrityViolationException" in logged, logged)
            assertTrue("SQLState 23514" in logged, logged)
            assertTrue("constraint report_comment_check" in logged, logged)
            assertTrue("at be.mazipro.janaza.report.ReportRepository.insert(ReportRepository.kt:" in logged, logged)
            assertFalse(SECRET in output.toString())
            assertFalse("Failing row" in output.toString())
        }

        private companion object {
            const val SECRET = "Fictif-Commentaire-Secret"

            val COLUMNS =
                mapOf(
                    "announcement_id" to "uuid",
                    "type" to "text",
                    "comment" to "text",
                    "created_at" to "timestamptz",
                    "expires_at" to "timestamptz",
                )
        }
    }
