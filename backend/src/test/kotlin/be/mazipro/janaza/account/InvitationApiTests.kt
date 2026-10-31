package be.mazipro.janaza.account

import be.mazipro.janaza.FIXTURE_CODE
import be.mazipro.janaza.MutableClock
import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.TEST_NOW
import be.mazipro.janaza.TestIdToken
import be.mazipro.janaza.api.InvalidParameterException
import be.mazipro.janaza.audit.AuditLog
import be.mazipro.janaza.insertAccount
import be.mazipro.janaza.insertOrganization
import be.mazipro.janaza.insertPublisher
import be.mazipro.janaza.publisher.InvitationCode
import be.mazipro.janaza.publisher.InvitationRateLimiter
import be.mazipro.janaza.publisher.PublisherRepository
import be.mazipro.janaza.security.FirebaseUid
import org.hamcrest.Matchers.containsInAnyOrder
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.everyItem
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.post
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper
import java.time.Duration
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/**
 * POST /api/v1/me/invitation (D2, E1, N7; M2-15 spec, sections 2.1 and 5.2): the code read during the verification call
 * links the account to its publisher row, once. The clock is fixed on 2026-11-02T08:00:00Z; every test is rolled back.
 */
@Transactional
class InvitationApiTests
    @Autowired
    constructor(
        private val mockMvc: MockMvc,
        private val jdbc: JdbcTemplate,
        private val jsonMapper: JsonMapper,
        private val rateLimiter: InvitationRateLimiter,
        private val accounts: AccountRepository,
        private val publishers: PublisherRepository,
        private val audit: AuditLog,
        private val transactions: TransactionTemplate,
    ) : PostgisIntegrationTest() {
        private lateinit var mosque: UUID

        @BeforeEach
        fun givenAMosque() {
            // The test clock does not move, so the buckets would never refill between tests.
            rateLimiter.reset()
            mosque = jdbc.insertOrganization("Fictif Mosquée invitante")
        }

        @ParameterizedTest
        @ValueSource(strings = ["K7QM-3XPD-9RTW", "K7QM3XPD9RTW", "k7qm 3xpd 9rtw", "  K7qm-3XPD 9rtw\\t", "K7QM - 3XPD - 9RTW"])
        fun `D2 links the account with the code typed in upper or lower case, with hyphens and spaces`(typed: String) {
            val publisher = jdbc.insertPublisher(mosque)

            redeem(typed).andExpect {
                status { isOk() }
                content { contentTypeCompatibleWith(MediaType.APPLICATION_JSON) }
                jsonPath("$.publishers.length()") { value(1) }
                jsonPath("$.publishers[0].id") { value(publisher.toString()) }
                jsonPath("$.publishers[0].organization.id") { value(mosque.toString()) }
                header { string(HttpHeaders.CACHE_CONTROL, "no-cache, no-store, max-age=0, must-revalidate") }
            }

            val row = jdbc.queryForMap("SELECT * FROM publisher WHERE id = ?", publisher)
            assertEquals(accountId(), row["account_id"])
            // Used once: the code is erased.
            assertNull(row["invitation_code_hash"])
            assertNull(row["invitation_expires_at"])
        }

        @Test
        fun `D2 reads O as 0 and I and L as 1, as Crockford's base 32 does`() {
            val publisher = jdbc.insertPublisher(mosque, code = "A0B1C0D1E0F1")

            redeem("aob1-cOdl-eOfI").andExpect { status { isOk() } }

            assertEquals(accountId(), jdbc.queryForObject("SELECT account_id FROM publisher WHERE id = ?", UUID::class.java, publisher))
        }

        @Test
        fun `E3 audits the link, with the account as the actor and the name of the column only`() {
            val publisher = jdbc.insertPublisher(mosque)

            redeem(FIXTURE_CODE).andExpect { status { isOk() } }

            val row = jdbc.queryForMap("SELECT * FROM audit_log WHERE target_id = ?", publisher)
            assertEquals("PUBLISHER_LINKED", row["action"])
            assertEquals("ACCOUNT", row["actor_kind"])
            assertEquals(accountId(), row["actor_id"])
            assertEquals("PUBLISHER", row["target_kind"])
            assertEquals(listOf("account_id"), (row["changed_fields"] as java.sql.Array).array.let { (it as Array<*>).toList() })
            assertEquals(TEST_NOW, (row["occurred_at"] as java.sql.Timestamp).toInstant())
        }

        @Test
        fun `D2 refuses a code after 72 hours, by the clock`() {
            jdbc.insertPublisher(mosque, invitationExpiresAt = TEST_NOW.plus(InvitationCode.VALIDITY))
            val uid = FirebaseUid(UID)

            // Its own service, on a clock 72 hours later, minus a second then exactly.
            val justBefore = MutableClock(TEST_NOW.plus(InvitationCode.VALIDITY).minusSeconds(1))
            val service = AccountService(accounts, publishers, InvitationRateLimiter(justBefore), audit, transactions, justBefore)
            jdbc.insertPublisher(jdbc.insertOrganization("Fictif Mosquée à l'heure"), code = "A0B1C0D1E0F1")
            assertEquals(1, service.redeemInvitation(uid, request("A0B1-C0D1-E0F1")).publishers.size)

            justBefore.now = TEST_NOW.plus(InvitationCode.VALIDITY)
            val refused = assertFailsWith<InvalidParameterException> { service.redeemInvitation(uid, request(FIXTURE_CODE)) }
            assertEquals(listOf(AccountService.INVALID_CODE), refused.errors)
        }

        @Test
        fun `D2 N7 refuses with the same 400 every code that cannot be used, whatever the reason`() {
            // Expired, already used, revoked, past its verification, of a withdrawn organization.
            jdbc.insertPublisher(mosque, code = "AAAAAAAAAAAA", invitationExpiresAt = TEST_NOW)
            jdbc.insertPublisher(jdbc.insertOrganization("Fictif Mosquée déjà liée"), code = "BBBBBBBBBBBB")
            redeem("BBBB-BBBB-BBBB", uid = "test-uid-first").andExpect { status { isOk() } }
            jdbc.insertPublisher(jdbc.insertOrganization("Fictif Mosquée révoquée"), code = "CCCCCCCCCCCC", revokedAt = TEST_NOW)
            jdbc.insertPublisher(
                jdbc.insertOrganization("Fictif Mosquée échue"),
                code = "DDDDDDDDDDDD",
                verifiedAt = TEST_NOW.minus(Duration.ofDays(366)),
            )
            jdbc.insertPublisher(jdbc.insertOrganization("Fictif Mosquée retirée", withdrawn = true), code = "EEEEEEEEEEEE")
            val bodies =
                listOf(
                    "AAAA-AAAA-AAAA",
                    "BBBB-BBBB-BBBB",
                    "CCCC-CCCC-CCCC",
                    "DDDD-DDDD-DDDD",
                    "EEEE-EEEE-EEEE",
                ).map { """{"code": "$it"}""" } +
                    // Unknown, of another alphabet, too short, too long, empty, null, not a string, missing.
                    listOf("\"FFFF-FFFF-FFFF\"", "\"K7QM-3XPD-9RTU\"", "\"K7QM-3XPD\"", "\"K7QM-3XPD-9RTWX\"", "\"\"", "null", "42", "[]")
                        .map { """{"code": $it}""" } +
                    "{}"

            bodies.forEach { body ->
                // Each attempt counts against the limit of the account: not the subject of this test.
                rateLimiter.reset()
                val answer =
                    post(body)
                        .andExpect { status { isBadRequest() } }
                        .andReturn()
                        .response.contentAsString
                assertEquals(jsonMapper.readTree(INVALID_CODE_PROBLEM), jsonMapper.readTree(answer), body)
            }
        }

        @Test
        fun `D2 refuses a second link of the same account to the same organization with 409`() {
            jdbc.insertPublisher(mosque, accountId = jdbc.insertAccount(UID))
            jdbc.insertPublisher(mosque)

            redeem(FIXTURE_CODE).andExpect {
                status { isConflict() }
                content { contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON) }
                jsonPath("$.type") { value("/problems/conflict") }
                jsonPath("$.title") { value("Conflict") }
                jsonPath("$.detail") { value("this account already publishes for this organization") }
            }
        }

        @Test
        fun `D2 links one account to several organizations`() {
            jdbc.insertPublisher(mosque, accountId = jdbc.insertAccount(UID))
            jdbc.insertPublisher(
                jdbc.insertOrganization("Fictif Pompes funèbres", type = "FUNERAL_HOME"),
                organizationType = "FUNERAL_HOME",
            )

            redeem(FIXTURE_CODE).andExpect {
                status { isOk() }
                jsonPath("$.publishers.length()") { value(2) }
            }
        }

        @Test
        fun `D2 answers 429 with Retry-After from the sixth attempt of an account in 15 minutes`() {
            repeat(InvitationRateLimiter.ACCOUNT_LIMIT) { redeem("FFFF-FFFF-FFFF").andExpect { status { isBadRequest() } } }

            redeem("FFFF-FFFF-FFFF").andExpect {
                status { isTooManyRequests() }
                jsonPath("$.type") { value("/problems/too-many-requests") }
                // 5 tokens per 15 minutes: the next one in 3 minutes.
                header { string(HttpHeaders.RETRY_AFTER, "180") }
            }
            // Another account has its own bucket.
            redeem("FFFF-FFFF-FFFF", uid = "test-uid-second").andExpect { status { isBadRequest() } }
        }

        @Test
        fun `rejects an unknown property and malformed JSON like the other bodies, never quoting a value`() {
            jdbc.insertPublisher(mosque)

            post("""{"code": "$FIXTURE_CODE", "organizationId": "$mosque", "Fictif Clé": 1}""").andExpect {
                status { isBadRequest() }
                jsonPath("$.errors.length()") { value(2) }
                jsonPath("$.errors[*].parameter") { value(containsInAnyOrder("organizationId", "body")) }
                jsonPath("$.errors[*].message") { value(everyItem(equalTo("unknown property"))) }
                content { string(not(containsString("Fictif"))) }
            }
            post("""{"code": "$FIXTURE_CODE"""").andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].parameter") { value("body") }
                content { string(not(containsString(FIXTURE_CODE))) }
            }
            // The publisher stays unlinked.
            assertNull(jdbc.queryForObject("SELECT account_id FROM publisher WHERE organization_id = ?", UUID::class.java, mosque))
        }

        @Test
        fun `refuses a body over 4096 bytes with 413`() {
            post("""{"code": "${"x".repeat(AccountWebConfiguration.MAX_BODY_BYTES)}"}""").andExpect {
                status { isPayloadTooLarge() }
                jsonPath("$.type") { value("/problems/content-too-large") }
            }
        }

        @Test
        fun `answers 401 without a token, before reading the body`() {
            mockMvc
                .post("/api/v1/me/invitation") {
                    contentType = MediaType.APPLICATION_JSON
                    content = """{"code": "$FIXTURE_CODE"}"""
                }.andExpect { status { isUnauthorized() } }
        }

        private fun redeem(
            code: String,
            uid: String = UID,
        ): ResultActionsDsl = post("""{"code": "$code"}""", uid)

        private fun post(
            body: String,
            uid: String = UID,
        ): ResultActionsDsl =
            mockMvc.post("/api/v1/me/invitation") {
                header(HttpHeaders.AUTHORIZATION, TestIdToken(uid = uid).bearer())
                contentType = MediaType.APPLICATION_JSON
                content = body
            }

        private fun request(code: String): InvitationRequest = jsonMapper.readValue("""{"code": "$code"}""", InvitationRequest::class.java)

        private fun accountId(): UUID? = jdbc.queryForObject("SELECT id FROM account WHERE firebase_uid = ?", UUID::class.java, UID)

        private companion object {
            const val UID = "test-uid-invited"
            const val INVALID_CODE_PROBLEM =
                """{"type":"/problems/invalid-parameter","title":"Invalid parameter","status":400,""" +
                    """"detail":"code: invalid or expired invitation code","instance":"/api/v1/me/invitation",""" +
                    """"errors":[{"parameter":"code","message":"invalid or expired invitation code"}]}"""
        }
    }
