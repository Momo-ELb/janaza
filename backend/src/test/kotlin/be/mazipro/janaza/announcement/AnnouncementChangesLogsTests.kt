package be.mazipro.janaza.announcement

import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.SECRET_COMMENT
import be.mazipro.janaza.TEST_NOW
import be.mazipro.janaza.TestIdToken
import be.mazipro.janaza.announcement.lifecycle.WithdrawalToken
import be.mazipro.janaza.insertAccount
import be.mazipro.janaza.insertAnnouncement
import be.mazipro.janaza.insertOrganization
import be.mazipro.janaza.insertPublisher
import be.mazipro.janaza.report.ReportRateLimiter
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
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A night of incident: the root logger goes to TRACE (LOGGING_LEVEL_ROOT=TRACE). Neither a deceased name, a report
 * comment, the token of a withdrawal link nor the internal token reaches a log line, on a correction (200 and 400), the
 * internal routes (a valid and an unknown token, without the internal token), a 409 and the reports on an announcement,
 * through the real servlet container (M2-18 and M2-19 spec, section 11; privacy review of the sprint 3 specs, P2; N16).
 */
@ExtendWith(OutputCaptureExtension::class)
class AnnouncementChangesLogsTests
    @Autowired
    constructor(
        private val jdbc: JdbcTemplate,
        private val jsonMapper: JsonMapper,
        private val environment: Environment,
        private val loggingSystem: LoggingSystem,
        private val rateLimiter: ReportRateLimiter,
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
            jdbc.update("DELETE FROM account WHERE firebase_uid = ?", UID)
        }

        @Test
        fun `M2-18 M2-19 P2 at root TRACE, no name, comment, withdrawal token nor internal token reaches a log`(output: CapturedOutput) {
            rateLimiter.reset()
            val mosque = jdbc.insertOrganization(ORGANIZATION)
            val publisher =
                jdbc.insertPublisher(
                    mosque,
                    accountId = jdbc.insertAccount(UID),
                    testAnnouncementAt = TEST_NOW,
                    trustedAt = TEST_NOW,
                )
            val corrected = jdbc.insertAnnouncement(mosque, publisher, "JournalA00", deceasedDisplay = NAME, token = WITHDRAWAL_TOKEN)
            val withdrawn = jdbc.insertAnnouncement(mosque, publisher, "JournalB00", deceasedDisplay = NAME, token = OTHER_TOKEN)
            jdbc.insertAnnouncement(mosque, publisher, "JournalC00", deceasedDisplay = NAME, token = THIRD_TOKEN)
            loggingSystem.setLogLevel(LoggingSystem.ROOT_LOGGER_NAME, LogLevel.TRACE)

            val statuses =
                listOf(
                    patch(corrected, """{"deceasedName": "Fictif Journal-Secret Autre"}"""),
                    patch(corrected, """{"deceasedName": "Fictif Journal-Secret 1950", "Fictif Journal-Secret": 1}"""),
                    internal(PREVIEW, WITHDRAWAL_TOKEN),
                    internal(PREVIEW, UNKNOWN_TOKEN),
                    internal(WITHDRAWALS, UNKNOWN_TOKEN),
                    internal(WITHDRAWALS, OTHER_TOKEN),
                    internal(PREVIEW, WITHDRAWAL_TOKEN, internalToken = null),
                    patch(withdrawn, """{"deceasedName": "Fictif Journal-Secret"}"""),
                    report("""{"announcementShortId": "JournalA00", "type": "WITHDRAWAL_REQUEST", "comment": "$SECRET_COMMENT $NAME"}"""),
                    report("""{"announcementShortId": "JournalC00", "type": "NAME_WITHOUT_CONSENT"}"""),
                ).map { it.statusCode() }

            assertEquals(listOf(200, 400, 200, 404, 404, 204, 404, 409, 201, 201), statuses)
            // The test means something only if TRACE lines were written meanwhile.
            assertTrue(output.out.lines().any { " TRACE " in it }, "no TRACE line: the root level did not change")
            val secrets =
                listOf(NAME, "Journal-Secret", SECRET_COMMENT, INTERNAL_TOKEN, FIREBASE_TOKEN, UID) +
                    listOf(WITHDRAWAL_TOKEN, OTHER_TOKEN, THIRD_TOKEN, UNKNOWN_TOKEN).flatMap { listOf(it, WithdrawalToken.hash(it)) } +
                    FIREBASE_TOKEN.split('.')
            val leaks = output.toString().lines().filter { line -> secrets.any { it in line } }
            assertEquals(emptyList(), leaks)
        }

        private fun patch(
            id: java.util.UUID,
            body: String,
        ): HttpResponse<String> =
            send(
                HttpRequest
                    .newBuilder(uri("/api/v1/publisher/announcements/$id"))
                    .header("Authorization", "Bearer $FIREBASE_TOKEN")
                    .header("Content-Type", "application/json")
                    .method("PATCH", HttpRequest.BodyPublishers.ofString(body)),
            )

        private fun internal(
            path: String,
            token: String,
            internalToken: String? = INTERNAL_TOKEN,
        ): HttpResponse<String> =
            send(
                HttpRequest
                    .newBuilder(uri(path))
                    .header("Content-Type", "application/json")
                    .apply { internalToken?.let { header(InternalToken.HEADER, it) } }
                    .POST(HttpRequest.BodyPublishers.ofString(jsonMapper.writeValueAsString(mapOf("token" to token)))),
            )

        private fun report(body: String): HttpResponse<String> =
            send(
                HttpRequest
                    .newBuilder(uri("/api/v1/reports"))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body)),
            )

        private fun uri(path: String) = URI("http://localhost:${environment.getRequiredProperty("local.server.port")}$path")

        private fun send(request: HttpRequest.Builder): HttpResponse<String> =
            HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString())

        private companion object {
            const val ORGANIZATION = "Fictif Mosquée des journaux des corrections"
            const val UID = "test-uid-logs-corrections"
            const val PREVIEW = "/api/v1/internal/withdrawals/preview"
            const val WITHDRAWALS = "/api/v1/internal/withdrawals"

            /** A marked name, as in AnnouncementLogsTests. */
            const val NAME = "Fictif Journal-Secret"
            const val WITHDRAWAL_TOKEN = "Fictif0Journal0Jeton00"
            const val OTHER_TOKEN = "Fictif0Journal0Jeton01"
            const val THIRD_TOKEN = "Fictif0Journal0Jeton02"
            const val UNKNOWN_TOKEN = "Fictif0Journal0Jeton99"

            /** The internal token of the tests (build.gradle.kts). */
            const val INTERNAL_TOKEN = "test-only-internal-token-0123456789abcdef"
            val FIREBASE_TOKEN = TestIdToken(uid = UID).signed()
        }
    }
