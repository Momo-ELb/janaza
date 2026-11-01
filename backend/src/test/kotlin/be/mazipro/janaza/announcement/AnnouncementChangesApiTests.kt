package be.mazipro.janaza.announcement

import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.SECRET_COMMENT
import be.mazipro.janaza.TEST_NOW
import be.mazipro.janaza.TestIdToken
import be.mazipro.janaza.announcement.lifecycle.AnnouncementEvent
import be.mazipro.janaza.announcement.lifecycle.UpdateKind
import be.mazipro.janaza.announcement.lifecycle.WithdrawalToken
import be.mazipro.janaza.auditOf
import be.mazipro.janaza.insertAccount
import be.mazipro.janaza.insertAnnouncement
import be.mazipro.janaza.insertAnnouncementReport
import be.mazipro.janaza.insertOrganization
import be.mazipro.janaza.insertPublisher
import be.mazipro.janaza.notifications
import org.hamcrest.Matchers.matchesPattern
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.Arguments.arguments
import org.junit.jupiter.params.provider.MethodSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.patch
import org.springframework.test.web.servlet.post
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.json.JsonMapper
import java.sql.Timestamp
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/**
 * The corrections, the anonymisation, the withdrawal and the new withdrawal link, by the publisher and by the team (C5,
 * C6, E3, N5, N9; M2-18 and M2-19 spec, sections 3 to 6 and 8.3). The clock is fixed on Monday 2026-11-02, 09:00 in
 * Brussels; every test is rolled back. Fictitious names only.
 */
