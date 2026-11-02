package be.mazipro.janaza.notification

import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.TEST_NOW
import be.mazipro.janaza.TestIdToken
import be.mazipro.janaza.insertAccount
import be.mazipro.janaza.insertAnnouncement
import be.mazipro.janaza.insertAnnouncementReport
import be.mazipro.janaza.insertOrganization
import be.mazipro.janaza.insertPublisher
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpHeaders
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The internal notifications as the team and the publishers read them (C6, N9; M2-21 spec, sections 8 and 10; privacy
 * review of the sprint 3 specs, P6): identifiers only, never a name nor a comment; a publisher reads those of its
 * organizations, and gets 404 on any other. The clock is fixed on 2026-11-02T08:00:00Z; every test is rolled back.
 */
@Transactional
class NotificationInboxApiTests
    @Autowired
    constructor(
        private val mockMvc: MockMvc,
        private val jdbc: JdbcTemplate,
        private val jsonMapper: JsonMapper,
        private val notifications: InternalNotifications,
    ) : PostgisIntegrationTest() {
        private lateinit var mosque: UUID
        private lateinit var other: UUID
        private lateinit var announcement: UUID
        private lateinit var report: UUID

        @BeforeEach
        fun givenNotificationsOfTwoOrganizations() {
            jdbc.insertAccount(ADMIN_UID, admin = true)
            mosque = jdbc.insertOrganization("Fictif Mosquée des notifications")
            other = jdbc.insertOrganization("Fictif Autre mosquée des notifications")
            jdbc.insertPublisher(mosque, accountId = jdbc.insertAccount(MOSQUE_UID), testAnnouncementAt = TEST_NOW, trustedAt = TEST_NOW)
            jdbc.insertPublisher(other, accountId = jdbc.insertAccount(OTHER_UID), testAnnouncementAt = TEST_NOW, trustedAt = TEST_NOW)
            announcement = jdbc.insertAnnouncement(mosque, null, "Notifie001", deceasedDisplay = NAME)
            report = jdbc.insertAnnouncementReport(announcement, Instant.parse("2026-11-09T23:00:00Z"))
            val both = listOf(NotificationAudience.Team, NotificationAudience.Organization(mosque))
            notifications.record(
                InternalNotificationKind.ANNOUNCEMENT_REPORTED,
                announcement,
                report,
                listOf(NotificationAudience.Team),
                TEST_NOW,
            )
            notifications.record(InternalNotificationKind.ANNOUNCEMENT_WITHDRAWN, announcement, null, both, TEST_NOW.plusSeconds(1))
        }

        @Test
        fun `N9 the team reads its notifications newest first, with the report, never a name nor a comment`() {
            val body =
                list(ADMIN_UID, TEAM)
                    .andExpect { status { isOk() } }
                    .andReturn()
                    .response.contentAsString
            val mine = mine(jsonMapper.readTree(body))

            assertEquals(listOf("ANNOUNCEMENT_WITHDRAWN", "ANNOUNCEMENT_REPORTED"), mine.map { it["kind"].asString() })
            mine.forEach {
                assertEquals(
                    setOf("id", "kind", "createdAt", "readAt", "announcement", "reportId"),
                    it.propertyNames().toSet(),
                )
            }
            assertEquals("$report", mine[1]["reportId"].asString())
            assertTrue(mine[0]["reportId"].isNull)
            val summary = mine[0]["announcement"]
            assertEquals(setOf("id", "shortId", "mosque", "prayerDate", "prayer", "status"), summary.propertyNames().toSet())
            assertEquals("Notifie001", summary["shortId"].asString())
            assertEquals("Fictif Mosquée des notifications", summary["mosque"]["name"].asString())
            assertFalse(NAME in body || "Fictif-Commentaire-Secret" in body, body)
        }

        @Test
        fun `P6 a publisher reads the notifications of its organizations only, without reportId, and 404 on any other`() {
            val mosqueInbox = mine(page(list(MOSQUE_UID, PUBLISHER)))
            assertEquals(listOf("ANNOUNCEMENT_WITHDRAWN"), mosqueInbox.map { it["kind"].asString() })
            assertEquals(setOf("id", "kind", "createdAt", "readAt", "announcement"), mosqueInbox[0].propertyNames().toSet())
            assertEquals(emptyList(), mine(page(list(OTHER_UID, PUBLISHER))))

            val ofTheMosque = mosqueInbox[0]["id"].asString()
            read(OTHER_UID, PUBLISHER, ofTheMosque).andExpect { status { isNotFound() } }
            val ofTheTeam = id("ANNOUNCEMENT_REPORTED", "TEAM")
            read(MOSQUE_UID, PUBLISHER, ofTheTeam).andExpect { status { isNotFound() } }
            read(ADMIN_UID, TEAM, id("ANNOUNCEMENT_WITHDRAWN", "ORGANIZATION")).andExpect { status { isNotFound() } }
            read(MOSQUE_UID, PUBLISHER, "${UUID.randomUUID()}").andExpect { status { isNotFound() } }
        }

        @Test
        fun `M2-21 marking read answers 204, again 204 without change, and unread filters`() {
            val notification = id("ANNOUNCEMENT_WITHDRAWN", "ORGANIZATION")

            read(MOSQUE_UID, PUBLISHER, notification).andExpect {
                status { isNoContent() }
                content { string("") }
            }
            // Never before its creation: the notification was written a second after the fixed clock.
            val readAt =
                jdbc.queryForObject(
                    "SELECT read_at FROM internal_notification WHERE id = ?",
                    Timestamp::class.java,
                    UUID.fromString(notification),
                )
            assertEquals(TEST_NOW.plusSeconds(1), readAt?.toInstant())
            read(MOSQUE_UID, PUBLISHER, notification).andExpect { status { isNoContent() } }

            assertEquals(emptyList(), mine(page(list(MOSQUE_UID, PUBLISHER, "unread" to "true"))))
            assertEquals(1, mine(page(list(MOSQUE_UID, PUBLISHER, "unread" to "false"))).size)
            assertEquals(2, mine(page(list(ADMIN_UID, TEAM, "unread" to "true"))).size)
            read(ADMIN_UID, TEAM, id("ANNOUNCEMENT_REPORTED", "TEAM")).andExpect { status { isNoContent() } }
            assertEquals(1, mine(page(list(ADMIN_UID, TEAM, "unread" to "true"))).size)
        }

        @Test
        fun `M2-21 the team's notifications a page at a time, and invalid parameters reported together`() {
            val first = page(list(ADMIN_UID, TEAM, "limit" to "1"))
            assertEquals(1, first["data"].size())
            assertTrue(first["pagination"]["hasMore"].asBoolean())
            val second = page(list(ADMIN_UID, TEAM, "limit" to "1", "cursor" to first["pagination"]["nextCursor"].asString()))
            assertFalse(first["data"][0]["id"].asString() == second["data"][0]["id"].asString())
            list(ADMIN_UID, TEAM, "limit" to "0", "cursor" to "x").andExpect {
                status { isBadRequest() }
                jsonPath("$.errors.length()") { value(2) }
            }
            list(MOSQUE_UID, PUBLISHER, "unread" to "maybe").andExpect { status { isBadRequest() } }
            list(MOSQUE_UID, TEAM).andExpect { status { isForbidden() } }
        }

        /** The id of the notification of [kind] for [audience] on the announcement of the test. */
        private fun id(
            kind: String,
            audience: String,
        ): String =
            jdbc
                .queryForObject(
                    "SELECT id FROM internal_notification WHERE announcement_id = ? AND kind = ? AND audience = ?",
                    UUID::class.java,
                    announcement,
                    kind,
                    audience,
                ).toString()

        private fun list(
            uid: String,
            path: String,
            vararg params: Pair<String, String>,
        ): ResultActionsDsl =
            mockMvc.get(path) {
                header(HttpHeaders.AUTHORIZATION, TestIdToken(uid = uid).bearer())
                params.forEach { (name, value) -> param(name, value) }
            }

        private fun read(
            uid: String,
            path: String,
            id: String,
        ): ResultActionsDsl = mockMvc.post("$path/$id/read") { header(HttpHeaders.AUTHORIZATION, TestIdToken(uid = uid).bearer()) }

        private fun page(result: ResultActionsDsl): JsonNode =
            jsonMapper.readTree(
                result
                    .andExpect { status { isOk() } }
                    .andReturn()
                    .response.contentAsString,
            )

        /** The notifications of the announcement of this test, in their order: the database may hold others. */
        private fun mine(page: JsonNode): List<JsonNode> =
            page["data"].values().filter { it["announcement"]["id"].asString() == "$announcement" }

        private companion object {
            const val TEAM = "/api/v1/admin/notifications"
            const val PUBLISHER = "/api/v1/publisher/notifications"
            const val ADMIN_UID = "test-uid-inbox-admin"
            const val MOSQUE_UID = "test-uid-inbox-mosque"
            const val OTHER_UID = "test-uid-inbox-other"
            const val NAME = "Fictif Notification"
        }
    }
