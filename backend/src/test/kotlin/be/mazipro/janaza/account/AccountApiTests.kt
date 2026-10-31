package be.mazipro.janaza.account

import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.REFERENCE_NAME
import be.mazipro.janaza.REFERENCE_PHONE
import be.mazipro.janaza.TEST_NOW
import be.mazipro.janaza.TestIdToken
import be.mazipro.janaza.insertAccount
import be.mazipro.janaza.insertOrganization
import be.mazipro.janaza.insertPublisher
import be.mazipro.janaza.security.FirebaseUid
import org.hamcrest.Matchers.empty
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/**
 * GET /api/v1/me (M2-15 spec, sections 2.3, 4 and 5.1), ported from StageKamp's account tests, with Firebase ID tokens of
 * the test project. The clock is fixed on 2026-11-02T08:00:00Z; every test is rolled back.
 */
@Transactional
class AccountApiTests
    @Autowired
    constructor(
        private val mockMvc: MockMvc,
        private val jdbc: JdbcTemplate,
        private val jsonMapper: JsonMapper,
        private val repository: AccountRepository,
    ) : PostgisIntegrationTest() {
        @Test
        fun `D2 creates the account on the first authenticated request and marks it active once a day`() {
            val id =
                accountId(
                    me().andExpect {
                        status { isOk() }
                        content { contentTypeCompatibleWith(MediaType.APPLICATION_JSON) }
                        jsonPath("$.language") { value("FR") }
                        jsonPath("$.isAdmin") { value(false) }
                        jsonPath("$.publishers") { value(empty<Any>()) }
                        jsonPath("$.createdAt") { value("2026-11-02T08:00:00Z") }
                        jsonPath("$.lastActiveOn") { value("2026-11-02") }
                    },
                )
            assertEquals(7, id.version())
            assertEquals(UID, jdbc.queryForObject("SELECT firebase_uid FROM account WHERE id = ?", String::class.java, id))
            val row = ctid()

            assertEquals(id, accountId(me()))
            assertEquals(row, ctid(), "already active today: the row is not written again")
            assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM account WHERE firebase_uid = ?", Int::class.java, UID))

            jdbc.update("UPDATE account SET last_active_on = date '2026-10-30' WHERE id = ?", id)
            me().andExpect { jsonPath("$.lastActiveOn") { value("2026-11-02") } }
            assertEquals(LocalDate.parse("2026-11-02"), lastActiveOn())
        }

        @Test
        fun `D2 dates the activity in Brussels, and writes it on the first request of each day only`() {
            val uid = FirebaseUid(UID)
            // 00:30 on 2 November in Brussels, still 1 November in UTC.
            repository.lockOrCreate(uid, Instant.parse("2026-11-01T23:30:00Z"))
            assertEquals(LocalDate.parse("2026-11-02"), lastActiveOn())
            val row = ctid()

            // 23:59 in Brussels, the same day.
            repository.lockOrCreate(uid, Instant.parse("2026-11-02T22:59:00Z"))
            assertEquals(row, ctid(), "no write within the day")

            // Midnight in Brussels: lock() marks the activity too, without creating anything.
            repository.lock(uid, Instant.parse("2026-11-02T23:00:00Z"))
            assertEquals(LocalDate.parse("2026-11-03"), lastActiveOn())
            assertEquals(null, repository.lock(FirebaseUid("test-uid-without-account"), TEST_NOW))
        }

        @Test
        fun `N9 ADR 0003 stores neither the e-mail address nor the name of the token`() {
            me().andExpect { status { isOk() } }

            val columns =
                jdbc.queryForList(
                    "SELECT column_name FROM information_schema.columns WHERE table_name = 'account' ORDER BY column_name",
                    String::class.java,
                )
            // M2-15 spec, section 2.3: the other columns of ADR 0003 come with their first use.
            assertEquals(listOf("created_at", "firebase_uid", "id", "is_admin", "language", "last_active_on", "updated_at"), columns)
            val row = jdbc.queryForMap("SELECT * FROM account WHERE firebase_uid = ?", UID).values.joinToString()
            listOf(TestIdToken.EMAIL, TestIdToken.NAME).forEach { assertFalse(it in row, it) }
        }

        @Test
        fun `N9 answers neither the Firebase UID nor an e-mail address`() {
            val body = json(me())

            assertEquals(setOf("id", "language", "isAdmin", "publishers", "createdAt", "lastActiveOn"), body.propertyNames().toSet())
            val text = body.toString()
            listOf(UID, TestIdToken.EMAIL, TestIdToken.NAME).forEach { assertFalse(it in text, it) }
        }

        @Test
        fun `N7 ADR 0003 reads isAdmin in the database`() {
            jdbc.insertAccount(UID, admin = true)

            me().andExpect {
                status { isOk() }
                jsonPath("$.isAdmin") { value(true) }
            }
        }

        @Test
        fun `D2 E1 lists the active publisher rows only, by organization name`() {
            val account = jdbc.insertAccount(UID)
            val other = jdbc.insertAccount("test-uid-other")
            val mosque = jdbc.insertOrganization("Fictif Mosquée du nord")
            val funeralHome = jdbc.insertOrganization("Fictif Pompes funèbres du sud", type = "FUNERAL_HOME")
            val active =
                jdbc.insertPublisher(
                    mosque,
                    accountId = account,
                    testAnnouncementAt = TEST_NOW.minusSeconds(600),
                    trustedAt = TEST_NOW.minusSeconds(300),
                )
            val second = jdbc.insertPublisher(funeralHome, organizationType = "FUNERAL_HOME", accountId = account)
            // Not shown: revoked, past its verification, purged, of a withdrawn organization, or of another account.
            jdbc.insertPublisher(jdbc.insertOrganization("Fictif Mosquée révoquée"), accountId = account, revokedAt = TEST_NOW)
            jdbc.insertPublisher(
                jdbc.insertOrganization("Fictif Mosquée échue"),
                accountId = account,
                verifiedAt = TEST_NOW.minus(Duration.ofDays(400)),
            )
            jdbc.insertPublisher(jdbc.insertOrganization("Fictif Mosquée purgée"), accountId = account, purgedAt = TEST_NOW)
            jdbc.insertPublisher(jdbc.insertOrganization("Fictif Mosquée retirée", withdrawn = true), accountId = account)
            jdbc.insertPublisher(jdbc.insertOrganization("Fictif Mosquée d'un autre"), accountId = other)

            me().andExpect {
                status { isOk() }
                jsonPath("$.publishers.length()") { value(2) }
                jsonPath("$.publishers[1].id") { value(second.toString()) }
                jsonPath("$.publishers[1].organization.type") { value("FUNERAL_HOME") }
                jsonPath("$.publishers[1].trustedAt") { value(null) }
                jsonPath("$.publishers[0].id") { value(active.toString()) }
                jsonPath("$.publishers[0].organization.id") { value(mosque.toString()) }
                jsonPath("$.publishers[0].organization.type") { value("MOSQUE") }
                jsonPath("$.publishers[0].organization.name") { value("Fictif Mosquée du nord") }
                // The export of the person's data: her own name and phone, to her only.
                jsonPath("$.publishers[0].referenceName") { value(REFERENCE_NAME) }
                jsonPath("$.publishers[0].referencePhone") { value(REFERENCE_PHONE) }
                jsonPath("$.publishers[0].testAnnouncementAt") { value("2026-11-02T07:50:00Z") }
                jsonPath("$.publishers[0].trustedAt") { value("2026-11-02T07:55:00Z") }
                jsonPath("$.publishers[0].expiresAt") { value("2027-11-01T08:00:00Z") }
                jsonPath("$.publishers[0].length()") { value(7) }
            }
        }

        @Test
        fun `answers without cache or session cookie`() {
            me().andExpect {
                header { string(HttpHeaders.CACHE_CONTROL, "no-cache, no-store, max-age=0, must-revalidate") }
                header { doesNotExist(HttpHeaders.SET_COOKIE) }
                request { sessionAttributeDoesNotExist("SPRING_SECURITY_CONTEXT") }
            }
        }

        private fun me(): ResultActionsDsl =
            mockMvc.get("/api/v1/me") { header(HttpHeaders.AUTHORIZATION, TestIdToken(uid = UID).bearer()) }

        private fun json(result: ResultActionsDsl): JsonNode = jsonMapper.readTree(result.andReturn().response.contentAsString)

        private fun accountId(result: ResultActionsDsl): UUID = UUID.fromString(json(result)["id"].asString())

        private fun lastActiveOn(): LocalDate? =
            jdbc.queryForObject("SELECT last_active_on FROM account WHERE firebase_uid = ?", LocalDate::class.java, UID)

        private fun ctid(): String? = jdbc.queryForObject("SELECT ctid::text FROM account WHERE firebase_uid = ?", String::class.java, UID)

        private companion object {
            const val UID = "test-uid-account"
        }
    }