@Transactional
@RecordApplicationEvents
class AnnouncementChangesApiTests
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
        private lateinit var publisher: UUID
        private lateinit var admin: UUID

        /** Published by the mosque, named. */
        private lateinit var named: UUID

        /** Published by the funeral home for a prayer at the mosque (P6). */
        private lateinit var byFuneralHome: UUID

        @BeforeEach
        fun givenAMosqueAFuneralHomeTheirPublishersAndAnAdmin() {
            mosque = jdbc.insertOrganization("Fictif Mosquée des corrections")
            funeralHome = jdbc.insertOrganization("Fictif Pompes funèbres des corrections", type = "FUNERAL_HOME")
            publisher =
                jdbc.insertPublisher(mosque, accountId = jdbc.insertAccount(UID), testAnnouncementAt = TEST_NOW, trustedAt = TEST_NOW)
            jdbc.insertPublisher(
                funeralHome,
                organizationType = "FUNERAL_HOME",
                accountId = jdbc.insertAccount(FUNERAL_HOME_UID),
                testAnnouncementAt = TEST_NOW,
                trustedAt = TEST_NOW,
            )
            admin = jdbc.insertAccount(ADMIN_UID, admin = true)
            named = jdbc.insertAnnouncement(mosque, publisher, "Corrige000", deceasedDisplay = NAME, estimatedTime = LocalTime.of(13, 30))
            byFuneralHome =
                jdbc.insertAnnouncement(
                    funeralHome,
                    null,
                    "Funeral000",
                    organizationType = "FUNERAL_HOME",
                    mosqueId = mosque,
                    token = "Fictif0Token0Retrait05",
                )
        }

        @Test
        fun `C5 E3 the publisher postpones and corrects, sees the view, and the change is audited with one event per kind`() {
            patch(named, """{"prayerDate": "2026-11-12", "estimatedTime": null, "gender": "FEMALE"}""").andExpect {
                status { isOk() }
                header { string(HttpHeaders.CACHE_CONTROL, NO_STORE) }
                jsonPath("$.prayerDate") { value("2026-11-12") }
                jsonPath("$.estimatedTime") { value(null) }
                jsonPath("$.gender") { value("FEMALE") }
                jsonPath("$.deceasedName") { value(NAME) }
                jsonPath("$.correctedAt") { value("2026-11-02T08:00:00Z") }
                jsonPath("$.nameVisibleUntil") { value("2026-11-13T23:00:00Z") }
                jsonPath("$.expiresAt") { value("2026-11-18T23:00:00Z") }
            }

            assertEquals(
                listOf(
                    "PUBLISHER $publisher ANNOUNCEMENT_POSTPONED {prayer_date}",
                    "PUBLISHER $publisher ANNOUNCEMENT_CORRECTED {estimated_time,gender}",
                ),
                jdbc.auditOf(named),
            )
            assertEquals(
                listOf(AnnouncementEvent.Updated(named, UpdateKind.POSTPONEMENT), AnnouncementEvent.Updated(named, UpdateKind.CORRECTION)),
                events.stream(AnnouncementEvent::class.java).toList(),
            )
            assertEquals(emptyList(), jdbc.notifications(named))
        }

        @Test
        fun `M2-18 an empty body answers 200 and writes nothing`() {
            patch(named, "{}").andExpect {
                status { isOk() }
                jsonPath("$.correctedAt") { value(null) }
            }

            assertEquals(emptyList(), jdbc.auditOf(named))
            assertEquals(0L, events.stream(AnnouncementEvent::class.java).count())
        }

        @Test
        fun `N5 ADR 0003 the spelling of the name re-opens the review, its event is NAME_SPELLING, never a value in an error`() {
            jdbc.update("UPDATE announcement SET reviewed_at = ? WHERE id = ?", Timestamp.from(TEST_NOW), named)

            patch(named, """{"deceasedName": "Fictif  Exemplé"}""").andExpect {
                status { isOk() }
                jsonPath("$.deceasedName") { value("Fictif Exemplé") }
                jsonPath("$.reviewedAt") { value(null) }
            }

            assertEquals(
                listOf(AnnouncementEvent.Updated(named, UpdateKind.NAME_SPELLING)),
                events.stream(AnnouncementEvent::class.java).toList(),
            )
            assertEquals(listOf("PUBLISHER $publisher ANNOUNCEMENT_CORRECTED {deceased_display,reviewed_at}"), jdbc.auditOf(named))
            val body = patch(named, """{"deceasedName": "Fictif Secret 1950"}""").andExpect { status { isBadRequest() } }
            assertFalse("Secret" in body.andReturn().response.contentAsString)
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("refusedFields")
        fun `M2-18 C5 each rule of the table refuses its field with 400, writes nothing and never quotes the value`(
            case: String,
            body: String,
            parameter: String,
            message: String,
        ) {
            // The name of this one ended at midnight, and the hourly job has not erased it yet.
            val ended =
                jdbc.insertAnnouncement(
                    mosque,
                    publisher,
                    "NameEnded0",
                    prayerDate = LocalDate.of(2026, 10, 31),
                    createdAt = TEST_NOW.minusSeconds(3 * 86_400),
                    deceasedDisplay = NAME,
                    token = "Fictif0Token0Retrait06",
                )
            val anonymous = jdbc.insertAnnouncement(mosque, publisher, "Anonyme000", token = "Fictif0Token0Retrait07")
            val id =
                when {
                    case.startsWith("anonymous") -> anonymous
                    case.startsWith("ended") -> ended
                    else -> named
                }

            val response =
                patch(id, body)
                    .andExpect {
                        status { isBadRequest() }
                        jsonPath("$.type") { value("/problems/invalid-parameter") }
                        jsonPath("$.errors.length()") { value(1) }
                        jsonPath("$.errors[0].parameter") { value(parameter) }
                        jsonPath("$.errors[0].message") { value(message) }
                    }.andReturn()
                    .response.contentAsString

            assertFalse("Secret" in response, response)
            assertEquals(emptyList(), jdbc.auditOf(id))
        }

        @Test
        fun `M2-18 every error of the body at once, without any value`() {
            val response =
                patch(
                    named,
                    """
                    {"consentName": true, "prayerDate": "2026-11-01", "prayer": null, "estimatedTime": "Fictif Secret",
                     "deceasedName": "Fictif Secret 1950"}
                    """,
                ).andExpect { status { isBadRequest() } }
                    .andReturn()
                    .response.contentAsString

            val errors = jsonMapper.readTree(response)["errors"].values().map { it["parameter"].asString() }
            assertEquals(listOf("consentName", "prayerDate", "prayer", "estimatedTime", "deceasedName"), errors)
            assertFalse("Secret" in response, response)
        }

        @Test
        fun `M2-18 refuses a body that is not a JSON object, too large or in another format`() {
            patch(named, "[]").andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].parameter") { value("body") }
            }
            patch(named, "{}".padEnd(4097, ' ')).andExpect { status { isEqualTo(413) } }
            mockMvc
                .patch("$PUBLISHER_PATH/$named") {
                    header(HttpHeaders.AUTHORIZATION, TestIdToken(uid = UID).bearer())
                    contentType = MediaType.TEXT_PLAIN
                    content = "{}"
                }.andExpect { status { isUnsupportedMediaType() } }
        }

        @Test
        fun `E3 the team corrects any announcement, audited as ACCOUNT`() {
            patch(byFuneralHome, """{"ceremonyLanguage": "tr"}""", ADMIN_UID, ADMIN_PATH).andExpect {
                status { isOk() }
                jsonPath("$.ceremonyLanguage") { value("tr") }
            }

            assertEquals(listOf("ACCOUNT $admin ANNOUNCEMENT_CORRECTED {ceremony_language}"), jdbc.auditOf(byFuneralHome))
        }

        @Test
        fun `P6 a mosque gets 404 on what a funeral home published for its prayers, on every route, which the funeral home reaches`() {
            listOf(
                patch(byFuneralHome, """{"gender": "FEMALE"}"""),
                post("$PUBLISHER_PATH/$byFuneralHome/anonymisation"),
                post("$PUBLISHER_PATH/$byFuneralHome/withdrawal"),
                post("$PUBLISHER_PATH/$byFuneralHome/withdrawal-link"),
                patch(UUID.randomUUID(), "{}"),
            ).forEach { result ->
                result.andExpect {
                    status { isNotFound() }
                    jsonPath("$.type") { value("/problems/not-found") }
                    jsonPath("$.detail") { value("No announcement has this id") }
                }
            }
            assertEquals(emptyList(), jdbc.auditOf(byFuneralHome))

            patch(byFuneralHome, """{"gender": "FEMALE"}""", FUNERAL_HOME_UID).andExpect { status { isOk() } }
        }

        @Test
        fun `ADR 0003 S1 the publisher makes its announcement anonymous, the comments go, nobody is told, and again is idempotent`() {
            val report = jdbc.insertAnnouncementReport(named, expiresAt(named))

            repeat(2) {
                post("$PUBLISHER_PATH/$named/anonymisation").andExpect {
                    status { isOk() }
                    jsonPath("$.deceasedName") { value(null) }
                    jsonPath("$.consentName") { value(false) }
                }
            }

            assertNull(jdbc.queryForObject("SELECT comment FROM report WHERE id = ?", String::class.java, report))
            assertEquals(listOf("PUBLISHER $publisher ANNOUNCEMENT_ANONYMISED {consent_name,deceased_display}"), jdbc.auditOf(named))
            assertEquals(emptyList(), jdbc.notifications(named))
            // The name cannot come back through a correction.
            patch(named, """{"deceasedName": "Fictif Exemple"}""").andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].message") { value("a name cannot be added after publication") }
            }
        }

        @Test
        fun `N9 the team makes an announcement anonymous, and its organization is told`() {
            post("$ADMIN_PATH/$named/anonymisation", ADMIN_UID).andExpect { status { isOk() } }

            assertEquals(listOf("ORGANIZATION $mosque ANNOUNCEMENT_ANONYMISED null"), jdbc.notifications(named))
            assertEquals(listOf("ACCOUNT $admin ANNOUNCEMENT_ANONYMISED {consent_name,deceased_display}"), jdbc.auditOf(named))
        }

        @Test
        fun `C6 ADR 0003 the publisher withdraws, purged at once and without a notification, then 409`() {
            val report = jdbc.insertAnnouncementReport(named, expiresAt(named))

            post("$PUBLISHER_PATH/$named/withdrawal").andExpect {
                status { isOk() }
                jsonPath("$.status") { value("WITHDRAWN") }
                jsonPath("$.withdrawnBy") { value("PUBLISHER") }
                jsonPath("$.withdrawnAt") { value("2026-11-02T08:00:00Z") }
                jsonPath("$.deceasedName") { value(null) }
                jsonPath("$.gender") { value(null) }
                jsonPath("$.estimatedTime") { value(null) }
            }
            post("$PUBLISHER_PATH/$named/withdrawal").andExpect {
                status { isConflict() }
                jsonPath("$.type") { value("/problems/conflict") }
                jsonPath("$.detail") { value("the announcement is no longer published") }
            }
            patch(named, "{}").andExpect { status { isConflict() } }

            assertNull(jdbc.queryForObject("SELECT comment FROM report WHERE id = ?", String::class.java, report))
            assertEquals(emptyList(), jdbc.notifications(named))
            assertEquals(listOf(AnnouncementEvent.Withdrawn(named)), events.stream(AnnouncementEvent::class.java).toList())
        }

        @Test
        fun `N9 the team withdraws, and the organization that published is told, never the mosque of the prayer`() {
            post("$ADMIN_PATH/$byFuneralHome/withdrawal", ADMIN_UID).andExpect {
                status { isOk() }
                jsonPath("$.withdrawnBy") { value("TEAM") }
            }

            assertEquals(listOf("ORGANIZATION $funeralHome ANNOUNCEMENT_WITHDRAWN null"), jdbc.notifications(byFuneralHome))
            assertEquals(1, jdbc.auditOf(byFuneralHome).count { it.startsWith("ACCOUNT $admin ANNOUNCEMENT_WITHDRAWN ") })
        }

        @Test
        fun `C6 R7 a new withdrawal link, shown once, never cached, the previous one replaced`() {
            val url =
                jsonMapper
                    .readTree(
                        post("$PUBLISHER_PATH/$named/withdrawal-link")
                            .andExpect {
                                status { isOk() }
                                header { string(HttpHeaders.CACHE_CONTROL, NO_STORE) }
                                jsonPath("$.withdrawalUrl") { value(matchesPattern("^http://localhost:4321/retrait/[A-Za-z0-9_-]{22}$")) }
                            }.andReturn()
                            .response.contentAsString,
                    )["withdrawalUrl"]
                    .asString()

            val hash = jdbc.queryForObject("SELECT withdrawal_token_hash FROM announcement WHERE id = ?", String::class.java, named)
            assertEquals(WithdrawalToken.hash(url.substringAfterLast('/')), hash)
            assertEquals(listOf("PUBLISHER $publisher WITHDRAWAL_LINK_REGENERATED {withdrawal_token_hash}"), jdbc.auditOf(named))
        }

        @Test
        fun `M2-15 the routes need a token and the role, and an id that is a UUID`() {
            mockMvc.post("$PUBLISHER_PATH/$named/withdrawal").andExpect { status { isUnauthorized() } }
            jdbc.insertAccount(NOBODY_UID)
            post("$PUBLISHER_PATH/$named/withdrawal", NOBODY_UID).andExpect { status { isForbidden() } }
            post("$ADMIN_PATH/$named/withdrawal", UID).andExpect { status { isForbidden() } }
            post("$PUBLISHER_PATH/not-a-uuid/withdrawal").andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].parameter") { value("id") }
            }
            assertEquals(emptyList(), jdbc.auditOf(named))
        }

        @Test
        fun `M2-18 the comments of the reports of another announcement stay`() {
            val other = jdbc.insertAnnouncementReport(byFuneralHome, expiresAt(byFuneralHome))

            post("$PUBLISHER_PATH/$named/withdrawal").andExpect { status { isOk() } }

            assertEquals(SECRET_COMMENT, jdbc.queryForObject("SELECT comment FROM report WHERE id = ?", String::class.java, other))
        }

        private fun patch(
            id: UUID,
            body: String,
            uid: String = UID,
            path: String = PUBLISHER_PATH,
        ): ResultActionsDsl =
            mockMvc.patch("$path/$id") {
                header(HttpHeaders.AUTHORIZATION, TestIdToken(uid = uid).bearer())
                contentType = MediaType.APPLICATION_JSON
                content = body
            }

        private fun post(
            path: String,
            uid: String = UID,
        ): ResultActionsDsl = mockMvc.post(path) { header(HttpHeaders.AUTHORIZATION, TestIdToken(uid = uid).bearer()) }

        private fun expiresAt(id: UUID) =
            checkNotNull(jdbc.queryForObject("SELECT expires_at FROM announcement WHERE id = ?", Timestamp::class.java, id)).toInstant()

        companion object {
            private const val PUBLISHER_PATH = "/api/v1/publisher/announcements"
            private const val ADMIN_PATH = "/api/v1/admin/announcements"
            private const val UID = "test-uid-corrections"
            private const val FUNERAL_HOME_UID = "test-uid-corrections-funeral-home"
            private const val ADMIN_UID = "test-uid-corrections-admin"
            private const val NOBODY_UID = "test-uid-corrections-nobody"
            private const val NAME = "Fictif Exemple"
            private const val NO_STORE = "no-cache, no-store, max-age=0, must-revalidate"

            /** A case of the table of section 3: its body, the field refused and the message. */
            @JvmStatic
            fun refusedFields(): List<Arguments> =
                listOf(
                    arguments("prayerDate null", """{"prayerDate": null}""", "prayerDate", "must not be null"),
                    arguments("prayerDate earlier", """{"prayerDate": "2026-11-02"}""", "prayerDate", POSTPONE),
                    arguments("prayerDate 11 days after the creation", """{"prayerDate": "2026-11-13"}""", "prayerDate", POSTPONE),
                    arguments("prayerDate not a date", """{"prayerDate": "Fictif Secret"}""", "prayerDate", "must be a date, YYYY-MM-DD"),
                    arguments("prayer null", """{"prayer": null}""", "prayer", "must not be null"),
                    arguments(
                        "prayer unknown",
                        """{"prayer": "Fictif Secret"}""",
                        "prayer",
                        "must be one of FAJR, DHUHR, JUMUA, ASR, MAGHRIB, ISHA",
                    ),
                    arguments("JUMUA on a Tuesday", """{"prayer": "JUMUA"}""", "prayer", "JUMUA is only on Fridays"),
                    arguments("estimatedTime", """{"estimatedTime": "24:00"}""", "estimatedTime", "must be HH:MM"),
                    arguments("mosqueId null", """{"mosqueId": null}""", "mosqueId", "must not be null"),
                    arguments("mosqueId unknown", """{"mosqueId": "${UUID.randomUUID()}"}""", "mosqueId", "unknown mosque"),
                    arguments("burial null", """{"burial": null}""", "burial", "must not be null"),
                    arguments(
                        "burial unknown cemetery",
                        """{"burial": {"kind": "CEMETERY", "cemeteryKey": "cimetiere-fictif-inconnu"}}""",
                        "burial.cemeteryKey",
                        "unknown cemetery",
                    ),
                    arguments(
                        "ceremonyLanguage",
                        """{"ceremonyLanguage": "Fictif Secret"}""",
                        "ceremonyLanguage",
                        "must be an ISO 639-1 code in lower case",
                    ),
                    arguments("gender null", """{"gender": null}""", "gender", "must not be null"),
                    arguments("gender unknown", """{"gender": "Fictif Secret"}""", "gender", "must be one of MALE, FEMALE"),
                    arguments("deceasedName null", """{"deceasedName": null}""", "deceasedName", "must not be null"),
                    arguments("deceasedName format", """{"deceasedName": "Fictif Secret 1950"}""", "deceasedName", FORMAT),
                    arguments(
                        "anonymous: a name added",
                        """{"deceasedName": "Fictif Secret"}""",
                        "deceasedName",
                        "a name cannot be added after publication",
                    ),
                    arguments(
                        "ended: after name_expires_at",
                        """{"deceasedName": "Fictif Secret"}""",
                        "deceasedName",
                        "no name to correct any more",
                    ),
                    arguments("consentName", """{"consentName": true}""", "consentName", "unknown property"),
                    arguments("consentTextVersion", """{"consentTextVersion": "2026-10-28"}""", "consentTextVersion", "unknown property"),
                    arguments("organizationId", """{"organizationId": "${UUID.randomUUID()}"}""", "organizationId", "unknown property"),
                )

            private const val POSTPONE = "can only be postponed, before the end of the prayer day and within 10 days of the creation"
            private const val FORMAT = "must be 2 to 80 letters, spaces, apostrophes, hyphens or periods, starting with a letter"
        }
    }
