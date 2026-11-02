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
 * name shown in the report's transaction (R2); three global buckets, the masking one for valid NAME_WITHOUT_CONSENT on a
 * shown name, the announcement one for live short ids only, 20 times an hour per short id, and the team's address on
 * every 429 (S4, P9; privacy review of M2-23, M1). The clock is fixed on 2026-11-02T08:00:00Z; every test is rolled back.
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
            (1..2).forEach { jdbc.insertAnnouncementOf(mosque, "AnnRep%04d".format(it), it) }
            // Invalid requests on live announcements count in their bucket, and against no entry: 20 per short id at most.
            listOf(NAMED, ANONYMOUS, "AnnRep0001").forEach { shortId ->
                repeat(ReportRateLimiter.TARGET_LIMIT) {
                    report("""{"announcementShortId": "$shortId", "type": "CLOSED"}""").andExpect { status { isBadRequest() } }
                }
            }

            report("""{"announcementShortId": "AnnRep0002", "type": "WITHDRAWAL_REQUEST"}""").andExpect {
                status { isTooManyRequests() }
                header { string(HttpHeaders.RETRY_AFTER, "1") }
                jsonPath("$.type") { value("/problems/too-many-requests") }
                jsonPath("$.teamContact.email") { value("equipe@janaza.invalid") }
            }
            report("""{"organizationId": "$organization", "type": "OTHER"}""").andExpect { status { isCreated() } }
        }

        @Test
        fun `C6 R2 S4 sixty invalid requests on one live short id never block the masking of another named announcement`() {
            val other = jdbc.insertAnnouncementOf(mosque, "NamedRep01", 1, deceasedDisplay = NAME)
            val withdrawal = jdbc.insertAnnouncementOf(mosque, "AnnRep0003", 2)
            repeat(ReportRateLimiter.GLOBAL_LIMIT) {
                report("""{"announcementShortId": "$NAMED", "type": "CLOSED"}""").andExpect { status { isBadRequest() } }
            }

            report("""{"announcementShortId": "NamedRep01", "type": "NAME_WITHOUT_CONSENT"}""").andExpect { status { isCreated() } }
            report("""{"announcementShortId": "AnnRep0003", "type": "WITHDRAWAL_REQUEST"}""").andExpect { status { isCreated() } }

            assertNull(jdbc.queryForObject("SELECT deceased_display FROM announcement WHERE id = ?", String::class.java, other))
            assertEquals(1, jdbc.notifications(withdrawal).size)
        }

        @Test
        fun `C6 R2 S4 twenty reports in an hour on a named announcement never block its NAME_WITHOUT_CONSENT`() {
            repeat(ReportRateLimiter.TARGET_LIMIT) {
                report("""{"announcementShortId": "$NAMED", "type": "WRONG_INFO"}""").andExpect { status { isCreated() } }
            }
            report("""{"announcementShortId": "$NAMED", "type": "WRONG_INFO"}""").andExpect { status { isTooManyRequests() } }

            report("""{"announcementShortId": "$NAMED", "type": "NAME_WITHOUT_CONSENT"}""").andExpect { status { isCreated() } }

            assertNull(jdbc.queryForObject("SELECT deceased_display FROM announcement WHERE id = ?", String::class.java, named))
            assertEquals(2, jdbc.notifications(named).count { "NAME_MASKED" in it })
        }

        @Test
        fun `S4 once the name is masked, NAME_WITHOUT_CONSENT counts like any other report`() {
            report("""{"announcementShortId": "$NAMED", "type": "NAME_WITHOUT_CONSENT"}""").andExpect { status { isCreated() } }
            // The name masked, the next ones are ordinary reports: the 21st valid one on the announcement gets 429.
            repeat(ReportRateLimiter.TARGET_LIMIT) {
                report("""{"announcementShortId": "$NAMED", "type": "NAME_WITHOUT_CONSENT"}""").andExpect { status { isCreated() } }
            }

            report("""{"announcementShortId": "$NAMED", "type": "NAME_WITHOUT_CONSENT"}""").andExpect {
                status { isTooManyRequests() }
                jsonPath("$.teamContact.email") { value("equipe@janaza.invalid") }
            }
            assertEquals(ReportRateLimiter.TARGET_LIMIT, jdbc.notifications(named).count { "ANNOUNCEMENT_REPORTED" in it })
        }

        @Test
        fun `C6 R2 S4 the masking bucket takes only valid NAME_WITHOUT_CONSENT on a shown name, and has its own limit`() {
            // Invalid on a named announcement (a comment, a second target): never in the masking bucket, which stays full.
            val invalid =
                listOf(
                    """{"announcementShortId": "$NAMED", "type": "NAME_WITHOUT_CONSENT", "comment": "x"}""",
                    """{"announcementShortId": "$NAMED", "type": "NAME_WITHOUT_CONSENT", "cemeteryKey": "x"}""",
                    """{"announcementShortId": "$NAMED", "type": "NAME_WITHOUT_CONSENT", "x": 1}""",
                )
            repeat(
                ReportRateLimiter.GLOBAL_LIMIT,
            ) { index -> report(invalid[index % invalid.size]).andExpect { status { isBadRequest() } } }
            report("""{"announcementShortId": "$NAMED", "type": "NAME_WITHOUT_CONSENT"}""").andExpect { status { isCreated() } }
            assertNull(jdbc.queryForObject("SELECT deceased_display FROM announcement WHERE id = ?", String::class.java, named))

            // Its own limit: 60 a minute, then 429 with the team's address, the other buckets untouched.
            repeat(ReportRateLimiter.GLOBAL_LIMIT - 1) { rateLimiter.acquireGlobal(ReportBucket.MASKING) }
            val last = jdbc.insertAnnouncementOf(mosque, "NamedRep02", 3, deceasedDisplay = NAME)
            report("""{"announcementShortId": "NamedRep02", "type": "NAME_WITHOUT_CONSENT"}""").andExpect {
                status { isTooManyRequests() }
                jsonPath("$.teamContact.email") { value("equipe@janaza.invalid") }
            }
            assertEquals(NAME, jdbc.queryForObject("SELECT deceased_display FROM announcement WHERE id = ?", String::class.java, last))
            report("""{"announcementShortId": "$ANONYMOUS", "type": "WITHDRAWAL_REQUEST"}""").andExpect { status { isCreated() } }
        }

        @Test
        fun `P9 one short id counts at most 20 times an hour in the announcement bucket`() {
            // The other bucket emptied by invented short ids.
            repeat(ReportRateLimiter.GLOBAL_LIMIT) { index ->
                report("""{"announcementShortId": "Invent${"%04d".format(index)}", "type": "WITHDRAWAL_REQUEST"}""")
                    .andExpect { status { isBadRequest() } }
            }
            repeat(ReportRateLimiter.TARGET_LIMIT) {
                report("""{"announcementShortId": "$ANONYMOUS", "type": "CLOSED"}""").andExpect { status { isBadRequest() } }
            }

            // The 21st request on that short id counts in the other bucket, empty; another short id still in the announcement one.
            report("""{"announcementShortId": "$ANONYMOUS", "type": "CLOSED"}""").andExpect {
                status { isTooManyRequests() }
                jsonPath("$.teamContact.email") { value("equipe@janaza.invalid") }
            }
            report("""{"announcementShortId": "$NAMED", "type": "WITHDRAWAL_REQUEST"}""").andExpect { status { isCreated() } }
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

        /** A published announcement of [organization], live, with a withdrawal token of its own ([index]). */
        private fun JdbcTemplate.insertAnnouncementOf(
            organization: UUID,
            shortId: String,
            index: Int,
            deceasedDisplay: String? = null,
        ): UUID = insertAnnouncement(organization, null, shortId, deceasedDisplay = deceasedDisplay, token = "Fictif0Token0Retrait2$index")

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
