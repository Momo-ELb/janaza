package be.mazipro.janaza.report

import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.SECRET_COMMENT
import be.mazipro.janaza.TEST_NOW
import be.mazipro.janaza.announcement.lifecycle.AnnouncementEvent
import be.mazipro.janaza.announcement.lifecycle.ReportableAnnouncement
import be.mazipro.janaza.api.InvalidParameterException
import be.mazipro.janaza.auditOf
import be.mazipro.janaza.inSavepoint
import be.mazipro.janaza.insertAccount
import be.mazipro.janaza.insertAnnouncement
import be.mazipro.janaza.insertAnnouncementReport
import be.mazipro.janaza.insertOrganization
import be.mazipro.janaza.insertPublisher
import be.mazipro.janaza.notifications
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.post
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.json.JsonMapper
import java.sql.Timestamp
import java.time.LocalDate
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull

/**
 * Reports on an announcement (C6, N9; ADR 0003, point 4 and amendment of 2026-10-29; M2-19 spec, sections 8.3 and 10):
 * by its short id, the same 400 for any announcement that is not published and live (S10); NAME_WITHOUT_CONSENT masks a
 * name shown in the report's transaction (R2); two global buckets, the announcement one for live short ids only, and the
 * team's address on every 429 (S4, P9). The clock is fixed on 2026-11-02T08:00:00Z; every test is rolled back.
 */
