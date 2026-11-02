package be.mazipro.janaza.announcement

import be.mazipro.janaza.MutableClock
import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.TEST_NOW
import be.mazipro.janaza.TestIdToken
import be.mazipro.janaza.account.AccountRepository
import be.mazipro.janaza.announcement.lifecycle.AnnouncementRepository
import be.mazipro.janaza.announcement.lifecycle.AnnouncementTransitions
import be.mazipro.janaza.api.GoneException
import be.mazipro.janaza.api.NotFoundException
import be.mazipro.janaza.expireInSql
import be.mazipro.janaza.insertAccount
import be.mazipro.janaza.insertAnnouncement
import be.mazipro.janaza.insertCemetery
import be.mazipro.janaza.insertDraftAnnouncement
import be.mazipro.janaza.insertOrganization
import be.mazipro.janaza.insertPublisher
import be.mazipro.janaza.publisher.PublisherRepository
import be.mazipro.janaza.report.ReportRateLimiter
import be.mazipro.janaza.security.InternalToken
import be.mazipro.janaza.security.SecurityConfiguration
import be.mazipro.janaza.withdrawInSql
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.json.JsonMapper
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull

/**
 * The page of an announcement for the public pages (ADR 0005, points 2 and 3; M2-21 spec, sections 4 and 10): the
 * internal token, the name until name_expires_at to the second whatever the hourly job did, 410 for a withdrawal before
 * the end, and one identical 404 for everything else. The clock is fixed on 2026-11-02T08:00:00Z; every test is rolled
 * back.
 */
