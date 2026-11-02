package be.mazipro.janaza.announcement

import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.SECRET_COMMENT
import be.mazipro.janaza.TEST_NOW
import be.mazipro.janaza.TestIdToken
import be.mazipro.janaza.insertAccount
import be.mazipro.janaza.insertAnnouncement
import be.mazipro.janaza.insertAnnouncementReport
import be.mazipro.janaza.insertOrganization
import be.mazipro.janaza.insertPublisher
import be.mazipro.janaza.security.InternalToken
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.logging.LogLevel
import org.springframework.boot.logging.LoggingSystem
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.core.env.Environment
import org.springframework.jdbc.core.JdbcTemplate
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A night of incident: the root logger goes to TRACE (LOGGING_LEVEL_ROOT=TRACE). Neither a deceased name, a report comment,
 * a short id nor the internal token reaches a log line on a read of the page, of the feed, of the private log, of the
 * team's lists of announcements, reports and notifications, nor on a decision, through the real servlet container (M2-21
 * spec, section 10; N16).
 */
@ExtendWith(OutputCaptureExtension::class)
class AnnouncementReadLogsTests
    @Autowired
    constructor(
        private val jdbc: JdbcTemplate,
        private val environment: Environment,
        private val loggingSystem: LoggingSystem,
    ) : PostgisIntegrationTest() {
        private val rootLevel: LogLevel? = loggingSystem.getLoggerConfiguration(LoggingSystem.ROOT_LOGGER_NAME)?.configuredLevel

        @AfterEach
        fun restore() {
            loggingSystem.setLogLevel(LoggingSystem.ROOT_LOGGER_NAME, rootLevel)
            // The audit rows stay: they hold no value, and the table keeps them 12 months. Reports and notifications go
            // with their announcement.
            val organization = "SELECT id FROM organization WHERE name = ?"
            jdbc.update("DELETE FROM announcement WHERE organization_id IN ($organization)", ORGANIZATION)
            jdbc.update("DELETE FROM publisher WHERE organization_id IN ($organization)", ORGANIZATION)
            jdbc.update("DELETE FROM organization WHERE name = ?", ORGANIZATION)
            jdbc.update("DELETE FROM account WHERE firebase_uid IN (?, ?)", PUBLISHER_UID, ADMIN_UID)
        }

        @Test
        fun `M2-21 N16 at root TRACE, no name, comment, short id nor internal token reaches a log of a read`(output: CapturedOutput) {
            val mosque = jdbc.insertOrganization(ORGANIZATION, commune = "21009")
            val publisher =
                jdbc.insertPublisher(
                    mosque,
                    accountId = jdbc.insertAccount(PUBLISHER_UID),
                    testAnnouncementAt = TEST_NOW,
                    trustedAt = TEST_NOW,
                )
            jdbc.insertAccount(ADMIN_UID, admin = true)
            val announcement = jdbc.insertAnnouncement(mosque, publisher, SHORT_ID, deceasedDisplay = NAME)
            val report = jdbc.insertAnnouncementReport(announcement, Instant.parse("2026-11-09T23:00:00Z"))
            loggingSystem.setLogLevel(LoggingSystem.ROOT_LOGGER_NAME, LogLevel.TRACE)

            val statuses =
                listOf(
                    get("/api/v1/internal/announcements/$SHORT_ID", internal = true),
                    get("/api/v1/internal/announcements/Inconnu001", internal = true),
                    get("/api/v1/announcements?commune=21009"),
                    get("/api/v1/announcements?commune=21009&limit=1&cursor=Fictif"),
                    get("/api/v1/publisher/announcements", PUBLISHER_UID),
                    get("/api/v1/publisher/announcements/$announcement", PUBLISHER_UID),
                    get("/api/v1/admin/announcements?shortId=$SHORT_ID", ADMIN_UID),
                    get("/api/v1/admin/announcements/$announcement", ADMIN_UID),
                    get("/api/v1/admin/reports?status=PENDING", ADMIN_UID),
                    get("/api/v1/admin/notifications", ADMIN_UID),
                    post("/api/v1/admin/reports/$report/decision", """{"status": "ACCEPTED"}"""),
                ).map { it.statusCode() }

            assertEquals(listOf(200, 404, 200, 400, 200, 200, 200, 200, 200, 200, 200), statuses)
            // The test means something only if TRACE lines were written meanwhile.
            assertTrue(output.out.lines().any { " TRACE " in it }, "no TRACE line: the root level did not change")
            val secrets = listOf(NAME, SHORT_ID, SECRET_COMMENT, INTERNAL_TOKEN, PUBLISHER_UID, ADMIN_UID)
            val leaks = output.toString().lines().filter { line -> secrets.any { it in line } }
            assertEquals(emptyList(), leaks)
        }

        private fun get(
            path: String,
            uid: String? = null,
            internal: Boolean = false,
        ): HttpResponse<String> =
            send(
                HttpRequest
                    .newBuilder(uri(path))
                    .apply { uid?.let { header("Authorization", TestIdToken(uid = it).bearer()) } }
                    .apply { if (internal) header(InternalToken.HEADER, INTERNAL_TOKEN) }
                    .GET(),
            )

        private fun post(
            path: String,
            body: String,
        ): HttpResponse<String> =
            send(
                HttpRequest
                    .newBuilder(uri(path))
                    .header("Authorization", TestIdToken(uid = ADMIN_UID).bearer())
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body)),
            )

        private fun uri(path: String) = URI("http://localhost:${environment.getRequiredProperty("local.server.port")}$path")

        private fun send(request: HttpRequest.Builder): HttpResponse<String> =
            HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString())

        private companion object {
            const val ORGANIZATION = "Fictif Mosquée des journaux de lecture"
            const val PUBLISHER_UID = "test-uid-read-logs-publisher"
            const val ADMIN_UID = "test-uid-read-logs-admin"
            const val SHORT_ID = "LectureJ01"
            const val NAME = "Fictif Lecture-Secrete"

            /** The internal token of the tests (build.gradle.kts). */
            const val INTERNAL_TOKEN = "test-only-internal-token-0123456789abcdef"
        }
    }
