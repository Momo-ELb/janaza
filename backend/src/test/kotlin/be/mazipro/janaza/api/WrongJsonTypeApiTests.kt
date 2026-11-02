package be.mazipro.janaza.api

import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.TEST_NOW
import be.mazipro.janaza.TestIdToken
import be.mazipro.janaza.insertAccount
import be.mazipro.janaza.insertOrganization
import be.mazipro.janaza.insertPublisher
import be.mazipro.janaza.publisher.InvitationRateLimiter
import be.mazipro.janaza.report.ReportRateLimiter
import be.mazipro.janaza.report.ReportType
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.Arguments.arguments
import org.junit.jupiter.params.provider.MethodSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.post
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.json.JsonMapper
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/**
 * D-S3-2 of the sprint 3 e2e run (M2-17 spec, section 5.1; M2-15 spec, sections 5.2 and 5.3; M2-14 amendment of
 * 2026-10-29, point 6): a field of the wrong JSON type no longer hides the other errors of the body. Each is reported with
 * the others in the single grouped 400, on its own name, without its value. Rolled back.
 */
@Transactional
class WrongJsonTypeApiTests
    @Autowired
    constructor(
        private val mockMvc: MockMvc,
        private val jdbc: JdbcTemplate,
        private val jsonMapper: JsonMapper,
        private val reportLimiter: ReportRateLimiter,
        private val invitationLimiter: InvitationRateLimiter,
    ) : PostgisIntegrationTest() {
        private lateinit var mosque: UUID

        @BeforeEach
        fun givenAConfirmedPublisherAndAnAdmin() {
            // The test clock does not move, so the buckets of the reports and of the invitations would never refill.
            reportLimiter.reset()
            invitationLimiter.reset()
            mosque = jdbc.insertOrganization("Fictif Mosquée des types")
            jdbc.insertPublisher(mosque, accountId = jdbc.insertAccount(UID), testAnnouncementAt = TEST_NOW, trustedAt = TEST_NOW)
            jdbc.insertAccount(ADMIN_UID, admin = true)
        }

        @Test
        fun `D-S3-2 a prayer date of the wrong type no longer hides the gender nor the name without consent`() {
            val errors = publish("prayerDate" to 20261103, "gender" to "OTHER", "deceasedName" to "Fictif Cache")

            assertEquals(
                listOf(
                    ParameterError("prayerDate", "must be a date, YYYY-MM-DD"),
                    ParameterError("gender", "must be one of MALE, FEMALE"),
                    ParameterError("deceasedName", "requires consentName"),
                ),
                errors,
            )
        }

        @Test
        fun `D-S3-2 N5 a name of the wrong type is refused as a name of the wrong format, with the other errors`() {
            val errors =
                publish("consentName" to true, "consentTextVersion" to "2026-10-28", "deceasedName" to 42, "gender" to "OTHER")

            assertEquals(
                listOf(
                    ParameterError("gender", "must be one of MALE, FEMALE"),
                    ParameterError(
                        "deceasedName",
                        "must be 2 to 80 letters, spaces, apostrophes, hyphens or periods, starting with a letter",
                    ),
                ),
                errors,
            )
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("wrongTypes")
        fun `D-S3-2 a field of the wrong JSON type is reported with the other errors, without its value`(
            field: String,
            value: Any,
            expected: ParameterError,
        ) {
            val errors = publish(field to value, "gender" to "OTHER")

            assertEquals(listOf(expected, ParameterError("gender", "must be one of MALE, FEMALE")).sortedBy { order(it) }, errors)
        }

        @Test
        fun `D-S3-2 the keys of the burial of the wrong type are reported with the other errors`() {
            assertEquals(
                listOf(ParameterError("gender", "must be one of MALE, FEMALE"), ParameterError("burial.cemeteryKey", "unknown cemetery")),
                publish("burial" to mapOf("kind" to "CEMETERY", "cemeteryKey" to 42), "gender" to "OTHER"),
            )
            assertEquals(
                listOf(
                    ParameterError("gender", "must be one of MALE, FEMALE"),
                    ParameterError("burial.country", "must be an ISO 3166-1 alpha-2 code"),
                ),
                publish("burial" to mapOf("kind" to "REPATRIATION", "country" to 212), "gender" to "OTHER"),
            )
        }

        @Test
        fun `D-S3-2 M2-15 an organization that is not a UUID no longer hides the other errors of a new publisher`() {
            val response =
                mockMvc
                    .post("/api/v1/admin/publishers") {
                        header(HttpHeaders.AUTHORIZATION, TestIdToken(uid = ADMIN_UID).bearer())
                        contentType = MediaType.APPLICATION_JSON
                        content =
                            jsonMapper.writeValueAsString(
                                mapOf(
                                    "organizationId" to "Fictif Secret",
                                    "referenceName" to 42,
                                    "referencePhone" to true,
                                    "verificationMethod" to 1,
                                    "verificationKind" to listOf("BCE"),
                                    "verificationNumber" to 123,
                                ),
                            )
                    }.andExpect { status { isBadRequest() } }
                    .andReturn()
                    .response.contentAsString

            assertEquals(
                listOf(
                    ParameterError("organizationId", "invalid value"),
                    ParameterError("referenceName", "invalid value"),
                    ParameterError("referencePhone", "invalid value"),
                    ParameterError("verificationMethod", "must be one of PHONE_CALL, DOCUMENT, IN_PERSON"),
                    ParameterError("verificationKind", "must be one of BCE, MONITEUR"),
                    ParameterError("verificationNumber", "invalid value"),
                ),
                errors(response),
            )
            assertFalse("Secret" in response, response)
        }

        @ParameterizedTest(name = "{0}: {1}")
        @MethodSource("reportWrongTypes")
        fun `D-S3-2 M2-14 a report field of the wrong JSON type is reported with the other errors, without its value`(
            field: String,
            value: Any,
        ) {
            val body = mapOf(field to value, "type" to "SPAM", "telephone" to "+32470000000", "comment" to "x".repeat(501))

            val errors = post("/api/v1/reports", body, uid = null)

            assertEquals(
                listOf(
                    ParameterError("telephone", "unknown property"),
                    ParameterError(field, "invalid value"),
                    ParameterError("type", "must be one of ${ReportType.entries.joinToString()}"),
                    ParameterError("comment", "must be at most 500 characters"),
                ),
                errors,
            )
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM report", Int::class.java))
        }

        @ParameterizedTest(name = "comment: {0}")
        @MethodSource("wrongJsonValues")
        fun `D-S3-2 M2-14 a report comment of the wrong JSON type is reported with the other errors, without its value`(value: Any) {
            val errors =
                post(
                    "/api/v1/reports",
                    mapOf("cemeteryKey" to "cimetiere-inconnu-fictif", "type" to "SPAM", "comment" to value, "telephone" to 1),
                    uid = null,
                )

            assertEquals(
                listOf(
                    ParameterError("telephone", "unknown property"),
                    ParameterError("type", "must be one of ${ReportType.entries.joinToString()}"),
                    ParameterError("comment", "invalid value"),
                    ParameterError("cemeteryKey", "unknown cemetery"),
                ),
                errors,
            )
        }

        @Test
        fun `D-S3-2 M2-14 two targets of the wrong JSON type, each reported with the count of targets`() {
            assertEquals(
                listOf(
                    ParameterError("target", "exactly one of organizationId, cemeteryKey and announcementShortId is required"),
                    ParameterError("organizationId", "invalid value"),
                    ParameterError("announcementShortId", "invalid value"),
                ),
                post("/api/v1/reports", mapOf("organizationId" to 42, "announcementShortId" to 42, "type" to "OTHER"), uid = null),
            )
            // A short id of the wrong JSON type is still a report on an announcement: a directory type is refused.
            assertEquals(
                listOf(
                    ParameterError("announcementShortId", "invalid value"),
                    ParameterError("type", "not a report type for this target"),
                ),
                post("/api/v1/reports", mapOf("announcementShortId" to listOf("Fictif0Sid"), "type" to "CLOSED"), uid = null),
            )
        }

        @ParameterizedTest(name = "code: {0}")
        @MethodSource("wrongJsonValues")
        fun `D-S3-2 M2-15 an invitation code of the wrong JSON type is reported with the other errors, without its value`(value: Any) {
            val invited = jdbc.insertPublisher(mosque)

            val errors = post("/api/v1/me/invitation", mapOf("code" to value, "organizationId" to mosque.toString()), uid = INVITED_UID)

            assertEquals(
                listOf(
                    ParameterError("organizationId", "unknown property"),
                    ParameterError("code", "invalid or expired invitation code"),
                ),
                errors,
            )
            assertNull(jdbc.queryForObject("SELECT account_id FROM publisher WHERE id = ?", UUID::class.java, invited), "still unlinked")
        }

        /** POSTs [body] to [path], with the ID token of [uid] if any; returns the errors of the 400, which quotes no value. */
        private fun post(
            path: String,
            body: Map<String, Any?>,
            uid: String?,
        ): List<ParameterError> {
            val response =
                mockMvc
                    .post(path) {
                        uid?.let { header(HttpHeaders.AUTHORIZATION, TestIdToken(uid = it).bearer()) }
                        contentType = MediaType.APPLICATION_JSON
                        content = jsonMapper.writeValueAsString(body)
                    }.andExpect { status { isBadRequest() } }
                    .andReturn()
                    .response.contentAsString
            assertFalse("Secret" in response || "Fictif" in response || "+3247" in response, response)
            return errors(response)
        }

        private fun publish(vararg changes: Pair<String, Any?>): List<ParameterError> {
            val body =
                mapOf(
                    "organizationId" to mosque.toString(),
                    "mosqueId" to mosque.toString(),
                    "prayerDate" to "2026-11-03",
                    "prayer" to "DHUHR",
                    "gender" to "MALE",
                    "burial" to mapOf("kind" to "UNKNOWN"),
                ) + changes
            val response =
                mockMvc
                    .post("/api/v1/publisher/announcements") {
                        header(HttpHeaders.AUTHORIZATION, TestIdToken(uid = UID).bearer())
                        contentType = MediaType.APPLICATION_JSON
                        content = jsonMapper.writeValueAsString(body)
                    }.andExpect { status { isBadRequest() } }
                    .andReturn()
                    .response.contentAsString
            assertFalse("Secret" in response || "Cache" in response, response)
            return errors(response)
        }

        private fun errors(response: String): List<ParameterError> =
            jsonMapper.readTree(response)["errors"].values().map { ParameterError(it["parameter"].asString(), it["message"].asString()) }

        private fun order(error: ParameterError): Int = FIELDS.indexOf(error.parameter.substringBefore('.'))

        companion object {
            private const val UID = "test-uid-wrong-types"
            private const val ADMIN_UID = "test-uid-wrong-types-admin"
            private const val INVITED_UID = "test-uid-wrong-types-invited"
            private val FIELDS =
                listOf(
                    "organizationId",
                    "mosqueId",
                    "prayerDate",
                    "prayer",
                    "estimatedTime",
                    "gender",
                    "burial",
                    "ceremonyLanguage",
                    "consentName",
                    "consentTextVersion",
                    "deceasedName",
                )

            /** A field of the publication, a value of the wrong JSON type, and its error. */
            @JvmStatic
            fun wrongTypes(): List<Arguments> =
                listOf(
                    arguments("organizationId", 42, ParameterError("organizationId", "invalid value")),
                    arguments("organizationId", "Fictif Secret", ParameterError("organizationId", "invalid value")),
                    arguments("mosqueId", true, ParameterError("mosqueId", "invalid value")),
                    arguments("prayerDate", 20261103, ParameterError("prayerDate", "must be a date, YYYY-MM-DD")),
                    arguments("estimatedTime", 1330, ParameterError("estimatedTime", "must be HH:MM")),
                    arguments("burial", "Fictif Secret", ParameterError("burial", "invalid value")),
                    arguments("ceremonyLanguage", 1, ParameterError("ceremonyLanguage", "must be an ISO 639-1 code in lower case")),
                    arguments("consentName", "true", ParameterError("consentName", "must be true or false")),
                    arguments("consentTextVersion", 20261028, ParameterError("consentTextVersion", "must be absent without consentName")),
                )

            /** Values of every other JSON type than a string, one holding a fictitious secret. */
            @JvmStatic
            fun wrongJsonValues(): List<Any> =
                listOf(
                    42,
                    4.2,
                    true,
                    emptyMap<String, Any>(),
                    listOf("Fictif Secret"),
                    mapOf("Fictif" to "Secret"),
                )

            /** A target of the report, and a value of the wrong JSON type or format. */
            @JvmStatic
            fun reportWrongTypes(): List<Arguments> =
                listOf("organizationId", "cemeteryKey", "announcementShortId").flatMap { field ->
                    wrongJsonValues().map { arguments(field, it) }
                } + arguments("organizationId", "Fictif Secret") + arguments("organizationId", "1-1-1-1-1")
        }
    }
