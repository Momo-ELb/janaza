package be.mazipro.janaza.report

import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.SECRET_COMMENT
import be.mazipro.janaza.TEST_NOW
import be.mazipro.janaza.TestIdToken
import be.mazipro.janaza.auditOf
import be.mazipro.janaza.insertAccount
import be.mazipro.janaza.insertAnnouncement
import be.mazipro.janaza.insertAnnouncementReport
import be.mazipro.janaza.insertOrganization
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.web.servlet.MockHttpServletRequestDsl
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.sql.Timestamp
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The reports as the team reads and decides them (F3, N9, S1; M2-21 spec, sections 7 and 10; privacy review of the sprint
 * 3 specs, P12): the reports on an announcement first, the decision that erases the comment of an announcement report in
 * the same statement, the button "erase the comment". The clock is fixed on 2026-11-02T08:00:00Z; every test is rolled
 * back.
 */
@Transactional
class ReportModerationApiTests
    @Autowired
    constructor(
        private val mockMvc: MockMvc,
        private val jdbc: JdbcTemplate,
        private val jsonMapper: JsonMapper,
    ) : PostgisIntegrationTest() {
        private lateinit var admin: UUID
        private lateinit var organization: UUID
        private lateinit var announcement: UUID
        private lateinit var onAnnouncement: UUID
        private lateinit var masked: UUID
        private lateinit var onDirectory: UUID

        @BeforeEach
        fun givenReportsOnAnAnnouncementAndOnTheDirectory() {
            // The assertions read the reports of this test only: the database may hold others.
            admin = jdbc.insertAccount(ADMIN_UID, admin = true)
            organization = jdbc.insertOrganization("Fictif Mosquée des décisions")
            announcement = jdbc.insertAnnouncement(organization, null, "Decision01", deceasedDisplay = "Fictif Decision")
            onDirectory = insertDirectoryReport(organization, TEST_NOW.minusSeconds(3600))
            onAnnouncement = jdbc.insertAnnouncementReport(announcement, END)
            // A masking: the S1 purge set purged_at on the pending report itself, without comment (NAME_WITHOUT_CONSENT).
            masked = jdbc.insertAnnouncementReport(announcement, END, type = "NAME_WITHOUT_CONSENT", comment = null)
            jdbc.update("UPDATE report SET purged_at = ? WHERE id = ?", Timestamp.from(TEST_NOW), masked)
        }

        @Test
        fun `P12 the queue lists the reports on an announcement first, a purged pending one as pending, never the name`() {
            val body =
                list("status" to "PENDING", "limit" to "100")
                    .andExpect { status { isOk() } }
                    .andReturn()
                    .response.contentAsString
            val mine = mine(jsonMapper.readTree(body)["data"])

            assertEquals(listOf("$onAnnouncement", "$masked", "$onDirectory"), mine.map { it["id"].asString() })
            val first = mine[0]
            assertEquals("WITHDRAWAL_REQUEST", first["type"].asString())
            assertEquals("PENDING", first["status"].asString())
            assertEquals(SECRET_COMMENT, first["comment"].asString())
            assertEquals("ANNOUNCEMENT", first["target"]["kind"].asString())
            assertEquals("Decision01", first["target"]["announcement"]["shortId"].asString())
            assertEquals("$announcement", first["target"]["announcement"]["id"].asString())
            assertEquals("Fictif Mosquée des décisions", first["target"]["announcement"]["mosque"]["name"].asString())
            assertEquals("PUBLISHED", first["target"]["announcement"]["status"].asString())
            assertEquals(
                setOf("id", "shortId", "mosque", "prayerDate", "prayer", "status"),
                first["target"]["announcement"].propertyNames().toSet(),
            )
            assertEquals("PENDING", mine[1]["status"].asString())
            assertEquals("2026-11-02T08:00:00Z", mine[1]["purgedAt"].asString())
            assertEquals("ORGANIZATION", mine[2]["target"]["kind"].asString())
            assertEquals("$organization", mine[2]["target"]["organizationId"].asString())
            assertTrue(mine[2]["target"]["announcement"].isNull)
            assertFalse("Fictif Decision" in body, body)
        }

        @Test
        fun `F3 the filters of the queue and its pages`() {
            assertEquals(listOf("$onDirectory"), ids(list("target" to "DIRECTORY", "limit" to "100")))
            assertEquals(listOf("$onAnnouncement", "$masked"), ids(list("target" to "ANNOUNCEMENT", "limit" to "100")))
            assertEquals(emptyList(), ids(list("status" to "ACCEPTED", "limit" to "100")))
            list("status" to "DONE", "target" to "OTHER").andExpect { status { isBadRequest() } }
            list("limit" to "0", "cursor" to "x").andExpect {
                status { isBadRequest() }
                jsonPath("$.errors.length()") { value(2) }
            }
            // Pages of one, until the reports of this test are all seen, in the same order.
            val seen = mutableListOf<String>()
            var cursor: String? = null
            do {
                val page = page(list("status" to "PENDING", "limit" to "1", *(cursor?.let { arrayOf("cursor" to it) } ?: emptyArray())))
                seen += page["data"].values().map(::id)
                cursor = page["pagination"]["nextCursor"].takeUnless { it.isNull }?.asString()
            } while (cursor != null)
            assertEquals(listOf("$onAnnouncement", "$masked", "$onDirectory"), seen.filter { it in mineIds() })
        }

        @Test
        fun `S1 deciding an announcement report erases its comment in the same statement, a directory report keeps it`() {
            decide(onAnnouncement, "ACCEPTED").andExpect {
                status { isOk() }
                jsonPath("$.status") { value("ACCEPTED") }
                jsonPath("$.reviewedAt") { value("2026-11-02T08:00:00Z") }
                jsonPath("$.comment") { value(null as String?) }
                jsonPath("$.purgedAt") { value("2026-11-02T08:00:00Z") }
            }
            decide(onDirectory, "REJECTED").andExpect {
                status { isOk() }
                jsonPath("$.comment") { value(SECRET_COMMENT) }
                jsonPath("$.purgedAt") { value(null as String?) }
            }
            decide(masked, "ACCEPTED").andExpect { status { isOk() } }

            assertNull(jdbc.queryForObject("SELECT comment FROM report WHERE id = ?", String::class.java, onAnnouncement))
            assertEquals(
                listOf("ACCOUNT $admin REPORT_DECIDED {comment,purged_at,reviewed_at,status}"),
                jdbc.auditOf(onAnnouncement),
            )
            assertEquals(listOf("ACCOUNT $admin REPORT_DECIDED {reviewed_at,status}"), jdbc.auditOf(onDirectory))
            // The earlier purge of the masking stays the time of the purge.
            assertEquals(
                TEST_NOW,
                jdbc.queryForObject("SELECT purged_at FROM report WHERE id = ?", Timestamp::class.java, masked)?.toInstant(),
            )
            // Deciding masks and withdraws nothing.
            assertEquals("PUBLISHED", jdbc.queryForObject("SELECT status FROM announcement WHERE id = ?", String::class.java, announcement))
        }

        @Test
        fun `F3 a second decision is a 409, an unknown report a 404, a status other than ACCEPTED or REJECTED a 400`() {
            decide(onAnnouncement, "REJECTED").andExpect { status { isOk() } }
            decide(onAnnouncement, "ACCEPTED").andExpect {
                status { isConflict() }
                jsonPath("$.detail") { value(REPORT_ALREADY_DECIDED) }
            }
            decide(UUID.randomUUID(), "ACCEPTED").andExpect { status { isNotFound() } }
            listOf("""{"status": "PENDING"}""", """{"status": 1}""", """{}""", """{"status": null}""").forEach { body ->
                decision(onDirectory, body).andExpect {
                    status { isBadRequest() }
                    jsonPath("$.errors[0].parameter") { value("status") }
                }
            }
            decision(onDirectory, """{"status": "ACCEPTED", "comment": "Fictif"}""").andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].parameter") { value("comment") }
            }
            decision(onDirectory, "{").andExpect { status { isBadRequest() } }
            assertEquals("PENDING", jdbc.queryForObject("SELECT status FROM report WHERE id = ?", String::class.java, onDirectory))
            assertEquals(
                "ReportDecisionRequest(status=ACCEPTED)",
                jsonMapper.readValue("""{"status": "ACCEPTED"}""", ReportDecisionRequest::class.java).toString(),
            )
        }

        @Test
        fun `M2-14 erasing a comment answers 204, then 204 again, audited once, and 404 for an unknown report`() {
            erase(onDirectory).andExpect { status { isNoContent() } }
            erase(onDirectory).andExpect { status { isNoContent() } }
            erase(masked).andExpect { status { isNoContent() } }
            erase(UUID.randomUUID()).andExpect { status { isNotFound() } }

            val row = jdbc.queryForMap("SELECT comment, purged_at, status FROM report WHERE id = ?", onDirectory)
            assertNull(row["comment"])
            assertEquals(TEST_NOW, (row["purged_at"] as Timestamp).toInstant())
            assertEquals("PENDING", row["status"])
            assertEquals(listOf("ACCOUNT $admin REPORT_COMMENT_ERASED {comment,purged_at}"), jdbc.auditOf(onDirectory))
            assertEquals(emptyList(), jdbc.auditOf(masked))
        }

        @Test
        fun `M2-15 the reports are for the team only, and their comment never in a notification`() {
            mockMvc.get(PATH) { header(HttpHeaders.AUTHORIZATION, TestIdToken(uid = "test-uid-reports-nobody").bearer()) }.andExpect {
                status { isForbidden() }
            }
            assertEquals(
                0,
                jdbc.queryForObject("SELECT count(*) FROM internal_notification WHERE announcement_id = ?", Int::class.java, announcement),
            )
        }

        private fun insertDirectoryReport(
            organizationId: UUID,
            createdAt: Instant,
        ): UUID =
            JdbcClient
                .create(jdbc)
                .sql(
                    """
                    INSERT INTO report (organization_id, type, comment, created_at, expires_at)
                    VALUES (:organizationId, 'CLOSED', :comment, :createdAt, :expiresAt) RETURNING id
                    """,
                ).param("organizationId", organizationId)
                .param("comment", SECRET_COMMENT)
                .param("createdAt", createdAt.atOffset(ZoneOffset.UTC))
                .param("expiresAt", createdAt.plus(ReportService.DIRECTORY_RETENTION).atOffset(ZoneOffset.UTC))
                .query(UUID::class.java)
                .single()

        private fun MockHttpServletRequestDsl.auth() {
            header(HttpHeaders.AUTHORIZATION, TestIdToken(uid = ADMIN_UID).bearer())
        }

        private fun list(vararg params: Pair<String, String>): ResultActionsDsl =
            mockMvc.get(PATH) {
                auth()
                params.forEach { (name, value) -> param(name, value) }
            }

        private fun decide(
            id: UUID,
            status: String,
        ): ResultActionsDsl = decision(id, """{"status": "$status"}""")

        private fun decision(
            id: UUID,
            body: String,
        ): ResultActionsDsl =
            mockMvc.post("$PATH/$id/decision") {
                auth()
                contentType = MediaType.APPLICATION_JSON
                content = body
            }

        private fun erase(id: UUID): ResultActionsDsl = mockMvc.delete("$PATH/$id/comment") { auth() }

        private fun page(result: ResultActionsDsl): JsonNode =
            jsonMapper.readTree(
                result
                    .andExpect { status { isOk() } }
                    .andReturn()
                    .response.contentAsString,
            )

        private fun mineIds(): Set<String> = setOf("$onAnnouncement", "$masked", "$onDirectory")

        /** The reports of this test in [data], in their order. */
        private fun mine(data: JsonNode): List<JsonNode> = data.values().filter { id(it) in mineIds() }

        /** The ids of the reports of this test on the page that [result] answered, in their order. */
        private fun ids(result: ResultActionsDsl): List<String> = mine(page(result)["data"]).map(::id)

        private fun id(node: JsonNode): String = node["id"].asString()

        private companion object {
            const val PATH = "/api/v1/admin/reports"
            const val ADMIN_UID = "test-uid-reports-admin"
            val END: Instant = Instant.parse("2026-11-09T23:00:00Z")
        }
    }
