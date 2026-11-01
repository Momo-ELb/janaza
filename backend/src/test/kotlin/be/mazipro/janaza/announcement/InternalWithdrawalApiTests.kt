package be.mazipro.janaza.announcement

import be.mazipro.janaza.FIXTURE_WITHDRAWAL_TOKEN
import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.TEST_NOW
import be.mazipro.janaza.TestIdToken
import be.mazipro.janaza.announcement.lifecycle.AnnouncementEvent
import be.mazipro.janaza.auditOf
import be.mazipro.janaza.insertAccount
import be.mazipro.janaza.insertAnnouncement
import be.mazipro.janaza.insertAnnouncementReport
import be.mazipro.janaza.insertOrganization
import be.mazipro.janaza.insertPublisher
import be.mazipro.janaza.notifications
import be.mazipro.janaza.security.InternalToken
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.MockHttpServletRequestDsl
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.sql.Timestamp
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The family's withdrawal link on the internal routes (C6, N9; ADR 0005, points 2 and 3; M2-19 spec, sections 7 and 8;
 * privacy review of the sprint 3 specs, P5): the internal token in a header, the token of the link in the body; the
 * preview changes nothing, the withdrawal purges at once; every failure is the 404 of an unknown route. The clock is fixed
 * on 2026-11-02T08:00:00Z; every test is rolled back.
 */
