package be.mazipro.janaza.announcement

import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.TEST_NOW
import be.mazipro.janaza.TestIdToken
import be.mazipro.janaza.auditOf
import be.mazipro.janaza.insertAccount
import be.mazipro.janaza.insertAnnouncement
import be.mazipro.janaza.insertOrganization
import be.mazipro.janaza.insertPublisher
import be.mazipro.janaza.withdrawInSql
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.patch
import org.springframework.test.web.servlet.post
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.sql.Timestamp
import java.time.LocalDate
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The moderation of the announcements by the team (E1, F3; ADR 0003, point 5 and pre-mortem 2; M2-21 spec, sections 6 and
 * 10): the queue of the review after the publication, the review, the search by short id or by mosque and date, never by
 * name, and the team's view on every admin route. The clock is fixed on 2026-11-02T08:00:00Z; every test is rolled back.
 */
@Transactional
class AnnouncementModerationApiTests
    @Autowired
    constructor(
        private val mockMvc: MockMvc,
        private val jdbc: JdbcTemplate,
        private val jsonMapper: JsonMapper,
    ) : PostgisIntegrationTest() {
        private lateinit var mosque: UUID
        private lateinit var publisher: UUID
        private lateinit var admin: UUID
        private lateinit var waiting: UUID
        private lateinit var reviewed: UUID
        private lateinit var withdrawn: UUID

        @BeforeEach
        fun givenAnnouncementsToReview() {
            admin = jdbc.insertAccount(ADMIN_UID, admin = true)
            mosque = jdbc.insertOrganization("Fictif Mosquée de la relecture")
            publisher =
                jdbc.insertPublisher(
                    mosque,
                    accountId = jdbc.insertAccount(PUBLISHER_UID),
                    testAnnouncementAt = TEST_NOW,
                    trustedAt = TEST_NOW,
                )
            waiting =
                jdbc.insertAnnouncement(mosque, publisher, "Relecture1", deceasedDisplay = NAME, createdAt = TEST_NOW.minusSeconds(60))
            reviewed =
                jdbc.insertAnnouncement(
                    mosque,
                    publisher,
                    "Relecture2",
                    prayerDate = LocalDate.of(2026, 11, 4),
                    reviewedAt = TEST_NOW.minusSeconds(30),
                    createdAt = TEST_NOW.minusSeconds(120),
                    token = "Fictif0Token0Relect001",
                )
            withdrawn =
                jdbc.insertAnnouncement(
                    mosque,
                    publisher,
                    "Relecture3",
                    createdAt = TEST_NOW.minusSeconds(180),
                    token = "Fictif0Token0Relect002",
                )
            jdbc.withdrawInSql(withdrawn)
        }

        @Test
        fun `E1 reviewed=false lists the live announcements not reviewed yet, reviewed=true the reviewed ones`() {
            assertEquals(listOf("$waiting"), ids(list("reviewed" to "false", "mosqueId" to "$mosque")))
            assertEquals(listOf("$reviewed"), ids(list("reviewed" to "true", "mosqueId" to "$mosque")))
            // The most recently created first.
            assertEquals(listOf("$waiting", "$reviewed", "$withdrawn"), ids(list("mosqueId" to "$mosque")))
            assertEquals(listOf("$withdrawn"), ids(list("mosqueId" to "$mosque", "status" to "WITHDRAWN")))
        }

        @Test
        fun `E1 the review takes it out of the queue once, audited, then a new spelling of the name puts it back`() {
            review(waiting).andExpect {
                status { isOk() }
                jsonPath("$.reviewedAt") { value("2026-11-02T08:00:00Z") }
                jsonPath("$.publisherId") { value("$publisher") }
                jsonPath("$.deceasedName") { value(NAME) }
            }
            review(waiting).andExpect { status { isOk() } }

            assertEquals(emptyList(), ids(list("reviewed" to "false", "mosqueId" to "$mosque")))
            assertEquals(listOf("ACCOUNT $admin ANNOUNCEMENT_REVIEWED {reviewed_at}"), jdbc.auditOf(waiting))
            mockMvc
                .patch("/api/v1/publisher/announcements/$waiting") {
                    header(HttpHeaders.AUTHORIZATION, TestIdToken(uid = PUBLISHER_UID).bearer())
                    contentType = MediaType.APPLICATION_JSON
                    content = """{"deceasedName": "Fictif Relu-Autrement"}"""
                }.andExpect { status { isOk() } }
            assertEquals(listOf("$waiting"), ids(list("reviewed" to "false", "mosqueId" to "$mosque")))
        }

        @Test
        fun `E1 the review of a withdrawn announcement is a 409, of an unknown one a 404, and writes nothing`() {
            review(withdrawn).andExpect {
                status { isConflict() }
                jsonPath("$.type") { value("/problems/conflict") }
            }
            review(UUID.randomUUID()).andExpect { status { isNotFound() } }
            mockMvc.post("/api/v1/admin/announcements/not-a-uuid/review") { auth() }.andExpect { status { isBadRequest() } }

            assertEquals(null, jdbc.queryForObject("SELECT reviewed_at FROM announcement WHERE id = ?", Timestamp::class.java, withdrawn))
        }

        @Test
        fun `ADR 0003 pre-mortem 2 the search by short id or by mosque and date, a name parameter ignored like any other`() {
            assertEquals(listOf("$reviewed"), ids(list("shortId" to "Relecture2")))
            assertEquals(listOf("$reviewed"), ids(list("mosqueId" to "$mosque", "prayerDate" to "2026-11-04")))
            assertEquals(
                ids(list("mosqueId" to "$mosque")),
                ids(list("mosqueId" to "$mosque", "name" to NAME, "deceasedName" to NAME)),
            )
            assertEquals(emptyList(), ids(list("shortId" to "Inconnu001")))
            list("shortId" to "court", "limit" to "101", "reviewed" to "true").andExpect {
                status { isBadRequest() }
                jsonPath("$.errors.length()") { value(2) }
                jsonPath("$.errors[0].parameter") { value("shortId") }
                jsonPath("$.errors[1].parameter") { value("limit") }
            }
            list("reviewed" to "maybe").andExpect { status { isBadRequest() } }
            list("prayerDate" to "03/11/2026").andExpect { status { isBadRequest() } }
        }

        @Test
        fun `F3 the list a page at a time, the detail of any announcement, the team's view on every admin route`() {
            val first = page(list("mosqueId" to "$mosque", "limit" to "2"))
            assertEquals(listOf("$waiting", "$reviewed"), first["data"].values().map { it["id"].asString() })
            val second = page(list("mosqueId" to "$mosque", "limit" to "2", "cursor" to first["pagination"]["nextCursor"].asString()))
            assertEquals(listOf("$withdrawn"), second["data"].values().map { it["id"].asString() })
            list("cursor" to "not-a-cursor").andExpect { status { isBadRequest() } }

            mockMvc.get("/api/v1/admin/announcements/$withdrawn") { auth() }.andExpect {
                status { isOk() }
                jsonPath("$.status") { value("WITHDRAWN") }
                jsonPath("$.publisherId") { value("$publisher") }
            }
            mockMvc.get("/api/v1/admin/announcements/${UUID.randomUUID()}") { auth() }.andExpect { status { isNotFound() } }
            mockMvc
                .patch("/api/v1/admin/announcements/$waiting") {
                    auth()
                    contentType = MediaType.APPLICATION_JSON
                    content = """{"ceremonyLanguage": "ar"}"""
                }.andExpect {
                    status { isOk() }
                    jsonPath("$.publisherId") { value("$publisher") }
                }
            mockMvc.post("/api/v1/admin/announcements/$waiting/anonymisation") { auth() }.andExpect {
                status { isOk() }
                jsonPath("$.publisherId") { value("$publisher") }
            }
            mockMvc.post("/api/v1/admin/announcements/$waiting/withdrawal") { auth() }.andExpect {
                status { isOk() }
                jsonPath("$.publisherId") { value("$publisher") }
            }
        }

        @Test
        fun `M2-15 the moderation is for the team only`() {
            mockMvc
                .get("/api/v1/admin/announcements") { header(HttpHeaders.AUTHORIZATION, TestIdToken(uid = PUBLISHER_UID).bearer()) }
                .andExpect { status { isForbidden() } }
            mockMvc.get("/api/v1/admin/announcements").andExpect { status { isUnauthorized() } }
        }

        private fun org.springframework.test.web.servlet.MockHttpServletRequestDsl.auth() {
            header(HttpHeaders.AUTHORIZATION, TestIdToken(uid = ADMIN_UID).bearer())
        }

        private fun review(id: UUID): ResultActionsDsl = mockMvc.post("/api/v1/admin/announcements/$id/review") { auth() }

        private fun list(vararg params: Pair<String, String>): ResultActionsDsl =
            mockMvc.get("/api/v1/admin/announcements") {
                auth()
                params.forEach { (name, value) -> param(name, value) }
            }

        private fun page(result: ResultActionsDsl): JsonNode =
            jsonMapper.readTree(
                result
                    .andExpect { status { isOk() } }
                    .andReturn()
                    .response.contentAsString,
            )

        private fun ids(result: ResultActionsDsl): List<String> =
            page(result)["data"].values().map { it["id"].asString() }.also { list -> assertTrue(list.size <= MAX_SEEN) }

        private companion object {
            const val ADMIN_UID = "test-uid-moderation-admin"
            const val PUBLISHER_UID = "test-uid-moderation-publisher"
            const val NAME = "Fictif Relecture"
            const val MAX_SEEN = 50
        }
    }
