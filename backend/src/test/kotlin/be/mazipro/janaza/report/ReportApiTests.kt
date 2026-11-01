package be.mazipro.janaza.report

import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.TEST_NOW
import be.mazipro.janaza.insertCemetery
import be.mazipro.janaza.insertOrganization
import org.hamcrest.Matchers.containsInAnyOrder
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.transaction.annotation.Transactional
import java.time.Duration
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** POST /api/v1/reports (M2-14 spec, sections 3 to 5 and 7). The clock is fixed on 2026-11-02T08:00:00Z. */
@Transactional
class ReportApiTests
    @Autowired
    constructor(
        private val mockMvc: MockMvc,
        private val jdbc: JdbcTemplate,
        private val rateLimiter: ReportRateLimiter,
    ) : PostgisIntegrationTest() {
        private lateinit var organization: UUID
        private lateinit var withdrawnOrganization: UUID

        @BeforeEach
        fun givenEntries() {
            // The test clock does not move, so the buckets would never refill between tests.
            rateLimiter.reset()
            organization = jdbc.insertOrganization("Fictif Mosquée signalée")
            withdrawnOrganization = jdbc.insertOrganization("Fictif Mosquée retirée", withdrawn = true)
            jdbc.insertOrganization("Fictif Intercommunale", type = "INTERCOMMUNALE", commune = "21004", contentKey = MANAGER)
            jdbc.insertCemetery(CEMETERY, "Fictif Cimetière signalé", MANAGER)
            jdbc.insertCemetery(WITHDRAWN_CEMETERY, "Fictif Cimetière retiré", MANAGER, withdrawn = true)
        }

        @Test
        fun `M2-14 B6 records a pending report on an organization, with its comment trimmed and its retention`() {
            val id =
                report(
                    """{"organizationId": "$organization", "type": "WRONG_CONTACT", "comment": "  $COMMENT\n "}""",
                ).andExpect {
                    status { isCreated() }
                    content { contentTypeCompatibleWith(MediaType.APPLICATION_JSON) }
                    jsonPath("$.status") { value("PENDING") }
                    jsonPath("$.createdAt") { value("2026-11-02T08:00:00Z") }
                    jsonPath("$.length()") { value(3) }
                    header { doesNotExist(HttpHeaders.LOCATION) }
                }.andReturn()
                    .response.contentAsString
                    .substringAfter("\"id\":\"")
                    .substringBefore('"')
                    .let(UUID::fromString)

            assertEquals(7, id.version())
            val row = jdbc.queryForMap("SELECT * FROM report WHERE id = ?", id)
            assertEquals(organization, row["organization_id"])
            assertNull(row["cemetery_key"])
            assertNull(row["announcement_id"])
            assertEquals("WRONG_CONTACT", row["type"])
            assertEquals(COMMENT, row["comment"])
            assertEquals("PENDING", row["status"])
            assertNull(row["reviewed_at"])
            assertNull(row["purged_at"])
            assertEquals(TEST_NOW, (row["created_at"] as java.sql.Timestamp).toInstant())
            // ADR 0003, point 7: the comment of a report on a directory entry is purged after 90 days.
            assertEquals(TEST_NOW.plus(Duration.ofDays(90)), (row["expires_at"] as java.sql.Timestamp).toInstant())
        }

        @Test
        fun `M2-14 B6 records a report on a cemetery, a blank comment stored as null`() {
            report("""{"cemeteryKey": "$CEMETERY", "type": "CLOSED", "comment": "   "}""").andExpect { status { isCreated() } }

            val row = jdbc.queryForMap("SELECT organization_id, type, comment FROM report WHERE cemetery_key = ?", CEMETERY)
            assertNull(row["organization_id"])
            assertEquals("CLOSED", row["type"])
            assertNull(row["comment"])
        }

        @Test
        fun `M2-14 accepts 500 characters, counted in code points, and refuses 501`() {
            assertInvalid(
                """{"organizationId": "$organization", "type": "OTHER", "comment": "${"x".repeat(501)}"}""",
                "comment" to "must be at most 500 characters",
            )
            // 4-byte characters: 500 code points, 1000 UTF-16 units, 2000 bytes.
            report("""{"organizationId": "$organization", "type": "OTHER", "comment": "${"😀".repeat(500)}"}""")
                .andExpect { status { isCreated() } }
            assertEquals(500, jdbc.queryForObject("SELECT char_length(comment) FROM report", Int::class.java))
        }

        @Test
        fun `M2-14 refuses a comment with a NUL character or an unpaired surrogate`() {
            assertInvalid(
                """{"organizationId": "$organization", "type": "OTHER", "comment": "Fictif \u0000"}""",
                "comment" to "must not contain NUL characters",
            )
            assertInvalid(
                """{"organizationId": "$organization", "type": "OTHER", "comment": "Fictif \ud83d faux"}""",
                "comment" to "must be valid Unicode text (unpaired surrogate)",
            )
        }

        @Test
        fun `M2-14 requires exactly one target`() {
            val oneTarget = "target" to "exactly one of organizationId, cemeteryKey and announcementShortId is required"
            assertInvalid("""{"type": "OTHER"}""", oneTarget)
            assertInvalid("""{"organizationId": "$organization", "cemeteryKey": "$CEMETERY", "type": "OTHER"}""", oneTarget)
            assertInvalid("""{"organizationId": "$organization", "announcementShortId": "$SHORT_ID", "type": "OTHER"}""", oneTarget)
        }

        @Test
        fun `M2-14 refuses an unknown or withdrawn entry, and a malformed cemetery key`() {
            assertInvalid("""{"organizationId": "${UUID.randomUUID()}", "type": "OTHER"}""", "organizationId" to "unknown organization")
            assertInvalid("""{"organizationId": "$withdrawnOrganization", "type": "OTHER"}""", "organizationId" to "unknown organization")
            assertInvalid("""{"cemeteryKey": "fictif-inconnu", "type": "OTHER"}""", "cemeteryKey" to "unknown cemetery")
            assertInvalid("""{"cemeteryKey": "$WITHDRAWN_CEMETERY", "type": "OTHER"}""", "cemeteryKey" to "unknown cemetery")
            assertInvalid("""{"cemeteryKey": "Bad_Key", "type": "OTHER"}""", "cemeteryKey" to "invalid value")
            assertInvalid("""{"cemeteryKey": "${"a".repeat(61)}", "type": "OTHER"}""", "cemeteryKey" to "invalid value")
        }

        @Test
        fun `M2-14 C6 S10 an unknown or malformed short id is an unknown announcement, and a type of the other target is refused`() {
            assertInvalid(
                """{"announcementShortId": "$SHORT_ID", "type": "NAME_WITHOUT_CONSENT"}""",
                "announcementShortId" to "unknown announcement",
            )
            // A malformed short id gets the same answer as an unknown, expired or withdrawn one (ADR 0003, amendment).
            assertInvalid("""{"announcementShortId": "x", "type": "WITHDRAWAL_REQUEST"}""", "announcementShortId" to "unknown announcement")
            assertInvalid(
                """{"announcementShortId": "$SHORT_ID", "type": "CLOSED"}""",
                "announcementShortId" to "unknown announcement",
                "type" to "not a report type for this target",
            )
            // The UUID of an announcement is never accepted: the field is gone.
            assertInvalid(
                """{"announcementId": "${UUID.randomUUID()}", "type": "WITHDRAWAL_REQUEST"}""",
                "announcementId" to "unknown property",
                "target" to "exactly one of organizationId, cemeteryKey and announcementShortId is required",
            )
            assertInvalid(
                """{"organizationId": "$organization", "type": "NAME_WITHOUT_CONSENT"}""",
                "type" to "not a report type for this target",
            )
            report("""{"organizationId": "$organization", "type": "WRONG_INFO"}""").andExpect { status { isCreated() } }
        }

        @Test
        fun `M2-14 C6 a report of a name published without consent never carries a comment, not even a blank one`() {
            val noComment = "comment" to "must be absent for NAME_WITHOUT_CONSENT"
            assertInvalid(
                """{"announcementShortId": "$SHORT_ID", "type": "NAME_WITHOUT_CONSENT", "comment": "Fictif Testeur"}""",
                "announcementShortId" to "unknown announcement",
                noComment,
            )
            assertInvalid(
                """{"announcementShortId": "$SHORT_ID", "type": "NAME_WITHOUT_CONSENT", "comment": " "}""",
                "announcementShortId" to "unknown announcement",
                noComment,
            )
            // Whatever the target: the rule follows the type.
            assertInvalid(
                """{"organizationId": "$organization", "type": "NAME_WITHOUT_CONSENT", "comment": "${"x".repeat(501)}"}""",
                "type" to "not a report type for this target",
                noComment,
            )
        }

        @Test
        fun `M2-14 refuses an unknown type, a missing one, and fields of the wrong JSON type`() {
            assertInvalid("""{"organizationId": "$organization", "type": "SPAM"}""", "type" to TYPES)
            assertInvalid("""{"organizationId": "$organization", "type": "other"}""", "type" to TYPES)
            assertInvalid("""{"organizationId": "$organization", "type": 1}""", "type" to "invalid value")
            assertInvalid("""{"organizationId": "$organization"}""", "type" to "is required")
            assertInvalid("""{"organizationId": "$organization", "type": null}""", "type" to "is required")
            assertInvalid("""{"organizationId": "mosquee-42", "type": "OTHER"}""", "organizationId" to "invalid value")
            assertInvalid("""{"organizationId": "$organization", "type": "OTHER", "comment": 42}""", "comment" to "invalid value")
            assertInvalid("""{"cemeteryKey": 42, "type": "OTHER"}""", "cemeteryKey" to "invalid value")
        }

        @Test
        fun `M2-14 an unknown or missing type no longer hides the other errors`() {
            assertInvalid(
                """{"type": "SPAM", "telephone": "+32470000000", "comment": "${"x".repeat(501)}"}""",
                "type" to TYPES,
                "telephone" to "unknown property",
                "target" to "exactly one of organizationId, cemeteryKey and announcementShortId is required",
                "comment" to "must be at most 500 characters",
            )
            assertInvalid(
                """{"cemeteryKey": "Bad_Key", "email": "fictif.testeur@example.test"}""",
                "type" to "is required",
                "email" to "unknown property",
                "cemeteryKey" to "invalid value",
            )
        }

        @Test
        fun `M2-14 D4 a type of another JSON type no longer hides the other errors, and is never quoted back`() {
            assertInvalid(
                """{"type": 42, "cemeteryKey": "Bad_Key", "email": "x"}""",
                "type" to "invalid value",
                "email" to "unknown property",
                "cemeteryKey" to "invalid value",
            )
            assertInvalid(
                """{"type": {}, "organizationId": "0192f0c4-7d1e-7c3a-9b2e-5a1f3c4d5e6f", "cemeteryKey": "cimetiere-inconnu-fictif"}""",
                "type" to "invalid value",
                "target" to "exactly one of organizationId, cemeteryKey and announcementShortId is required",
            )
            assertInvalid(
                """{"type": ["OTHER"], "cemeteryKey": "$CEMETERY", "telephone": "+32470000000"}""",
                "type" to "invalid value",
                "telephone" to "unknown property",
            )
            assertInvalid(
                """{"type": true, "organizationId": "${UUID.randomUUID()}", "comment": "${"x".repeat(501)}"}""",
                "type" to "invalid value",
                "organizationId" to "unknown organization",
                "comment" to "must be at most 500 characters",
            )
            report("""{"type": {"Fictif Testeur": "$SECRET"}, "organizationId": "$organization"}""").andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[*].parameter") { value(containsInAnyOrder("type")) }
                content { string(not(containsString("Fictif"))) }
                content { string(not(containsString(SECRET))) }
            }
        }

        @Test
        fun `M2-14 S6 quotes back an unknown property only when its name looks like a property name`() {
            val sentence = "Fictif Testeur est décédé " + "x".repeat(200)
            val tooLong = "z".repeat(33)
            report("""{"organizationId": "$organization", "type": "OTHER", "$sentence": 1, "Fictif-Autre": 2, "$tooLong": 3}""")
                .andExpect {
                    status { isBadRequest() }
                    // One error for all the names that are not quoted.
                    jsonPath("$.errors.length()") { value(1) }
                    jsonPath("$.errors[0].parameter") { value("body") }
                    jsonPath("$.errors[0].message") { value("unknown property") }
                    content { string(not(containsString("Fictif"))) }
                    content { string(not(containsString(tooLong))) }
                }
            assertInvalid(
                """{"organizationId": "$organization", "type": "OTHER", "telephone_2": 1, "${"y".repeat(32)}": 2}""",
                "telephone_2" to "unknown property",
                "y".repeat(32) to "unknown property",
            )
        }

        @Test
        fun `M2-14 N7 refuses an unknown property instead of storing it, and a malformed body`() {
            assertInvalid(
                """{"organizationId": "$organization", "type": "OTHER", "email": "fictif.testeur@example.test"}""",
                "email" to "unknown property",
            )
            assertInvalid("""{"organizationId": "$organization", "type": """, "body" to "must be a well-formed JSON object")
            assertInvalid("""["OTHER"]""", "body" to "must be a well-formed JSON object")
            assertInvalid("", "body" to "must be a well-formed JSON object")
        }

        @Test
        fun `M2-14 reports every independent error at once, and never quotes a value received`() {
            report(
                """{"cemeteryKey": "Fictif_Cle_Secrete", "announcementShortId": "$SHORT_ID", "type": "OTHER", """ +
                    """"comment": "${SECRET.repeat(30)}", "telephone": "+32470000000"}""",
            ).andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[*].parameter") { value(containsInAnyOrder("telephone", "target", "comment", "cemeteryKey")) }
                content { string(not(containsString(SECRET))) }
                content { string(not(containsString(SHORT_ID))) }
                content { string(not(containsString("Fictif_Cle_Secrete"))) }
                content { string(not(containsString("+32470000000"))) }
            }
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM report", Int::class.java))
        }

        @Test
        fun `M2-14 answers 413 to a body over 4 KiB before reading it, and 415 to a body that is not JSON`() {
            report("""{"organizationId": "$organization", "type": "OTHER", "comment": "${"x".repeat(5 * 1024)}"}""").andExpect {
                status { isEqualTo(413) }
                content { contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON) }
                jsonPath("$.type") { value("/problems/content-too-large") }
            }
            mockMvc
                .post("/api/v1/reports") {
                    contentType = MediaType.TEXT_PLAIN
                    content = "Fictif"
                }.andExpect {
                    status { isUnsupportedMediaType() }
                    header { string(HttpHeaders.ACCEPT, "application/json") }
                    jsonPath("$.type") { value("/problems/unsupported-media-type") }
                }
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM report", Int::class.java))
        }

        @Test
        fun `M2-14 answers 429 with Retry-After beyond 60 reports a minute, invalid ones included`() {
            repeat(ReportRateLimiter.GLOBAL_LIMIT) {
                report("""{"type": "OTHER"}""").andExpect { status { isBadRequest() } }
            }

            report("""{"organizationId": "$organization", "type": "OTHER"}""").andExpect {
                status { isTooManyRequests() }
                content { contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON) }
                header { string(HttpHeaders.RETRY_AFTER, "1") }
                jsonPath("$.type") { value("/problems/too-many-requests") }
            }
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM report", Int::class.java))
        }

        @Test
        fun `M2-14 counts every request against the global limit, unreadable, too large and in another format included`() {
            val sent =
                listOf(
                    report("""{"organizationId": "$organization", "type": """),
                    report("""{"organizationId": "$organization", "type": "SPAM"}"""),
                    report("""{"organizationId": "$organization", "type": "OTHER", "comment": "${"x".repeat(5 * 1024)}"}"""),
                    mockMvc.post("/api/v1/reports") {
                        contentType = MediaType.TEXT_PLAIN
                        content = "Fictif"
                    },
                    mockMvc.get("/api/v1/reports"),
                ).map { it.andReturn().response.status }
            assertEquals(listOf(400, 400, 413, 415, 405), sent)
            repeat(ReportRateLimiter.GLOBAL_LIMIT - sent.size - 1) {
                report("""{"type": "OTHER"}""").andExpect { status { isBadRequest() } }
            }
            report("""{"organizationId": "$organization", "type": "OTHER"}""").andExpect { status { isCreated() } }

            // Beyond the limit, nothing is read: neither the body that is too large nor the valid one.
            report("""{"organizationId": "$organization", "type": "OTHER", "comment": "${"x".repeat(5 * 1024)}"}""").andExpect {
                status { isTooManyRequests() }
                header { exists(HttpHeaders.RETRY_AFTER) }
                jsonPath("$.type") { value("/problems/too-many-requests") }
            }
            report("""{"organizationId": "$organization", "type": "OTHER"}""").andExpect { status { isTooManyRequests() } }
            assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM report", Int::class.java))
        }

        @Test
        fun `M2-14 answers 429 beyond 20 reports an hour on the same entry, and still takes one on another`() {
            repeat(ReportRateLimiter.TARGET_LIMIT) {
                report("""{"cemeteryKey": "$CEMETERY", "type": "CLOSED"}""").andExpect { status { isCreated() } }
            }

            report("""{"cemeteryKey": "$CEMETERY", "type": "CLOSED"}""").andExpect {
                status { isTooManyRequests() }
                header { string(HttpHeaders.RETRY_AFTER, "180") }
            }
            report("""{"organizationId": "$organization", "type": "CLOSED"}""").andExpect { status { isCreated() } }
            assertEquals(21, jdbc.queryForObject("SELECT count(*) FROM report", Int::class.java))
        }

        @Test
        fun `M2-14 an invalid Authorization header does not prevent an anonymous report`() {
            mockMvc
                .post("/api/v1/reports") {
                    contentType = MediaType.APPLICATION_JSON
                    content = """{"organizationId": "$organization", "type": "OTHER"}"""
                    header(HttpHeaders.AUTHORIZATION, "Bearer not-a-jwt")
                }.andExpect { status { isCreated() } }
        }

        private fun report(json: String): ResultActionsDsl =
            mockMvc.post("/api/v1/reports") {
                contentType = MediaType.APPLICATION_JSON
                content = json
            }

        private fun assertInvalid(
            json: String,
            vararg errors: Pair<String, String>,
        ) {
            report(json).andExpect {
                status { isBadRequest() }
                content { contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON) }
                jsonPath("$.type") { value("/problems/invalid-parameter") }
                jsonPath("$.errors.length()") { value(errors.size) }
                jsonPath("$.errors[*].parameter") { value(containsInAnyOrder(*errors.map { it.first }.toTypedArray())) }
                jsonPath("$.errors[*].message") { value(containsInAnyOrder(*errors.map { it.second }.toTypedArray())) }
            }
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM report", Int::class.java))
        }

        private companion object {
            const val MANAGER = "intercommunale-fictif-test"
            const val CEMETERY = "cimetiere-fictif-signale"
            const val WITHDRAWN_CEMETERY = "cimetiere-fictif-retire"
            const val SECRET = "Fictif-Commentaire-Secret"
            const val COMMENT = "Le numéro du service ne répond plus"

            /** An announcement's short id (ADR 0005): 10 base62 characters. */
            const val SHORT_ID = "Fictif0Sid"

            const val TYPES =
                "must be one of WRONG_INFO, CLOSED, WRONG_CONTACT, OTHER, WITHDRAWAL_REQUEST, NAME_WITHOUT_CONSENT, " +
                    "FALSE_ANNOUNCEMENT"
        }
    }