@Transactional
@RecordApplicationEvents
class AnnouncementReportApiTests
    @Autowired
    constructor(
        private val mockMvc: MockMvc,
        private val jdbc: JdbcTemplate,
        private val jsonMapper: JsonMapper,
        private val rateLimiter: ReportRateLimiter,
        private val repository: ReportRepository,
    ) : PostgisIntegrationTest() {
        @Autowired
        private lateinit var events: ApplicationEvents

        private lateinit var mosque: UUID
        private lateinit var named: UUID
        private lateinit var anonymous: UUID

        @BeforeEach
        fun givenANamedAndAnAnonymousAnnouncement() {
            // The test clock does not move, so the buckets would never refill between tests.
            rateLimiter.reset()
            mosque = jdbc.insertOrganization("Fictif Mosquée des signalements d'annonce")
            val publisher =
                jdbc.insertPublisher(mosque, accountId = jdbc.insertAccount(UID), testAnnouncementAt = TEST_NOW, trustedAt = TEST_NOW)
            named = jdbc.insertAnnouncement(mosque, publisher, NAMED, deceasedDisplay = NAME)
            anonymous = jdbc.insertAnnouncement(mosque, publisher, ANONYMOUS, token = "Fictif0Token0Retrait10")
        }

        @Test
        fun `R2 C6 NAME_WITHOUT_CONSENT masks a shown name at once, audited PUBLIC_REPORT, the team and the organization told`() {
            val earlier = jdbc.insertAnnouncementReport(named, expiresAt(named))

            val body =
                report("""{"announcementShortId": "$NAMED", "type": "NAME_WITHOUT_CONSENT"}""")
                    .andExpect {
                        status { isCreated() }
                        jsonPath("$.length()") { value(3) }
                        jsonPath("$.status") { value("PENDING") }
                    }.andReturn()
                    .response.contentAsString
            val reportId = UUID.fromString(jsonMapper.readTree(body)["id"].asString())

            val announcement = jdbc.queryForMap("SELECT deceased_display, consent_name FROM announcement WHERE id = ?", named)
            assertEquals(mapOf<String, Any?>("deceased_display" to null, "consent_name" to false), announcement)
            assertEquals(listOf("PUBLIC_REPORT $reportId ANNOUNCEMENT_ANONYMISED {consent_name,deceased_display}"), jdbc.auditOf(named))
            assertEquals(
                listOf("TEAM null NAME_MASKED $reportId", "ORGANIZATION $mosque NAME_MASKED $reportId"),
                jdbc.notifications(named),
            )
            // S1: the comments of the other reports go with the name.
            assertNull(jdbc.queryForObject("SELECT comment FROM report WHERE id = ?", String::class.java, earlier))
            assertEquals(listOf(AnnouncementEvent.Anonymised(named)), events.stream(AnnouncementEvent::class.java).toList())
            val row = jdbc.queryForMap("SELECT announcement_id, type, comment, expires_at FROM report WHERE id = ?", reportId)
            assertEquals(named, row["announcement_id"])
            assertNull(row["comment"])
            assertEquals(expiresAt(named), (row["expires_at"] as Timestamp).toInstant())
        }

        @Test
        fun `N9 any other report on an announcement tells the team only, and keeps the name and its comment until the decision`() {
            report("""{"announcementShortId": "$NAMED", "type": "WITHDRAWAL_REQUEST", "comment": "$SECRET_COMMENT"}""")
                .andExpect { status { isCreated() } }
            report("""{"announcementShortId": "$ANONYMOUS", "type": "NAME_WITHOUT_CONSENT"}""").andExpect { status { isCreated() } }

            assertEquals(NAME, jdbc.queryForObject("SELECT deceased_display FROM announcement WHERE id = ?", String::class.java, named))
            assertEquals(listOf("TEAM null ANNOUNCEMENT_REPORTED "), jdbc.notifications(named).map { it.substringBeforeLast(' ') + " " })
            assertEquals(
                listOf("TEAM null ANNOUNCEMENT_REPORTED "),
                jdbc.notifications(anonymous).map { it.substringBeforeLast(' ') + " " },
            )
            assertEquals(emptyList(), jdbc.auditOf(named) + jdbc.auditOf(anonymous))
            assertEquals(
                1,
                jdbc.queryForObject(
                    "SELECT count(*) FROM report WHERE announcement_id = ? AND comment = ?",
                    Int::class.java,
                    named,
                    SECRET_COMMENT,
                ),
            )
            // The notifications hold identifiers only: never the comment nor the name.
            val notifications = jdbc.queryForList("SELECT * FROM internal_notification").toString()
            assertFalse(SECRET_COMMENT in notifications || NAME in notifications)
        }

        @Test
        fun `N5 a name already erased the day after the prayer is an ordinary report`() {
            val ended =
                jdbc.insertAnnouncement(
                    mosque,
                    null,
                    "NameEnded1",
                    prayerDate = LocalDate.of(2026, 10, 31),
                    createdAt = TEST_NOW.minusSeconds(3 * 86_400),
                    deceasedDisplay = NAME,
                    token = "Fictif0Token0Retrait11",
                )

            report("""{"announcementShortId": "NameEnded1", "type": "NAME_WITHOUT_CONSENT"}""").andExpect { status { isCreated() } }

            assertEquals(1, jdbc.notifications(ended).count { it.startsWith("TEAM null ANNOUNCEMENT_REPORTED ") })
            assertEquals(emptyList(), jdbc.auditOf(ended))
        }

        @Test
        fun `S10 an unknown, expired, withdrawn, unpublished or malformed short id gets the same 400`() {
            val expired =
                jdbc.insertAnnouncement(
                    mosque,
                    null,
                    "Expired002",
                    prayerDate = LocalDate.of(2026, 10, 25),
                    createdAt = TEST_NOW.minusSeconds(10 * 86_400),
                    token = "Fictif0Token0Retrait12",
                )
            jdbc.update(
                """
                UPDATE announcement SET status = 'WITHDRAWN', withdrawn_at = ?, withdrawn_by = 'TEAM', purged_at = ?,
                       deceased_display = NULL, gender = NULL, withdrawal_token_hash = NULL WHERE id = ?
                """,
                Timestamp.from(TEST_NOW),
                Timestamp.from(TEST_NOW),
                named,
            )
            val bodies =
                listOf(NAMED, "Expired002", "Unknown001", "Fictif", "Fictif0Sid!").map { shortId ->
                    report("""{"announcementShortId": "$shortId", "type": "WITHDRAWAL_REQUEST"}""")
                        .andExpect { status { isBadRequest() } }
                        .andReturn()
                        .response.contentAsString
                }

            bodies.forEach { assertEquals(bodies.first(), it) }
            val error = jsonMapper.readTree(bodies.first())["errors"].single()
            assertEquals("announcementShortId", error["parameter"].asString())
            assertEquals("unknown announcement", error["message"].asString())
            assertEquals(
                0,
                jdbc.queryForObject("SELECT count(*) FROM report WHERE announcement_id IN (?, ?)", Int::class.java, named, expired),
            )
        }

        @Test
        fun `S10 a race on the deadline or a deleted announcement is the same unknown announcement, never a 500`() {
            val target = ReportTarget.Announcement(ReportableAnnouncement(named, mosque, expiresAt(named), named = true))
            val later = ReportTarget.Announcement(ReportableAnnouncement(named, mosque, expiresAt(named).plusSeconds(1), named = true))
            val deleted = ReportTarget.Announcement(ReportableAnnouncement(UUID.randomUUID(), mosque, expiresAt(named), named = false))

            listOf(
                // report_expires_after_creation: the announcement expired between the lookup and the insert.
                { repository.insert(target, ReportType.WRONG_INFO, null, expiresAt(named), expiresAt(named)) },
                // report_announcement_deadline: a deadline after the announcement's.
                { repository.insert(later, ReportType.WRONG_INFO, null, TEST_NOW, later.expiresAt(TEST_NOW)) },
                // report_announcement_id_fkey.
                { repository.insert(deleted, ReportType.WRONG_INFO, null, TEST_NOW, deleted.expiresAt(TEST_NOW)) },
            ).forEach { insert ->
                val refused = assertFailsWith<InvalidParameterException> { jdbc.inSavepoint(insert) }
                assertEquals(listOf(ReportService.UNKNOWN_ANNOUNCEMENT), refused.errors)
            }
        }

        @Test
        fun `S4 the 61st announcement report in a minute gets 429 with teamContact and Retry-After, a directory report still passes`() {
            val organization = jdbc.insertOrganization("Fictif Mosquée signalée à côté")
            // Invalid requests on a live announcement count in its bucket, and against no entry.
            repeat(ReportRateLimiter.GLOBAL_LIMIT) {
                report("""{"announcementShortId": "$NAMED", "type": "CLOSED"}""").andExpect { status { isBadRequest() } }
            }

            report("""{"announcementShortId": "$ANONYMOUS", "type": "WITHDRAWAL_REQUEST"}""").andExpect {
                status { isTooManyRequests() }
                header { string(HttpHeaders.RETRY_AFTER, "1") }
                jsonPath("$.type") { value("/problems/too-many-requests") }
                jsonPath("$.teamContact.email") { value("equipe@janaza.invalid") }
            }
            report("""{"organizationId": "$organization", "type": "OTHER"}""").andExpect { status { isCreated() } }
        }

        @Test
        fun `S4 a flood of directory reports leaves the announcement bucket to the families`() {
            repeat(ReportRateLimiter.GLOBAL_LIMIT) { report("""{"type": "OTHER"}""").andExpect { status { isBadRequest() } } }
            report("""{"type": "OTHER"}""").andExpect {
                status { isTooManyRequests() }
                jsonPath("$.teamContact.email") { value("equipe@janaza.invalid") }
            }

            report("""{"announcementShortId": "$NAMED", "type": "NAME_WITHOUT_CONSENT"}""").andExpect { status { isCreated() } }
        }

        @Test
        fun `P9 well-formed but invented short ids, a body of another type or too large count in the other bucket`() {
            val sent =
                (1..100).map { index ->
                    report("""{"announcementShortId": "Invent${"%04d".format(index)}", "type": "WITHDRAWAL_REQUEST"}""")
                        .andReturn()
                        .response.status
                }
            assertEquals(List(60) { 400 } + List(40) { 429 }, sent)

            report("""{"announcementShortId": "$NAMED", "type": "WITHDRAWAL_REQUEST"}""").andExpect { status { isCreated() } }
            mockMvc
                .post(ReportWebConfiguration.REPORTS_PATH) {
                    contentType = MediaType.TEXT_PLAIN
                    content = """{"announcementShortId": "$NAMED", "type": "WITHDRAWAL_REQUEST"}"""
                }.andExpect { status { isTooManyRequests() } }
            report("""{"announcementShortId": "$NAMED", "type": "WITHDRAWAL_REQUEST", "comment": "${"x".repeat(5000)}"}""")
                .andExpect { status { isTooManyRequests() } }
        }

        @Test
        fun `S4 the 21st report in an hour on one announcement gets 429 with teamContact`() {
            repeat(ReportRateLimiter.TARGET_LIMIT) {
                report("""{"announcementShortId": "$ANONYMOUS", "type": "WRONG_INFO"}""").andExpect { status { isCreated() } }
            }

            report("""{"announcementShortId": "$ANONYMOUS", "type": "WRONG_INFO"}""").andExpect {
                status { isTooManyRequests() }
                jsonPath("$.teamContact.email") { value("equipe@janaza.invalid") }
            }
            report("""{"announcementShortId": "$NAMED", "type": "WRONG_INFO"}""").andExpect { status { isCreated() } }
        }

        @Test
        fun `M2-14 the body read to choose the bucket is replayed whole, and a body over 4 KiB still gets 413`() {
            report("""{"announcementShortId": "$NAMED", "type": "WITHDRAWAL_REQUEST", "comment": "${"é".repeat(400)}"}""")
                .andExpect { status { isCreated() } }
            report("""{"announcementShortId": "$NAMED", "type": "WITHDRAWAL_REQUEST", "comment": "${"x".repeat(5000)}"}""")
                .andExpect { status { isEqualTo(413) } }
            assertEquals(
                "é".repeat(400),
                jdbc.queryForObject("SELECT comment FROM report WHERE announcement_id = ?", String::class.java, named),
            )
        }

        private fun report(json: String): ResultActionsDsl =
            mockMvc.post(ReportWebConfiguration.REPORTS_PATH) {
                contentType = MediaType.APPLICATION_JSON
                content = json
            }

        private fun expiresAt(id: UUID) =
            checkNotNull(jdbc.queryForObject("SELECT expires_at FROM announcement WHERE id = ?", Timestamp::class.java, id)).toInstant()

        private companion object {
            const val UID = "test-uid-announcement-reports"
            const val NAMED = "NamedRep00"
            const val ANONYMOUS = "AnonRep000"
            const val NAME = "Fictif Exemple"
        }
    }
