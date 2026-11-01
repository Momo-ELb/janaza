package be.mazipro.janaza.announcement

import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.TEST_NOW
import be.mazipro.janaza.TestIdToken
import be.mazipro.janaza.announcement.lifecycle.AnnouncementEvent
import be.mazipro.janaza.announcement.lifecycle.WithdrawalToken
import be.mazipro.janaza.announcement.rules.ConsentText
import be.mazipro.janaza.insertAccount
import be.mazipro.janaza.insertCemetery
import be.mazipro.janaza.insertOrganization
import be.mazipro.janaza.insertPublisher
import org.hamcrest.Matchers.matchesPattern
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
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.sql.Timestamp
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * POST /api/v1/publisher/announcements and its test mode (C1, C2, E1, N5; M2-17 spec, sections 5 and 6). The clock is
 * fixed on Monday 2026-11-02, 09:00 in Brussels; every test is rolled back. Nothing is broadcast: the only event is the
 * seam of M2-32. Fictitious names only.
 */
@Transactional
@RecordApplicationEvents
class PublisherAnnouncementApiTests
    @Autowired
    constructor(
        private val mockMvc: MockMvc,
        private val jdbc: JdbcTemplate,
        private val jsonMapper: JsonMapper,
    ) : PostgisIntegrationTest() {
        @Autowired
        private lateinit var events: ApplicationEvents

        private lateinit var mosque: UUID
        private lateinit var publisher: UUID

        @BeforeEach
        fun givenAConfirmedPublisherAMosqueAndACemetery() {
            val account = jdbc.insertAccount(UID)
            mosque = jdbc.insertOrganization("Fictif Mosquée des annonces")
            publisher =
                jdbc.insertPublisher(
                    mosque,
                    accountId = account,
                    testAnnouncementAt = TEST_NOW.minusSeconds(3600),
                    trustedAt = TEST_NOW.minusSeconds(60),
                )
            jdbc.insertOrganization(MANAGER, type = "INTERCOMMUNALE", commune = null, contentKey = MANAGER_KEY)
            jdbc.insertCemetery(CEMETERY_KEY, "Fictif Cimetière des annonces", MANAGER_KEY)
        }

        @Test
        fun `C2 publishes anonymously by default, with its links, audited without value, and only an event`() {
            val result =
                publish(body()).andExpect {
                    status { isCreated() }
                    header { string(HttpHeaders.CACHE_CONTROL, "no-cache, no-store, max-age=0, must-revalidate") }
                    jsonPath("$.announcement.status") { value("PUBLISHED") }
                    jsonPath("$.announcement.shortId") { value(matchesPattern("^[0-9A-Za-z]{10}$")) }
                    jsonPath("$.announcement.organization.id") { value(mosque.toString()) }
                    jsonPath("$.announcement.organization.type") { value("MOSQUE") }
                    jsonPath("$.announcement.organization.name") { value("Fictif Mosquée des annonces") }
                    jsonPath("$.announcement.mosque.name") { value("Fictif Mosquée des annonces") }
                    jsonPath("$.announcement.mosque.address") { value("Rue Fictive 1, 1000 Bruxelles") }
                    jsonPath("$.announcement.prayerDate") { value("2026-11-03") }
                    jsonPath("$.announcement.prayer") { value("DHUHR") }
                    jsonPath("$.announcement.estimatedTime") { value(null) }
                    jsonPath("$.announcement.gender") { value("MALE") }
                    jsonPath("$.announcement.burial.kind") { value("UNKNOWN") }
                    jsonPath("$.announcement.burial.cemetery") { value(null) }
                    jsonPath("$.announcement.consentName") { value(false) }
                    jsonPath("$.announcement.deceasedName") { value(null) }
                    // The end of the day after the prayer, and the start of the 7th day, in Brussels.
                    jsonPath("$.announcement.nameVisibleUntil") { value("2026-11-04T23:00:00Z") }
                    jsonPath("$.announcement.expiresAt") { value("2026-11-09T23:00:00Z") }
                    jsonPath("$.announcement.createdAt") { value("2026-11-02T08:00:00Z") }
                    jsonPath("$.announcement.publishedAt") { value("2026-11-02T08:00:00Z") }
                    jsonPath("$.withdrawalUrl") { value(matchesPattern("^http://localhost:4321/retrait/[A-Za-z0-9_-]{22}$")) }
                }
            val response = json(result)
            val id = UUID.fromString(response["announcement"]["id"].asString())
            assertEquals("$PATH/$id", result.andReturn().response.getHeader(HttpHeaders.LOCATION))
            assertEquals(7, id.version())
            assertEquals(VIEW_PROPERTIES, response["announcement"].propertyNames().toSet())
            val shortId = response["announcement"]["shortId"].asString()
            assertEquals("http://localhost:4321/$shortId", response["publicUrl"].asString())

            val row = jdbc.queryForMap("SELECT * FROM announcement WHERE id = ?", id)
            assertNull(row["deceased_display"])
            assertEquals(false, row["consent_name"])
            assertNull(row["consent_text_version"])
            assertEquals(publisher, row["publisher_id"])
            assertEquals("MOSQUE", row["organization_type"])
            assertEquals(TEST_NOW, (row["created_at"] as Timestamp).toInstant())
            assertEquals(TEST_NOW, (row["published_at"] as Timestamp).toInstant())
            // C6 R7: only the hash of the token, never the token.
            val token = response["withdrawalUrl"].asString().substringAfterLast('/')
            assertEquals(WithdrawalToken.hash(token), row["withdrawal_token_hash"])
            assertFalse(row.values.any { it?.toString()?.contains(token) == true })

            assertEquals(
                listOf(
                    "PUBLISHER $publisher ANNOUNCEMENT_PUBLISHED " +
                        "{burial_kind,created_at,gender,mosque_id,organization_id,organization_type,prayer,prayer_date," +
                        "published_at,publisher_id,short_id,status,withdrawal_token_hash}",
                ),
                audit(id),
            )
            assertEquals(listOf(AnnouncementEvent.Published(id)), events.stream(AnnouncementEvent::class.java).toList())
        }

        @Test
        fun `C1 R18 publishes a consented name, whose audit names the consent and the name, never their values`() {
            val response =
                json(
                    publish(
                        body(
                            "prayer" to "JUMUA",
                            "prayerDate" to "2026-11-06",
                            "estimatedTime" to "13:30",
                            "gender" to "FEMALE",
                            "burial" to mapOf("kind" to "CEMETERY", "cemeteryKey" to CEMETERY_KEY),
                            "ceremonyLanguage" to "ar",
                            "consentName" to true,
                            "consentTextVersion" to ConsentText.CURRENT_VERSION,
                            "deceasedName" to " Fictif  Exemple ",
                        ),
                    ).andExpect {
                        status { isCreated() }
                        jsonPath("$.announcement.deceasedName") { value("Fictif Exemple") }
                        jsonPath("$.announcement.consentName") { value(true) }
                        jsonPath("$.announcement.estimatedTime") { value("13:30") }
                        jsonPath("$.announcement.burial.cemetery.key") { value(CEMETERY_KEY) }
                        jsonPath("$.announcement.burial.cemetery.name") { value("Fictif Cimetière des annonces") }
                        jsonPath("$.announcement.ceremonyLanguage") { value("ar") }
                        jsonPath("$.announcement.nameVisibleUntil") { value("2026-11-07T23:00:00Z") }
                    },
                )
            val id = UUID.fromString(response["announcement"]["id"].asString())

            val row = jdbc.queryForMap("SELECT deceased_display, consent_name, consent_text_version FROM announcement WHERE id = ?", id)
            assertEquals(
                mapOf<String, Any?>(
                    "deceased_display" to "Fictif Exemple",
                    "consent_name" to true,
                    "consent_text_version" to "2026-10-28",
                ),
                row,
            )
            val audit = audit(id).single()
            listOf(
                "consent_name",
                "consent_text_version",
                "deceased_display",
                "estimated_time",
                "burial_cemetery_key",
                "ceremony_language",
            ).forEach {
                assertTrue(it in audit, "$it in $audit")
            }
            assertFalse("Fictif" in jdbc.queryForList("SELECT * FROM audit_log WHERE target_id = ?", id).toString())
        }

        @Test
        fun `publishes a repatriation, and the audit names the country`() {
            val id =
                publishedId(body("burial" to mapOf("kind" to "REPATRIATION", "country" to "TR")))

            assertEquals("TR", jdbc.queryForObject("SELECT repatriation_country FROM announcement WHERE id = ?", String::class.java, id))
            assertTrue("repatriation_country" in audit(id).single())
        }

        @Test
        fun `C2 refuses a name without consent, writes nothing, and never quotes the name`() {
            val response =
                publish(body("deceasedName" to "Fictif Refus"))
                    .andExpect {
                        status { isBadRequest() }
                        jsonPath("$.type") { value("/problems/invalid-parameter") }
                        jsonPath("$.errors[0].parameter") { value("deceasedName") }
                        jsonPath("$.errors[0].message") { value("requires consentName") }
                        jsonPath("$.errors.length()") { value(1) }
                    }.andReturn()
                    .response.contentAsString

            assertFalse("Refus" in response, response)
            assertEquals(0, count())
            assertEquals(0L, events.stream(AnnouncementEvent::class.java).count())
        }

        @Test
        fun `M2-17 reports every error of the body at once, without any value`() {
            val response =
                publish(
                    jsonMapper.writeValueAsString(
                        mapOf(
                            "organizationId" to UUID.randomUUID().toString(),
                            "mosqueId" to UUID.randomUUID().toString(),
                            "prayerDate" to "2026-11-13",
                            "prayer" to "Fictif Secret",
                            "gender" to "OTHER",
                            "burial" to mapOf("kind" to "CEMETERY", "cemeteryKey" to "cimetiere-fictif-inconnu"),
                            "consentName" to true,
                            "deceasedName" to "Fictif Secret 1950",
                            "Fictif Secret" to true,
                        ),
                    ),
                ).andExpect { status { isBadRequest() } }
                    .andReturn()
                    .response.contentAsString

            val parameters = jsonMapper.readTree(response)["errors"].values().map { it["parameter"].asString() }
            assertEquals(
                listOf(
                    "body",
                    "organizationId",
                    "mosqueId",
                    "prayerDate",
                    "prayer",
                    "gender",
                    "burial.cemeteryKey",
                    "consentTextVersion",
                    "deceasedName",
                ),
                parameters,
            )
            assertFalse("Secret" in response, response)
            assertEquals(0, count())
        }

        @Test
        fun `E1 refuses a real announcement from a publisher without trusted_at, whatever its body, and writes nothing`() {
            val untrusted = jdbc.insertAccount(UNTRUSTED_UID)
            jdbc.insertPublisher(mosque, accountId = untrusted)

            listOf(body(), body("prayerDate" to "2026-11-30", "gender" to null)).forEach { body ->
                publish(body, UNTRUSTED_UID).andExpect {
                    status { isForbidden() }
                    jsonPath("$.type") { value("/problems/publisher-not-confirmed") }
                    jsonPath("$.title") { value("Publisher not confirmed") }
                    jsonPath("$.detail") { value("Make the test announcement with the team first") }
                }
            }
            assertEquals(0, count())
        }

        @Test
        fun `N7 refuses an organization the account does not publish for`() {
            val other = jdbc.insertOrganization("Fictif Autre mosquée")

            publish(body("organizationId" to other.toString())).andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].parameter") { value("organizationId") }
                jsonPath("$.errors[0].message") { value("not a publisher of this organization") }
            }
        }

        @Test
        fun `refuses a withdrawn mosque, a funeral home as the mosque, and a planned cemetery`() {
            val withdrawn = jdbc.insertOrganization("Fictif Mosquée retirée", withdrawn = true)
            val funeralHome = jdbc.insertOrganization("Fictif Pompes funèbres", type = "FUNERAL_HOME")
            jdbc.insertCemetery("cimetiere-fictif-prevu", "Fictif Cimetière prévu", MANAGER_KEY, status = "PLANNED", lat = null, lon = null)

            listOf(withdrawn, funeralHome).forEach {
                publish(body("mosqueId" to it.toString())).andExpect {
                    status { isBadRequest() }
                    jsonPath("$.errors[0].parameter") { value("mosqueId") }
                }
            }
            publish(body("burial" to mapOf("kind" to "CEMETERY", "cemeteryKey" to "cimetiere-fictif-prevu"))).andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].parameter") { value("burial.cemeteryKey") }
                jsonPath("$.errors[0].message") { value("unknown cemetery") }
            }
        }

        @Test
        fun `E1 the test mode writes no announcement nor event, sets test_announcement_at, notification without the name`() {
            val untrusted = jdbc.insertAccount(UNTRUSTED_UID)
            val tested = jdbc.insertPublisher(mosque, accountId = untrusted)

            val response =
                json(
                    test(
                        body(
                            "burial" to mapOf("kind" to "CEMETERY", "cemeteryKey" to CEMETERY_KEY),
                            "consentName" to true,
                            "consentTextVersion" to ConsentText.CURRENT_VERSION,
                            "deceasedName" to "Fictif Essai",
                        ),
                        UNTRUSTED_UID,
                    ).andExpect {
                        status { isOk() }
                        jsonPath("$.testAnnouncementAt") { value("2026-11-02T08:00:00Z") }
                        jsonPath("$.page.deceasedName") { value("Fictif Essai") }
                        jsonPath("$.page.mosque.location.lat") { value(50.84) }
                        jsonPath("$.page.burial.cemetery.name") { value("Fictif Cimetière des annonces") }
                        jsonPath("$.page.nameVisibleUntil") { value("2026-11-04T23:00:00Z") }
                        jsonPath("$.page.expiresAt") { value("2026-11-09T23:00:00Z") }
                        jsonPath("$.notification.mosque.name") { value("Fictif Mosquée des annonces") }
                        jsonPath("$.notification.prayer") { value("DHUHR") }
                        jsonPath("$.notification.prayerDate") { value("2026-11-03") }
                    },
                )

            assertEquals(setOf("testAnnouncementAt", "page", "notification"), response.propertyNames().toSet())
            assertEquals(setOf("mosque", "prayer", "prayerDate"), response["notification"].propertyNames().toSet())
            assertFalse(response["page"].has("id") || response["page"].has("shortId"))
            assertEquals(0, count())
            assertEquals(0L, events.stream(AnnouncementEvent::class.java).count())
            val testedAt = jdbc.queryForObject("SELECT test_announcement_at FROM publisher WHERE id = ?", Timestamp::class.java, tested)
            assertEquals(TEST_NOW, testedAt?.toInstant())
            assertEquals(listOf("PUBLISHER $tested PUBLISHER_TEST_ANNOUNCEMENT {test_announcement_at}"), audit(tested))
        }

        @Test
        fun `E1 the test mode refuses a name that does not start with Fictif, and records nothing`() {
            val notFictitious = listOf("Essai", "Fictif").joinToString(" ")

            test(
                body("consentName" to true, "consentTextVersion" to ConsentText.CURRENT_VERSION, "deceasedName" to notFictitious),
            ).andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].parameter") { value("deceasedName") }
                jsonPath("$.errors[0].message") { value("must start with \"Fictif\" in test mode") }
            }
            assertEquals(emptyList(), audit(publisher))
        }

        @Test
        fun `M2-15 the routes need a token, and an active publisher row`() {
            mockMvc
                .post(PATH) {
                    contentType = MediaType.APPLICATION_JSON
                    content = body()
                }.andExpect { status { isUnauthorized() } }
            jdbc.insertAccount(NOBODY_UID)
            listOf(PATH, "$PATH/test").forEach { path ->
                mockMvc
                    .post(path) {
                        header(HttpHeaders.AUTHORIZATION, TestIdToken(uid = NOBODY_UID).bearer())
                        contentType = MediaType.APPLICATION_JSON
                        content = body()
                    }.andExpect {
                        status { isForbidden() }
                        jsonPath("$.type") { value("/problems/forbidden") }
                    }
            }
        }

        @Test
        fun `refuses a body in another format, too large, with an unknown property or malformed`() {
            publish(body(), contentType = MediaType.TEXT_PLAIN).andExpect {
                status { isUnsupportedMediaType() }
                jsonPath("$.type") { value("/problems/unsupported-media-type") }
            }
            publish(body().padEnd(4097, ' ')).andExpect {
                status { isEqualTo(413) }
                jsonPath("$.type") { value("/problems/content-too-large") }
            }
            publish(body("text" to "x")).andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].parameter") { value("text") }
                jsonPath("$.errors[0].message") { value("unknown property") }
            }
            publish("{").andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].parameter") { value("body") }
            }
        }

        private fun body(vararg changes: Pair<String, Any?>): String =
            jsonMapper.writeValueAsString(
                mapOf(
                    "organizationId" to mosque.toString(),
                    "mosqueId" to mosque.toString(),
                    "prayerDate" to "2026-11-03",
                    "prayer" to "DHUHR",
                    "gender" to "MALE",
                    "burial" to mapOf("kind" to "UNKNOWN"),
                ) + changes,
            )

        private fun publish(
            body: String,
            uid: String = UID,
            contentType: MediaType = MediaType.APPLICATION_JSON,
        ): ResultActionsDsl = post(PATH, body, uid, contentType)

        private fun test(
            body: String,
            uid: String = UID,
        ): ResultActionsDsl = post("$PATH/test", body, uid, MediaType.APPLICATION_JSON)

        private fun post(
            path: String,
            body: String,
            uid: String,
            type: MediaType,
        ): ResultActionsDsl =
            mockMvc.post(path) {
                header(HttpHeaders.AUTHORIZATION, TestIdToken(uid = uid).bearer())
                contentType = type
                content = body
            }

        private fun publishedId(body: String): UUID =
            UUID.fromString(json(publish(body).andExpect { status { isCreated() } })["announcement"]["id"].asString())

        private fun json(result: ResultActionsDsl): JsonNode = jsonMapper.readTree(result.andReturn().response.contentAsString)

        private fun count(): Int = checkNotNull(jdbc.queryForObject("SELECT count(*) FROM announcement", Int::class.java))

        /** The audit rows of [target]: actor, actor id, action and the column names. */
        private fun audit(target: UUID): List<String> =
            jdbc.query(
                "SELECT actor_kind, actor_id, action, changed_fields::text FROM audit_log WHERE target_id = ? ORDER BY occurred_at, id",
                { rs, _ -> "${rs.getString(1)} ${rs.getObject(2)} ${rs.getString(3)} ${rs.getString(4)}" },
                target,
            )

        private companion object {
            const val PATH = "/api/v1/publisher/announcements"
            const val UID = "test-uid-announcements"
            const val UNTRUSTED_UID = "test-uid-announcements-untrusted"
            const val NOBODY_UID = "test-uid-announcements-nobody"
            const val MANAGER = "Fictif Intercommunale des annonces"
            const val MANAGER_KEY = "intercommunale-fictif-annonces"
            const val CEMETERY_KEY = "cimetiere-fictif-annonces"

            val VIEW_PROPERTIES =
                setOf(
                    "id",
                    "shortId",
                    "status",
                    "organization",
                    "mosque",
                    "prayerDate",
                    "prayer",
                    "estimatedTime",
                    "gender",
                    "burial",
                    "ceremonyLanguage",
                    "consentName",
                    "deceasedName",
                    "nameVisibleUntil",
                    "expiresAt",
                    "createdAt",
                    "publishedAt",
                    "correctedAt",
                    "reviewedAt",
                    "withdrawnAt",
                    "withdrawnBy",
                )
        }
    }
