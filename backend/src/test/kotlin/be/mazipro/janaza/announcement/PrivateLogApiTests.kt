package be.mazipro.janaza.announcement

import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.TEST_NOW
import be.mazipro.janaza.TestIdToken
import be.mazipro.janaza.insertAccount
import be.mazipro.janaza.insertAnnouncement
import be.mazipro.janaza.insertOrganization
import be.mazipro.janaza.insertPublisher
import be.mazipro.janaza.notification.InternalNotificationKind
import be.mazipro.janaza.notification.InternalNotifications
import be.mazipro.janaza.notification.NotificationAudience
import be.mazipro.janaza.withdrawInSql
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
import java.time.LocalDate
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The private log of a publisher (C5, N5; M2-21 spec, sections 5 and 10; privacy review of the sprint 3 specs, P6): the
 * announcements of its organizations by announcement.organization_id, never by mosque_id, every status, purged rows without
 * name; never the withdrawal link. The clock is fixed on 2026-11-02T08:00:00Z; every test is rolled back.
 */
@Transactional
class PrivateLogApiTests
    @Autowired
    constructor(
        private val mockMvc: MockMvc,
        private val jdbc: JdbcTemplate,
        private val jsonMapper: JsonMapper,
        private val notifications: InternalNotifications,
    ) : PostgisIntegrationTest() {
        private lateinit var mosque: UUID
        private lateinit var funeralHome: UUID
        private lateinit var named: UUID
        private lateinit var withdrawn: UUID
        private lateinit var ofTheFuneralHome: UUID

        @BeforeEach
        fun givenAMosqueAndAFuneralHomeThatPublishesForIt() {
            mosque = jdbc.insertOrganization("Fictif Mosquée du journal")
            funeralHome = jdbc.insertOrganization("Fictif Pompes funèbres du journal", type = "FUNERAL_HOME")
            val mosquePublisher =
                jdbc.insertPublisher(
                    mosque,
                    accountId = jdbc.insertAccount(MOSQUE_UID),
                    testAnnouncementAt = TEST_NOW,
                    trustedAt = TEST_NOW,
                )
            val funeralPublisher =
                jdbc.insertPublisher(
                    funeralHome,
                    organizationType = "FUNERAL_HOME",
                    accountId = jdbc.insertAccount(FUNERAL_UID),
                    testAnnouncementAt = TEST_NOW,
                    trustedAt = TEST_NOW,
                )
            named =
                jdbc.insertAnnouncement(
                    mosque,
                    mosquePublisher,
                    "JournalNom",
                    prayerDate = LocalDate.of(2026, 11, 4),
                    deceasedDisplay = NAME,
                )
            withdrawn =
                jdbc.insertAnnouncement(
                    mosque,
                    mosquePublisher,
                    "JournalRet",
                    prayerDate = LocalDate.of(2026, 11, 3),
                    deceasedDisplay = "Fictif Journal-Retire",
                    token = "Fictif0Token0Journal01",
                )
            jdbc.withdrawInSql(withdrawn)
            // A funeral home publishes for the prayer at the mosque (P6).
            ofTheFuneralHome =
                jdbc.insertAnnouncement(
                    funeralHome,
                    funeralPublisher,
                    "JournalPom",
                    organizationType = "FUNERAL_HOME",
                    mosqueId = mosque,
                    deceasedDisplay = "Fictif Journal-Pompes",
                    token = "Fictif0Token0Journal02",
                )
        }

        @Test
        fun `C5 the log lists every status, the purged row without name nor details, by prayer date descending, never the link`() {
            val body =
                list(MOSQUE_UID)
                    .andExpect { status { isOk() } }
                    .andReturn()
                    .response.contentAsString
            val data = jsonMapper.readTree(body)["data"]

            assertEquals(listOf("$named", "$withdrawn"), data.values().map { it["id"].asString() })
            assertEquals(NAME, data[0]["deceasedName"].asString())
            val purged = data[1]
            assertEquals("WITHDRAWN", purged["status"].asString())
            assertTrue(purged["deceasedName"].isNull)
            assertTrue(purged["gender"].isNull)
            assertEquals("2026-11-03", purged["prayerDate"].asString())
            assertEquals("DHUHR", purged["prayer"].asString())
            assertEquals("Fictif Mosquée du journal", purged["mosque"]["name"].asString())
            assertEquals("UNKNOWN", purged["burial"]["kind"].asString())
            assertFalse("Fictif Journal-Retire" in body)
            assertFalse("withdrawalUrl" in body || "/retrait/" in body, body)
        }

        @Test
        fun `P6 the mosque never sees what a funeral home published for its prayer, in its log, its detail nor its notifications`() {
            notifications.record(
                InternalNotificationKind.ANNOUNCEMENT_WITHDRAWN,
                ofTheFuneralHome,
                null,
                listOf(NotificationAudience.Organization(funeralHome)),
                TEST_NOW,
            )
            val mosqueBody = list(MOSQUE_UID).andReturn().response.contentAsString

            assertFalse("$ofTheFuneralHome" in mosqueBody || "Fictif Journal-Pompes" in mosqueBody, mosqueBody)
            detail(MOSQUE_UID, ofTheFuneralHome).andExpect {
                status { isNotFound() }
                jsonPath("$.detail") { value("No announcement has this id") }
            }
            val notification =
                jdbc.queryForObject(
                    "SELECT id FROM internal_notification WHERE announcement_id = ?",
                    UUID::class.java,
                    ofTheFuneralHome,
                )
            val inbox = get(MOSQUE_UID, "/api/v1/publisher/notifications").andReturn().response.contentAsString
            assertFalse("$ofTheFuneralHome" in inbox, inbox)
            post(MOSQUE_UID, "/api/v1/publisher/notifications/$notification/read").andExpect { status { isNotFound() } }
            // The funeral home sees it.
            assertEquals(listOf("$ofTheFuneralHome"), ids(list(FUNERAL_UID)))
            detail(FUNERAL_UID, ofTheFuneralHome).andExpect {
                status { isOk() }
                jsonPath("$.deceasedName") { value("Fictif Journal-Pompes") }
            }
            assertTrue("$ofTheFuneralHome" in get(FUNERAL_UID, "/api/v1/publisher/notifications").andReturn().response.contentAsString)
            post(FUNERAL_UID, "/api/v1/publisher/notifications/$notification/read").andExpect { status { isNoContent() } }
        }

        @Test
        fun `C5 the filters, a page at a time, another organization an empty list, an unknown id 404`() {
            assertEquals(listOf("$withdrawn"), ids(list(MOSQUE_UID, "status" to "WITHDRAWN")))
            assertEquals(listOf("$named", "$withdrawn"), ids(list(MOSQUE_UID, "organizationId" to "$mosque")))
            assertEquals(emptyList(), ids(list(MOSQUE_UID, "organizationId" to "$funeralHome")))
            val first = page(list(MOSQUE_UID, "limit" to "1"))
            assertEquals(listOf("$named"), first["data"].values().map { it["id"].asString() })
            assertTrue(first["pagination"]["hasMore"].asBoolean())
            val second = page(list(MOSQUE_UID, "limit" to "1", "cursor" to first["pagination"]["nextCursor"].asString()))
            assertEquals(listOf("$withdrawn"), second["data"].values().map { it["id"].asString() })
            assertFalse(second["pagination"]["hasMore"].asBoolean())
            list(MOSQUE_UID, "limit" to "0", "cursor" to "x").andExpect {
                status { isBadRequest() }
                jsonPath("$.errors.length()") { value(2) }
                jsonPath("$.errors[0].parameter") { value("limit") }
                jsonPath("$.errors[1].parameter") { value("cursor") }
            }
            list(MOSQUE_UID, "status" to "GONE").andExpect { status { isBadRequest() } }
            detail(MOSQUE_UID, UUID.randomUUID()).andExpect { status { isNotFound() } }
            detail(MOSQUE_UID, named).andExpect {
                status { isOk() }
                jsonPath("$.shortId") { value("JournalNom") }
                header { string(HttpHeaders.CACHE_CONTROL, "no-cache, no-store, max-age=0, must-revalidate") }
            }
        }

        @Test
        fun `M2-15 an account without an active publisher row gets 403`() {
            jdbc.insertAccount(NOBODY_UID)

            list(NOBODY_UID).andExpect { status { isForbidden() } }
        }

        private fun list(
            uid: String,
            vararg params: Pair<String, String>,
        ): ResultActionsDsl =
            mockMvc.get(PATH) {
                header(HttpHeaders.AUTHORIZATION, TestIdToken(uid = uid).bearer())
                params.forEach { (name, value) -> param(name, value) }
            }

        private fun detail(
            uid: String,
            id: UUID,
        ): ResultActionsDsl = get(uid, "$PATH/$id")

        private fun get(
            uid: String,
            path: String,
        ): ResultActionsDsl = mockMvc.get(path) { header(HttpHeaders.AUTHORIZATION, TestIdToken(uid = uid).bearer()) }

        private fun post(
            uid: String,
            path: String,
        ): ResultActionsDsl = mockMvc.post(path) { header(HttpHeaders.AUTHORIZATION, TestIdToken(uid = uid).bearer()) }

        private fun page(result: ResultActionsDsl): JsonNode =
            jsonMapper.readTree(
                result
                    .andExpect { status { isOk() } }
                    .andReturn()
                    .response.contentAsString,
            )

        private fun ids(result: ResultActionsDsl): List<String> = page(result)["data"].values().map { it["id"].asString() }

        private companion object {
            const val PATH = "/api/v1/publisher/announcements"
            const val MOSQUE_UID = "test-uid-log-mosque"
            const val FUNERAL_UID = "test-uid-log-funeral-home"
            const val NOBODY_UID = "test-uid-log-nobody"
            const val NAME = "Fictif Journal-Nomme"
        }
    }
