package be.mazipro.janaza.report

import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.insertOrganization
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
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A night of incident: the root logger goes to TRACE (LOGGING_LEVEL_ROOT=TRACE). The comment of a report, which may
 * hold a name, and the short id of an announcement reach no log line, on the path of a recorded report (201) nor on
 * those of a refused one (400), through the real servlet container (M2-14 amendment of 2026-10-29, point 3; privacy
 * review S2 and S7; ADR 0003, point 1; N16).
 */
@ExtendWith(OutputCaptureExtension::class)
class ReportLogsTests
    @Autowired
    constructor(
        private val jdbc: JdbcTemplate,
        private val environment: Environment,
        private val loggingSystem: LoggingSystem,
        private val rateLimiter: ReportRateLimiter,
    ) : PostgisIntegrationTest() {
        private val rootLevel: LogLevel? = loggingSystem.getLoggerConfiguration(LoggingSystem.ROOT_LOGGER_NAME)?.configuredLevel

        @AfterEach
        fun restore() {
            loggingSystem.setLogLevel(LoggingSystem.ROOT_LOGGER_NAME, rootLevel)
            jdbc.update("DELETE FROM report")
            jdbc.update("DELETE FROM organization WHERE name = ?", ORGANIZATION)
        }

        @Test
        fun `M2-14 S2 at root TRACE, neither a comment nor a short id reaches a log, on a recorded or a refused report`(
            output: CapturedOutput,
        ) {
            rateLimiter.reset()
            val organization = jdbc.insertOrganization(ORGANIZATION)
            loggingSystem.setLogLevel(LoggingSystem.ROOT_LOGGER_NAME, LogLevel.TRACE)

            val statuses =
                listOf(
                    """{"organizationId": "$organization", "type": "WRONG_CONTACT", "comment": "$SECRET"}""",
                    """{"organizationId": "$organization", "type": "OTHER", "comment": "$SECRET${"x".repeat(500)}"}""",
                    """{"announcementShortId": "$SHORT_ID", "type": "NAME_WITHOUT_CONSENT", "comment": "$SECRET"}""",
                    """{"organizationId": "$organization", "type": "OTHER", "$SECRET clé": 1}""",
                    """{"organizationId": "$organization", "type": {"$SECRET": "$SECRET"}, "comment": "$SECRET"}""",
                    """{"organizationId": "$organization", "type": "$SECRET", "comment": "$SECRET"}""",
                    """{"organizationId": "$organization", "type": "OTHER", "comment": "$SECRET""",
                ).map { post(it).statusCode() }

            assertEquals(listOf(201, 400, 400, 400, 400, 400, 400), statuses)
            assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM report WHERE comment = ?", Int::class.java, SECRET))
            // The test means something only if TRACE lines were written meanwhile.
            assertTrue(output.out.lines().any { " TRACE " in it }, "no TRACE line: the root level did not change")
            val leaks = output.toString().lines().filter { SECRET in it || SHORT_ID in it }
            assertEquals(emptyList(), leaks)
            assertFalse(SECRET in output.toString())
        }

        @Test
        fun `M4 at root TRACE, a database failure while choosing the bucket is a 500 problem, and no log has its message`(
            output: CapturedOutput,
        ) {
            rateLimiter.reset()
            loggingSystem.setLogLevel(LoggingSystem.ROOT_LOGGER_NAME, LogLevel.TRACE)
            // The table out of reach for one request: the filter's lookup fails, then the service's.
            jdbc.execute("ALTER TABLE announcement RENAME TO announcement_out_of_reach")
            val response =
                try {
                    post("""{"announcementShortId": "$SHORT_ID", "type": "WITHDRAWAL_REQUEST", "comment": "$SECRET"}""")
                } finally {
                    jdbc.execute("ALTER TABLE announcement_out_of_reach RENAME TO announcement")
                }

            assertEquals(500, response.statusCode(), response.body())
            assertEquals("application/problem+json", response.headers().firstValue("Content-Type").orElse(null))
            assertTrue("/problems/internal-error" in response.body(), response.body())
            val logged = output.toString()
            assertTrue(logged.lines().any { "report.classify failed, counted in the other bucket" in it }, logged)
            // Neither the message of the database ("relation ... does not exist"), the statement, the comment nor the short id.
            listOf(
                "does not exist",
                "announcement_out_of_reach",
                "bad SQL grammar",
                SECRET,
                SHORT_ID,
            ).forEach { assertFalse(it in logged, it) }
        }

        private fun post(body: String): HttpResponse<String> {
            val port = environment.getRequiredProperty("local.server.port")
            val request =
                HttpRequest
                    .newBuilder(URI("http://localhost:$port${ReportWebConfiguration.REPORTS_PATH}"))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build()
            return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString())
        }

        private companion object {
            const val SECRET = "Fictif-Commentaire-Secret"
            const val SHORT_ID = "Fictif0Sid"
            const val ORGANIZATION = "Fictif Mosquée des journaux"
        }
    }
