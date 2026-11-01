package be.mazipro.janaza.announcement

import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.TEST_NOW
import be.mazipro.janaza.TestIdToken
import be.mazipro.janaza.announcement.lifecycle.WithdrawalToken
import be.mazipro.janaza.announcement.rules.ConsentText
import be.mazipro.janaza.insertAccount
import be.mazipro.janaza.insertOrganization
import be.mazipro.janaza.insertPublisher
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
 * A night of incident: the root logger goes to TRACE (LOGGING_LEVEL_ROOT=TRACE). Neither a deceased name nor the
 * withdrawal token reaches a log line, on a publication (its 201 with withdrawalUrl included), a test announcement, a 400
 * or a rule of the database, through the real servlet container (M2-17 spec, section 9; privacy review of the sprint 3
 * specs, P2; ADR 0003, point 1; N16).
 */
@ExtendWith(OutputCaptureExtension::class)
class AnnouncementLogsTests
    @Autowired
    constructor(
        private val jdbc: JdbcTemplate,
        private val jsonMapper: JsonMapper,
        private val environment: Environment,
        private val loggingSystem: LoggingSystem,
    ) : PostgisIntegrationTest() {
        private val rootLevel: LogLevel? = loggingSystem.getLoggerConfiguration(LoggingSystem.ROOT_LOGGER_NAME)?.configuredLevel

        @AfterEach
        fun restore() {
            loggingSystem.setLogLevel(LoggingSystem.ROOT_LOGGER_NAME, rootLevel)
            // The audit rows stay: they hold no value, and the table keeps them 12 months.
            val organization = "SELECT id FROM organization WHERE name = ?"
            jdbc.update("DELETE FROM announcement WHERE organization_id IN ($organization)", ORGANIZATION)
            jdbc.update("DELETE FROM publisher WHERE organization_id IN ($organization)", ORGANIZATION)
            jdbc.update("DELETE FROM organization WHERE name = ?", ORGANIZATION)
            jdbc.update("DELETE FROM account WHERE firebase_uid = ?", UID)
        }

        @Test
        fun `M2-17 P2 at root TRACE, no deceased name nor withdrawal token reaches a log, on any answer`(output: CapturedOutput) {
            val mosque = jdbc.insertOrganization(ORGANIZATION)
            jdbc.insertPublisher(mosque, accountId = jdbc.insertAccount(UID), testAnnouncementAt = TEST_NOW, trustedAt = TEST_NOW)
            loggingSystem.setLogLevel(LoggingSystem.ROOT_LOGGER_NAME, LogLevel.TRACE)
            val base =
                mapOf(
                    "organizationId" to mosque.toString(),
                    "mosqueId" to mosque.toString(),
                    "prayerDate" to "2026-11-03",
                    "prayer" to "ASR",
                    "gender" to "MALE",
                    "burial" to mapOf("kind" to "UNKNOWN"),
                )
            val consent = mapOf("consentName" to true, "consentTextVersion" to ConsentText.CURRENT_VERSION)

            val published = post(PATH, base + consent + ("deceasedName" to NAME))
            val anonymous = post(PATH, base)
            val refused =
                listOf(
                    // Without consent, of the wrong format, a name in a field of another kind, an unknown property.
                    post(PATH, base + ("deceasedName" to NAME)),
                    post(PATH, base + consent + ("deceasedName" to "Fictif Journal-Secret 1950")),
                    post(PATH, base + ("prayer" to NAME)),
                    post(PATH, base + (NAME to true)),
                    // Refused by the guard of the non-production environments, in the database.
                    post(PATH, base + consent + ("deceasedName" to NOT_FICTITIOUS)),
                    post("$PATH/test", base + consent + ("deceasedName" to NOT_FICTITIOUS)),
                ).map { it.statusCode() }
            val tested = post("$PATH/test", base + consent + ("deceasedName" to NAME))

            assertEquals(listOf(201, 201, 200), listOf(published.statusCode(), anonymous.statusCode(), tested.statusCode()))
            assertEquals(List(6) { 400 }, refused)
            assertTrue(NAME in published.body() && NAME in tested.body(), "the publisher sees the name")
            // The test means something only if TRACE lines were written meanwhile.
            assertTrue(output.out.lines().any { " TRACE " in it }, "no TRACE line: the root level did not change")
            val tokens =
                listOf(published, anonymous).map { jsonMapper.readTree(it.body())["withdrawalUrl"].asString().substringAfterLast('/') }
            val secrets = listOf(NAME, "Journal-Secret", TOKEN, UID) + tokens + tokens.map(WithdrawalToken::hash) + TOKEN.split('.')
            val leaks = output.toString().lines().filter { line -> secrets.any { it in line } }
            assertEquals(emptyList(), leaks)
        }

        private fun post(
            path: String,
            body: Map<String, Any?>,
        ): HttpResponse<String> =
            HttpClient.newHttpClient().send(
                HttpRequest
                    .newBuilder(URI("http://localhost:${environment.getRequiredProperty("local.server.port")}$path"))
                    .header("Authorization", "Bearer $TOKEN")
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(jsonMapper.writeValueAsString(body)))
                    .build(),
                HttpResponse.BodyHandlers.ofString(),
            )

        private companion object {
            const val PATH = "/api/v1/publisher/announcements"
            const val ORGANIZATION = "Fictif Mosquée des journaux des annonces"
            const val UID = "test-uid-logs-announcements"

            /** A marked name, as in ReportLogsTests and PublisherLogsTests. */
            const val NAME = "Fictif Journal-Secret"

            /** Refused by the guard outside production; still manifestly fictitious. */
            val NOT_FICTITIOUS = listOf("Journal-Secret", "Fictif").joinToString(" ")
            val TOKEN = TestIdToken(uid = UID).signed()
        }
    }
