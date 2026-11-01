package be.mazipro.janaza.api

import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.TEST_NOW
import be.mazipro.janaza.TestIdToken
import be.mazipro.janaza.insertAccount
import be.mazipro.janaza.insertOrganization
import be.mazipro.janaza.insertPublisher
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

/**
 * D-S3-2 of the sprint 3 e2e run (M2-17 spec, section 5.1; M2-15 spec, section 5.3): a field of the wrong JSON type no
 * longer hides the other errors of the body. Each is reported with the others in the single grouped 400, on its own
 * name, without its value. Rolled back.
 */
@Transactional
class WrongJsonTypeApiTests
    @Autowired
    constructor(
        private val mockMvc: MockMvc,
        private val jdbc: JdbcTemplate,
        private val jsonMapper: JsonMapper,
    ) : PostgisIntegrationTest() {
        private lateinit var mosque: UUID

        @BeforeEach
        fun givenAConfirmedPublisherAndAnAdmin() {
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
        }
    }