@Transactional
@RecordApplicationEvents
class InternalWithdrawalApiTests
    @Autowired
    constructor(
        private val mockMvc: MockMvc,
        private val jdbc: JdbcTemplate,
        private val jsonMapper: JsonMapper,
    ) : PostgisIntegrationTest() {
        @Autowired
        private lateinit var events: ApplicationEvents

        private lateinit var mosque: UUID
        private lateinit var funeralHome: UUID
        private lateinit var announcement: UUID

        @BeforeEach
        fun givenAnAnnouncementOfAFuneralHome() {
            mosque = jdbc.insertOrganization("Fictif Mosquée du lien")
            funeralHome = jdbc.insertOrganization("Fictif Pompes funèbres du lien", type = "FUNERAL_HOME")
            val publisher =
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
                    "LienRetrai",
                    organizationType = "FUNERAL_HOME",
                    mosqueId = mosque,
                    estimatedTime = LocalTime.of(13, 30),
                    gender = "FEMALE",
                    deceasedDisplay = NAME,
                )
        }

        @Test
        fun `C6 ADR 0005 the preview shows the mosque, the date, the prayer and the time, never the name, and changes nothing`() {
            val before = row()

            val body =
                preview(FIXTURE_WITHDRAWAL_TOKEN)
                    .andExpect {
                        status { isOk() }
                        header { string(HttpHeaders.CACHE_CONTROL, NO_STORE) }
                        jsonPath("$.mosque.name") { value("Fictif Mosquée du lien") }
                        jsonPath("$.mosque.address") { value("Rue Fictive 1, 1000 Bruxelles") }
                        jsonPath("$.prayerDate") { value("2026-11-03") }
                        jsonPath("$.prayer") { value("DHUHR") }
                        jsonPath("$.estimatedTime") { value("13:30") }
                    }.andReturn()
                    .response.contentAsString

            assertEquals(setOf("mosque", "prayerDate", "prayer", "estimatedTime"), jsonMapper.readTree(body).propertyNames().toSet())
            assertEquals(setOf("name", "address"), jsonMapper.readTree(body)["mosque"].propertyNames().toSet())
            assertFalse(NAME in body || "FEMALE" in body || announcement.toString() in body, body)
            assertEquals(before, row())
            assertEquals(emptyList(), jdbc.auditOf(announcement))
        }

        @Test
        fun `C6 N9 the relative withdraws with 204, purged with the token and the comments, both told, then 404`() {
            val report = jdbc.insertAnnouncementReport(announcement, expiresAt())

            withdraw(FIXTURE_WITHDRAWAL_TOKEN).andExpect {
                status { isNoContent() }
                content { string("") }
            }

            val withdrawn =
                jdbc.queryForMap(
                    "SELECT status, withdrawn_by, deceased_display, withdrawal_token_hash FROM announcement WHERE id = ?",
                    announcement,
                )
            assertEquals(
                mapOf<String, Any?>(
                    "status" to "WITHDRAWN",
                    "withdrawn_by" to "RELATIVE",
                    "deceased_display" to null,
                    "withdrawal_token_hash" to null,
                ),
                withdrawn,
            )
            assertEquals(null, jdbc.queryForObject("SELECT comment FROM report WHERE id = ?", String::class.java, report))
            assertEquals(
                listOf("TEAM null ANNOUNCEMENT_WITHDRAWN null", "ORGANIZATION $funeralHome ANNOUNCEMENT_WITHDRAWN null"),
                jdbc.notifications(announcement),
            )
            assertTrue(jdbc.auditOf(announcement).single().startsWith("RELATIVE_LINK null ANNOUNCEMENT_WITHDRAWN "))
            assertEquals(listOf(AnnouncementEvent.Withdrawn(announcement)), events.stream(AnnouncementEvent::class.java).toList())
            withdraw(FIXTURE_WITHDRAWAL_TOKEN).andExpect { status { isNotFound() } }
            preview(FIXTURE_WITHDRAWAL_TOKEN).andExpect { status { isNotFound() } }
        }

        @Test
        fun `C6 S10 a malformed, unknown, withdrawn or expired token gets the same 404 as an unknown route, byte for byte`() {
            val expired =
                jdbc.insertAnnouncement(
                    funeralHome,
                    null,
                    "Expired001",
                    organizationType = "FUNERAL_HOME",
                    mosqueId = mosque,
                    prayerDate = LocalDate.of(2026, 10, 25),
                    createdAt = TEST_NOW.minusSeconds(10 * 86_400),
                    token = "Fictif0Token0Retrait08",
                )
            jdbc.update(
                """
                UPDATE announcement SET status = 'WITHDRAWN', withdrawn_at = ?, withdrawn_by = 'TEAM', purged_at = ?,
                       deceased_display = NULL, gender = NULL, estimated_time = NULL, withdrawal_token_hash = NULL WHERE id = ?
                """,
                Timestamp.from(TEST_NOW),
                Timestamp.from(TEST_NOW),
                announcement,
            )
            val reference = unknownRoute()
            val tokens =
                listOf(FIXTURE_WITHDRAWAL_TOKEN, "Fictif0Token0Retrait08", "Fictif0Token0Inconnu00", "court", "Fictif Token Retrait 00")

            tokens.forEach { token ->
                listOf(preview(token), withdraw(token)).forEach { assertSameAsUnknownRoute(reference, it.andReturn().response, token) }
            }
            listOf("""{"token": 42}""", """{}""", """{"token": null}""").forEach { body ->
                assertSameAsUnknownRoute(reference, internal(WITHDRAWALS, body).andReturn().response, body)
            }
            assertEquals("PUBLISHED", jdbc.queryForObject("SELECT status FROM announcement WHERE id = ?", String::class.java, expired))
        }

        @Test
        fun `C6 R7 after a new link, the previous token gets 404 and the new one works`() {
            val url =
                jsonMapper
                    .readTree(
                        mockMvc
                            .post("/api/v1/publisher/announcements/$announcement/withdrawal-link") {
                                header(HttpHeaders.AUTHORIZATION, TestIdToken(uid = UID).bearer())
                            }.andExpect { status { isOk() } }
                            .andReturn()
                            .response.contentAsString,
                    )["withdrawalUrl"]
                    .asString()

            preview(FIXTURE_WITHDRAWAL_TOKEN).andExpect { status { isNotFound() } }
            preview(url.substringAfterLast('/')).andExpect { status { isOk() } }
            withdraw(url.substringAfterLast('/')).andExpect { status { isNoContent() } }
        }

        @Test
        fun `P5 without the internal token, with a wrong one or with a Firebase token only, the 404 of an unknown route`() {
            val reference = unknownRoute()
            val body = token(FIXTURE_WITHDRAWAL_TOKEN)

            listOf(
                mockMvc.post(PREVIEW) { json(body) },
                mockMvc.post(WITHDRAWALS) { json(body) },
                mockMvc.post(PREVIEW) {
                    json(body)
                    header(InternalToken.HEADER, INTERNAL_TOKEN.dropLast(1) + "X")
                },
                mockMvc.post(WITHDRAWALS) {
                    json(body)
                    header(InternalToken.HEADER, INTERNAL_TOKEN + "X")
                },
                mockMvc.post(PREVIEW) {
                    json(body)
                    header(HttpHeaders.AUTHORIZATION, TestIdToken(uid = UID).bearer())
                },
                mockMvc.post("/api/v1/internal/x") { json(body) },
            ).forEach { result ->
                val response = result.andReturn().response
                assertSameAsUnknownRoute(reference, response, response.contentAsString)
                assertEquals(null, response.getHeader(HttpHeaders.WWW_AUTHENTICATE))
            }
            assertEquals("PUBLISHED", row()["status"])
        }

        @ParameterizedTest
        @ValueSource(
            strings = [
                "/api/v1/internal",
                "/api/v1/internal/",
                "/api/v1/internal/withdrawals/",
                "/api/v1/internal/withdrawals/preview/",
                "/api/v1/internal/announcements/AbCdEfGhIj/",
                "/api/v1/%69nternal/withdrawals",
                "/api/v1/%69nternal/withdrawals/preview",
                "/api/v1//internal/withdrawals",
                "/api/v1/internal;x=1/withdrawals",
                "/api/v1/internal/withdrawals;x=1",
            ],
        )
        fun `P5 no variant of an internal path answers 200 without the internal token, and none bypasses it with it`(path: String) {
            val without =
                mockMvc
                    .post(URI(path)) { json(token(FIXTURE_WITHDRAWAL_TOKEN)) }
                    .andReturn()
                    .response.status
            assertTrue(without == 404 || without == 400, "$path: $without")

            val with =
                mockMvc
                    .post(URI(path)) {
                        json(token(FIXTURE_WITHDRAWAL_TOKEN))
                        header(InternalToken.HEADER, INTERNAL_TOKEN)
                    }.andReturn()
                    .response.status
            // With the header, a trailing slash or another spelling is the canonical route or nothing: never another one.
            val canonical = path.replace("%69", "i") in setOf(WITHDRAWALS, PREVIEW)
            assertTrue(with in if (canonical) setOf(200, 204) else setOf(400, 404, 405), "$path: $with")
            if (!canonical) assertEquals("PUBLISHED", row()["status"], path)
        }

        @Test
        fun `M2-19 the body of an internal route is limited to 1 KiB, and a malformed JSON is a 400 on body`() {
            internal(PREVIEW, token(FIXTURE_WITHDRAWAL_TOKEN).padEnd(1025, ' ')).andExpect {
                status { isEqualTo(413) }
                jsonPath("$.type") { value("/problems/content-too-large") }
            }
            internal(PREVIEW, "{").andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].parameter") { value("body") }
            }
            mockMvc.get(PREVIEW) { header(InternalToken.HEADER, INTERNAL_TOKEN) }.andExpect { status { isMethodNotAllowed() } }
        }

        @Test
        fun `P2 the body of the internal routes never prints the token`() {
            val request = jsonMapper.readValue(token(FIXTURE_WITHDRAWAL_TOKEN), WithdrawalTokenRequest::class.java)

            assertEquals("WithdrawalTokenRequest(token=<redacted>)", request.toString())
        }

        private fun preview(token: String): ResultActionsDsl = internal(PREVIEW, token(token))

        private fun withdraw(token: String): ResultActionsDsl = internal(WITHDRAWALS, token(token))

        private fun internal(
            path: String,
            body: String,
        ): ResultActionsDsl =
            mockMvc.post(path) {
                json(body)
                header(InternalToken.HEADER, INTERNAL_TOKEN)
            }

        private fun MockHttpServletRequestDsl.json(body: String) {
            contentType = MediaType.APPLICATION_JSON
            content = body
        }

        private fun token(token: String): String = jsonMapper.writeValueAsString(mapOf("token" to token))

        /** The 404 of a route that does not exist, to an authenticated request. */
        private fun unknownRoute(): MockHttpServletResponse =
            mockMvc
                .post("/api/v1/no-such-route") { header(HttpHeaders.AUTHORIZATION, TestIdToken(uid = UID).bearer()) }
                .andReturn()
                .response

        private fun assertSameAsUnknownRoute(
            reference: MockHttpServletResponse,
            response: MockHttpServletResponse,
            case: String,
        ) {
            assertEquals(404, response.status, case)
            assertEquals(withoutInstance(reference.contentAsString), withoutInstance(response.contentAsString), case)
            assertEquals(headers(reference), headers(response), case)
            assertNotEquals("", response.contentAsString, case)
        }

        private fun withoutInstance(body: String): String = body.replace(Regex("\"instance\":\"[^\"]*\""), "\"instance\":\"\"")

        /** The response headers but the length of the body. */
        private fun headers(response: MockHttpServletResponse): Map<String, List<String>> =
            (response.headerNames - HttpHeaders.CONTENT_LENGTH).associateWith { response.getHeaderValues(it).map(Any::toString) }

        private fun row(): Map<String, Any?> = jdbc.queryForMap("SELECT * FROM announcement WHERE id = ?", announcement)

        private fun expiresAt() =
            checkNotNull(
                jdbc.queryForObject("SELECT expires_at FROM announcement WHERE id = ?", Timestamp::class.java, announcement),
            ).toInstant()

        private companion object {
            const val PREVIEW = "/api/v1/internal/withdrawals/preview"
            const val WITHDRAWALS = "/api/v1/internal/withdrawals"
            const val UID = "test-uid-withdrawal-link"
            const val NAME = "Fictif Exemple"
            const val NO_STORE = "no-cache, no-store, max-age=0, must-revalidate"

            /** The internal token of the tests (build.gradle.kts). */
            const val INTERNAL_TOKEN = "test-only-internal-token-0123456789abcdef"
        }
    }
