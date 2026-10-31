package be.mazipro.janaza.publisher

import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.TestIdToken
import be.mazipro.janaza.insertAccount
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
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A night of incident: the root logger goes to TRACE (LOGGING_LEVEL_ROOT=TRACE). The reference person of a publisher,
 * its invitation code and the Firebase tokens reach no log line along the whole life of a publisher (create, new code,
 * redeem, trust, revoke) nor on its refused requests, through the real servlet container (M2-15 spec, section 8; privacy
 * review of the sprint 3 specs, P2; ADR 0003, point 1; N16).
 */
@ExtendWith(OutputCaptureExtension::class)
class PublisherLogsTests
    @Autowired
    constructor(
        private val jdbc: JdbcTemplate,
        private val jsonMapper: JsonMapper,
        private val environment: Environment,
        private val loggingSystem: LoggingSystem,
        private val rateLimiter: InvitationRateLimiter,
    ) : PostgisIntegrationTest() {
        private val rootLevel: LogLevel? = loggingSystem.getLoggerConfiguration(LoggingSystem.ROOT_LOGGER_NAME)?.configuredLevel

        @AfterEach
        fun restore() {
            loggingSystem.setLogLevel(LoggingSystem.ROOT_LOGGER_NAME, rootLevel)
            // The audit rows stay: they hold no value, and the table keeps them 12 months.
            jdbc.update("DELETE FROM publisher WHERE organization_id IN (SELECT id FROM organization WHERE name = ?)", ORGANIZATION)
            jdbc.update("DELETE FROM organization WHERE name = ?", ORGANIZATION)
            jdbc.update("DELETE FROM account WHERE firebase_uid IN (?, ?)", ADMIN_UID, PUBLISHER_UID)
        }

        @Test
        fun `M2-15 P2 at root TRACE, no reference person, invitation code nor token reaches a log, on any step`(output: CapturedOutput) {
            rateLimiter.reset()
            jdbc.insertAccount(ADMIN_UID, admin = true)
            val mosque = jdbc.insertOrganization(ORGANIZATION)
            loggingSystem.setLogLevel(LoggingSystem.ROOT_LOGGER_NAME, LogLevel.TRACE)

            val body =
                """{"organizationId": "$mosque", "referenceName": "$NAME", "referencePhone": "$PHONE", """ +
                    """"verificationMethod": "PHONE_CALL", "verificationKind": "BCE", "verificationNumber": "$NUMBER"}"""
            // Refused bodies first: a name too long, and a phone and a number of the wrong format around a valid name.
            val refused =
                listOf(
                    body.replace(NAME, "$NAME${"x".repeat(100)}"),
                    body.replace(PHONE, "$PHONE-0").replace(NUMBER, "$NUMBER-0"),
                    body.replace("}", ", \"$NAME\": \"$PHONE\"}"),
                ).map { post(ADMIN, PUBLISHERS, it).statusCode() }
            val created = post(ADMIN, PUBLISHERS, body)
            val id = jsonMapper.readTree(created.body())["publisher"]["id"].asString()
            val firstCode = jsonMapper.readTree(created.body())["invitationCode"].asString()
            val renewed = post(ADMIN, "$PUBLISHERS/$id/invitation", "")
            val code = jsonMapper.readTree(renewed.body())["invitationCode"].asString()
            val redeemed =
                listOf(
                    firstCode,
                    "${code}X",
                    code,
                    code,
                ).map { post(PUBLISHER, "/api/v1/me/invitation", """{"code": "$it"}""").statusCode() }
            jdbc.update(
                "UPDATE publisher SET test_announcement_at = ? WHERE id = ?",
                Timestamp.from(Instant.parse("2026-11-02T08:01:00Z")),
                UUID.fromString(id),
            )
            val trusted = post(ADMIN, "$PUBLISHERS/$id/trust", "").statusCode()
            val me = get(PUBLISHER, "/api/v1/me")
            val revoked = post(ADMIN, "$PUBLISHERS/$id/revocation", "").statusCode()

            assertEquals(listOf(400, 400, 400), refused)
            assertEquals(listOf(201, 201), listOf(created.statusCode(), renewed.statusCode()))
            // The first code was replaced, a code with one more character is malformed, the right code is used once.
            assertEquals(listOf(400, 400, 200, 400), redeemed)
            assertEquals(listOf(200, 200, 200), listOf(trusted, me.statusCode(), revoked))
            assertTrue(NAME in me.body() && PHONE in me.body(), "the person sees her own data")
            // The test means something only if TRACE lines were written meanwhile.
            assertTrue(output.out.lines().any { " TRACE " in it }, "no TRACE line: the root level did not change")
            val secrets =
                listOf(NAME, PHONE, NUMBER, firstCode, code, code.replace("-", ""), firstCode.replace("-", "")) +
                    listOf(ADMIN, PUBLISHER).flatMap { it.split('.') } + listOf(ADMIN_UID, PUBLISHER_UID) +
                    listOf(InvitationCode.hash(code.replace("-", "")))
            val leaks = output.toString().lines().filter { line -> secrets.any { it in line } }
            assertEquals(emptyList(), leaks)
        }

        private fun post(
            token: String,
            path: String,
            body: String,
        ): HttpResponse<String> =
            send(
                request(token, path)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build(),
            )

        private fun get(
            token: String,
            path: String,
        ): HttpResponse<String> = send(request(token, path).GET().build())

        private fun request(
            token: String,
            path: String,
        ): HttpRequest.Builder =
            HttpRequest
                .newBuilder(URI("http://localhost:${environment.getRequiredProperty("local.server.port")}$path"))
                .header("Authorization", "Bearer $token")

        private fun send(request: HttpRequest): HttpResponse<String> =
            HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString())

        private companion object {
            const val ORGANIZATION = "Fictif Mosquée des journaux du publisher"
            const val PUBLISHERS = "/api/v1/admin/publishers"
            const val ADMIN_UID = "test-uid-logs-admin"
            const val PUBLISHER_UID = "test-uid-logs-publisher"

            // Marked values, as in ReportLogsTests: +3200... cannot be a Belgian number.
            const val NAME = "Fictif Référent-Secret"
            const val PHONE = "+32000000009"
            const val NUMBER = "0000000002"
            val ADMIN = TestIdToken(uid = ADMIN_UID).signed()
            val PUBLISHER = TestIdToken(uid = PUBLISHER_UID).signed()
        }
    }