@Transactional
class InternalAnnouncementPageApiTests
    @Autowired
    constructor(
        private val mockMvc: MockMvc,
        private val jdbc: JdbcTemplate,
        private val jsonMapper: JsonMapper,
        private val rateLimiter: ReportRateLimiter,
        private val accounts: AccountRepository,
        private val publishers: PublisherRepository,
        private val announcements: AnnouncementRepository,
        private val reads: AnnouncementReadRepository,
        private val transitions: AnnouncementTransitions,
    ) : PostgisIntegrationTest() {
        private lateinit var mosque: UUID
        private lateinit var publisher: UUID
        private lateinit var announcement: UUID

        @BeforeEach
        fun givenANamedAnnouncementOfAFuneralHome() {
            rateLimiter.reset()
            mosque = jdbc.insertOrganization("Fictif Mosquée de la page", lat = 50.85, lon = 4.35)
            val funeralHome = jdbc.insertOrganization("Fictif Pompes funèbres de la page", type = "FUNERAL_HOME")
            jdbc.insertOrganization("Fictif Intercommunale de la page", type = "INTERCOMMUNALE", contentKey = "fictif-intercommunale-page")
            jdbc.insertCemetery("cimetiere-fictif-page", "Fictif Cimetière de la page", "fictif-intercommunale-page")
            publisher =
                jdbc.insertPublisher(
                    funeralHome,
                    organizationType = "FUNERAL_HOME",
                    accountId = jdbc.insertAccount(UID),
                    testAnnouncementAt = TEST_NOW,
                    trustedAt = TEST_NOW,
                )
            announcement =
                jdbc.insertAnnouncement(
                    funeralHome,
                    publisher,
                    SHORT_ID,
                    organizationType = "FUNERAL_HOME",
                    mosqueId = mosque,
                    prayerDate = PRAYER_DATE,
                    estimatedTime = LocalTime.of(13, 30),
                    burialKind = "CEMETERY",
                    cemeteryKey = "cimetiere-fictif-page",
                    ceremonyLanguage = "ar",
                    deceasedDisplay = NAME,
                )
        }

        @Test
        fun `ADR 0005 the page of a live announcement, with the name, never its id, short id nor publisher, and no-store`() {
            val body =
                page(SHORT_ID)
                    .apply {
                        assertEquals(200, status)
                        assertEquals(NO_STORE, getHeader(HttpHeaders.CACHE_CONTROL))
                        assertEquals("noindex", getHeader(SecurityConfiguration.ROBOTS_HEADER))
                    }.contentAsString
            val page = jsonMapper.readTree(body)

            assertEquals(
                setOf(
                    "deceasedName",
                    "gender",
                    "mosque",
                    "prayerDate",
                    "prayer",
                    "estimatedTime",
                    "burial",
                    "ceremonyLanguage",
                    "nameVisibleUntil",
                    "expiresAt",
                    "corrected",
                ),
                page.propertyNames().toSet(),
            )
            // M3: whether it was corrected, never when.
            assertFalse(page["corrected"].asBoolean())
            assertEquals(NAME, page["deceasedName"].asString())
            assertEquals("MALE", page["gender"].asString())
            assertEquals(setOf("id", "name", "address", "location"), page["mosque"].propertyNames().toSet())
            assertEquals("$mosque", page["mosque"]["id"].asString())
            assertEquals(50.85, page["mosque"]["location"]["lat"].asDouble(), 1e-9)
            assertEquals("2026-11-03", page["prayerDate"].asString())
            assertEquals("13:30", page["estimatedTime"].asString())
            assertEquals("CEMETERY", page["burial"]["kind"].asString())
            assertEquals("Fictif Cimetière de la page", page["burial"]["cemetery"]["name"].asString())
            assertEquals("ar", page["ceremonyLanguage"].asString())
            assertEquals("2026-11-04T23:00:00Z", page["nameVisibleUntil"].asString())
            assertEquals("2026-11-09T23:00:00Z", page["expiresAt"].asString())
            listOf("$announcement", SHORT_ID, "$publisher").forEach { assertFalse(it in body, it) }
        }

        @Test
        fun `ADR 0003 the name until name_expires_at minus a second, null at it even before the job, then until the end`() {
            val clock = MutableClock(NAME_END.minusSeconds(1))
            val service = service(clock)
            assertEquals(NAME, service.page(SHORT_ID).deceasedName)

            clock.now = NAME_END
            assertNull(service.page(SHORT_ID).deceasedName)
            assertEquals(
                NAME,
                jdbc.queryForObject("SELECT deceased_display FROM announcement WHERE id = ?", String::class.java, announcement),
            )

            clock.now = END.minusSeconds(1)
            assertNull(service.page(SHORT_ID).deceasedName)
            clock.now = END
            assertFailsWith<NotFoundException> { service.page(SHORT_ID) }
        }

        @Test
        fun `ADR 0005 a withdrawn announcement is gone until its end, then not found`() {
            jdbc.withdrawInSql(announcement)

            val gone = page(SHORT_ID)
            assertEquals(410, gone.status)
            val problem = jsonMapper.readTree(gone.contentAsString)
            assertEquals("/problems/gone", problem["type"].asString())
            assertEquals("Gone", problem["title"].asString())
            assertEquals(ANNOUNCEMENT_WITHDRAWN, problem["detail"].asString())
            assertEquals(NO_STORE, gone.getHeader(HttpHeaders.CACHE_CONTROL))
            assertFalse(NAME in gone.contentAsString)

            val clock = MutableClock(END.minusSeconds(1))
            assertFailsWith<GoneException> { service(clock).page(SHORT_ID) }
            clock.now = END
            assertFailsWith<NotFoundException> { service(clock).page(SHORT_ID) }
        }

        @Test
        fun `ADR 0005 a draft, an expired announcement, an unknown or malformed short id and no token get one identical 404`() {
            jdbc.insertDraftAnnouncement(mosque, "Brouillon1")
            val expired =
                jdbc.insertAnnouncement(
                    mosque,
                    null,
                    "PageExpire",
                    prayerDate = LocalDate.of(2026, 10, 25),
                    createdAt = TEST_NOW.minusSeconds(10 * 86_400),
                    token = "Fictif0Token0Page00001",
                )
            jdbc.expireInSql(expired)
            // Published, but past its end: the job has not run yet.
            jdbc.insertAnnouncement(
                mosque,
                null,
                "PageFinie1",
                prayerDate = LocalDate.of(2026, 10, 26),
                createdAt = TEST_NOW.minusSeconds(10 * 86_400),
                token = "Fictif0Token0Page00002",
            )
            val reference = unknownRoute()

            val answers =
                listOf("Brouillon1", "PageExpire", "PageFinie1", "Inconnu001", "court", "Pas-valide", "AbCdEfGhIjK").map(::page) +
                    page(SHORT_ID, internalToken = null) + page(SHORT_ID, internalToken = INTERNAL_TOKEN.dropLast(1) + "X")

            answers.forEach { response ->
                assertEquals(404, response.status, response.contentAsString)
                assertEquals(withoutInstance(reference.contentAsString), withoutInstance(response.contentAsString))
                assertEquals(headers(reference), headers(response))
            }
        }

        @Test
        fun `ADR 0003 after a NAME_WITHOUT_CONSENT report, the page shows no name at once`() {
            mockMvc
                .post("/api/v1/reports") {
                    contentType = MediaType.APPLICATION_JSON
                    content = """{"announcementShortId": "$SHORT_ID", "type": "NAME_WITHOUT_CONSENT"}"""
                }.andExpect { status { isCreated() } }

            val page = jsonMapper.readTree(page(SHORT_ID).contentAsString)

            assertEquals(true, page["deceasedName"].isNull)
        }

        private fun service(clock: MutableClock) = AnnouncementReadService(accounts, publishers, announcements, reads, transitions, clock)

        private fun page(
            shortId: String,
            internalToken: String? = INTERNAL_TOKEN,
        ): MockHttpServletResponse =
            mockMvc
                .get("/api/v1/internal/announcements/$shortId") { internalToken?.let { header(InternalToken.HEADER, it) } }
                .andReturn()
                .response

        /** The 404 of a route that does not exist, to an authenticated request. */
        private fun unknownRoute(): MockHttpServletResponse =
            mockMvc
                .get("/api/v1/no-such-route") { header(HttpHeaders.AUTHORIZATION, TestIdToken(uid = UID).bearer()) }
                .andReturn()
                .response

        private fun withoutInstance(body: String): String = body.replace(Regex("\"instance\":\"[^\"]*\""), "\"instance\":\"\"")

        /** The response headers but the length of the body. */
        private fun headers(response: MockHttpServletResponse): Map<String, List<String>> =
            (response.headerNames - HttpHeaders.CONTENT_LENGTH).associateWith { response.getHeaderValues(it).map(Any::toString) }

        private companion object {
            const val UID = "test-uid-announcement-page"
            const val SHORT_ID = "PageLue001"
            const val NAME = "Fictif Page-Secrete"
            const val NO_STORE = "no-cache, no-store, max-age=0, must-revalidate"

            /** The internal token of the tests (build.gradle.kts). */
            const val INTERNAL_TOKEN = "test-only-internal-token-0123456789abcdef"
            val PRAYER_DATE: LocalDate = LocalDate.of(2026, 11, 3)
            val NAME_END: Instant = Instant.parse("2026-11-04T23:00:00Z")
            val END: Instant = Instant.parse("2026-11-09T23:00:00Z")
        }
    }
