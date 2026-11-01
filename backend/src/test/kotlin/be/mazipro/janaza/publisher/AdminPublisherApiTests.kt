package be.mazipro.janaza.publisher

import be.mazipro.janaza.FIXTURE_CODE
import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.REFERENCE_NAME
import be.mazipro.janaza.REFERENCE_PHONE
import be.mazipro.janaza.TEST_NOW
import be.mazipro.janaza.TestIdToken
import be.mazipro.janaza.audit.AuditAction
import be.mazipro.janaza.audit.AuditActor
import be.mazipro.janaza.audit.AuditLog
import be.mazipro.janaza.audit.AuditTarget
import be.mazipro.janaza.audit.PublisherField
import be.mazipro.janaza.insertAccount
import be.mazipro.janaza.insertOrganization
import be.mazipro.janaza.insertPublisher
import be.mazipro.janaza.publisher.InvitationCode.VALIDITY
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.matchesPattern
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.sql.Timestamp
import java.time.Duration
import java.time.Instant
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The publishers as the team manages them (D2, E1, N7; M2-15 spec, section 5.3, with the privacy review of the sprint 3
 * specs, P3). The admin is an account with is_admin in the database. The clock is fixed on 2026-11-02T08:00:00Z; every
 * test is rolled back.
 */
@Transactional
class AdminPublisherApiTests
    @Autowired
    constructor(
        private val mockMvc: MockMvc,
        private val jdbc: JdbcTemplate,
        private val jsonMapper: JsonMapper,
        private val audit: AuditLog,
    ) : PostgisIntegrationTest() {
        private lateinit var admin: UUID
        private lateinit var mosque: UUID

        @BeforeEach
        fun givenAnAdminAndAMosque() {
            admin = jdbc.insertAccount(ADMIN_UID, admin = true)
            mosque = jdbc.insertOrganization("Fictif Mosquée vérifiée")
        }

        @Test
        fun `D2 creates a publisher verified for 12 months, with an invitation code valid 72 hours shown once`() {
            val body =
                json(
                    create(validBody()).andExpect {
                        status { isCreated() }
                        content { contentTypeCompatibleWith(MediaType.APPLICATION_JSON) }
                        header { string(HttpHeaders.CACHE_CONTROL, "no-cache, no-store, max-age=0, must-revalidate") }
                        jsonPath(
                            "$.invitationCode",
                        ) { value(matchesPattern("^[0-9A-HJKMNP-TV-Z]{4}-[0-9A-HJKMNP-TV-Z]{4}-[0-9A-HJKMNP-TV-Z]{4}$")) }
                        jsonPath("$.invitationExpiresAt") { value("2026-11-05T08:00:00Z") }
                        jsonPath("$.publisher.organization.id") { value(mosque.toString()) }
                        jsonPath("$.publisher.organization.type") { value("MOSQUE") }
                        jsonPath("$.publisher.organization.name") { value("Fictif Mosquée vérifiée") }
                        jsonPath("$.publisher.status") { value("INVITED") }
                        jsonPath("$.publisher.linked") { value(false) }
                        jsonPath("$.publisher.referenceName") { value(REFERENCE_NAME) }
                        jsonPath("$.publisher.referencePhone") { value(REFERENCE_PHONE) }
                        jsonPath("$.publisher.verificationMethod") { value("PHONE_CALL") }
                        jsonPath("$.publisher.verificationKind") { value("BCE") }
                        jsonPath("$.publisher.verificationNumber") { value("0000000000") }
                        jsonPath("$.publisher.verifiedAt") { value("2026-11-02T08:00:00Z") }
                        jsonPath("$.publisher.verifiedBy") { value(admin.toString()) }
                        jsonPath("$.publisher.invitationExpiresAt") { value("2026-11-05T08:00:00Z") }
                        jsonPath("$.publisher.testAnnouncementAt") { value(null) }
                        jsonPath("$.publisher.trustedAt") { value(null) }
                        // 12 months later in Brussels.
                        jsonPath("$.publisher.expiresAt") { value("2027-11-02T08:00:00Z") }
                        jsonPath("$.publisher.revokedAt") { value(null) }
                        jsonPath("$.publisher.purgedAt") { value(null) }
                        jsonPath("$.publisher.createdAt") { value("2026-11-02T08:00:00Z") }
                    },
                )
            val id = UUID.fromString(body["publisher"]["id"].asString())
            assertEquals(7, id.version())
            assertEquals(setOf("publisher", "invitationCode", "invitationExpiresAt"), body.propertyNames().toSet())
            // Never the hash of the code nor the id of the linked account.
            assertEquals(VIEW_PROPERTIES, body["publisher"].propertyNames().toSet())

            val row = jdbc.queryForMap("SELECT * FROM publisher WHERE id = ?", id)
            val code = body["invitationCode"].asString()
            assertEquals(InvitationCode.hash(checkNotNull(InvitationCode.normalize(code))), row["invitation_code_hash"])
            assertFalse(row.values.any { it == code || it == code.replace("-", "") }, "the code itself is never stored")
            assertEquals(admin, row["verified_by"])
            assertEquals(TEST_NOW, (row["verified_at"] as Timestamp).toInstant())
            assertEquals(TEST_NOW, (row["created_at"] as Timestamp).toInstant())
            assertNull(row["account_id"])
            assertEquals(listOf("PUBLISHER_CREATED"), actions(id))
        }

        @Test
        fun `D2 N7 trims the name and normalizes the phone and the number, P3 writing BE, dots and spaces away`() {
            val id =
                createdId(
                    validBody(
                        referenceName = "  $REFERENCE_NAME  ",
                        referencePhone = "+32 000.00.00.01",
                        verificationKind = "MONITEUR",
                        verificationNumber = "BE 0123.456.789",
                    ),
                )

            val row =
                jdbc.queryForMap(
                    "SELECT reference_name, reference_phone, verification_kind, verification_number FROM publisher WHERE id = ?",
                    id,
                )
            assertEquals(
                mapOf<String, Any>(
                    "reference_name" to REFERENCE_NAME,
                    "reference_phone" to REFERENCE_PHONE,
                    "verification_kind" to "MONITEUR",
                    "verification_number" to "0123456789",
                ),
                row,
            )
        }

        @Test
        fun `D2 reports every invalid field at once, never quoting a value`() {
            val sent =
                """
                {"organizationId": "$mosque", "referenceName": "F", "referencePhone": "0470 12 34", "verificationMethod": "TELEPHONE",
                 "verificationKind": "RRN", "verificationNumber": "Fictif 85.07.30-033.61", "Fictif Clé": 1, "note": "x"}
                """

            val answer =
                create(sent)
                    .andExpect {
                        status { isBadRequest() }
                        jsonPath("$.type") { value("/problems/invalid-parameter") }
                    }.andReturn()
                    .response.contentAsString

            // Every error, the unknown properties first, in any order (Jackson collects them as it likes).
            assertEquals(setOf("body: unknown property", "note: unknown property"), errors(answer).take(2).toSet())
            assertEquals(
                listOf(
                    "referenceName: must be 2 to 100 characters",
                    "referencePhone: must be an E.164 number",
                    "verificationMethod: must be one of PHONE_CALL, DOCUMENT, IN_PERSON",
                    "verificationKind: must be one of BCE, MONITEUR",
                    "verificationNumber: must be a 10-digit BCE number or Moniteur belge numac",
                ),
                errors(answer).drop(2),
            )
            listOf("Fictif", "0470", "TELEPHONE", "RRN", "85.07").forEach { assertFalse(it in answer, it) }
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM publisher WHERE organization_id = ?", Int::class.java, mosque))
        }

        @Test
        fun `D2 requires every field, and refuses control characters in the name`() {
            create("{}").andExpect { status { isBadRequest() } }.let { result ->
                assertEquals(
                    setOf(
                        "organizationId: is required",
                        "referenceName: is required",
                        "referencePhone: is required",
                        "verificationMethod: is required",
                        "verificationKind: is required",
                        "verificationNumber: is required",
                    ),
                    errors(result.andReturn().response.contentAsString).toSet(),
                )
            }
            create(validBody(referenceName = "Fictif\\u0007Référent")).andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].parameter") { value("referenceName") }
                jsonPath("$.errors[0].message") { value("must not contain control characters") }
            }
        }

        @Test
        fun `P3 R19 reads the number with or without BE, dots and spaces, and refuses anything else without quoting it`() {
            listOf("BE 0123.456.789", "0123 456 789", "0123456789").forEach { number ->
                val id = createdId(validBody(organizationId = org(), verificationNumber = number))
                assertEquals(
                    "0123456789",
                    jdbc.queryForObject("SELECT verification_number FROM publisher WHERE id = ?", String::class.java, id),
                    number,
                )
            }
            listOf("Fictif Nom", "012345678", "01234567890").forEach { number ->
                create(validBody(verificationNumber = number)).andExpect {
                    status { isBadRequest() }
                    jsonPath("$.errors.length()") { value(1) }
                    jsonPath("$.errors[0].parameter") { value("verificationNumber") }
                    jsonPath("$.errors[0].message") { value("must be a 10-digit BCE number or Moniteur belge numac") }
                    content { string(not(containsString(number))) }
                }
            }
        }

        @Test
        fun `D2 accepts mosques and funeral homes of the directory only`() {
            val funeralHome = jdbc.insertOrganization("Fictif Pompes funèbres", type = "FUNERAL_HOME")
            createdId(validBody(organizationId = funeralHome)).let { id ->
                assertEquals(
                    "FUNERAL_HOME",
                    jdbc.queryForObject("SELECT organization_type FROM publisher WHERE id = ?", String::class.java, id),
                )
            }

            val refused =
                listOf(
                    jdbc.insertOrganization("Fictif Commune", type = "COMMUNE", commune = "21004"),
                    jdbc.insertOrganization("Fictif Mosquée retirée", withdrawn = true),
                    UUID.randomUUID(),
                )
            refused.forEach { organization ->
                create(validBody(organizationId = organization)).andExpect {
                    status { isBadRequest() }
                    jsonPath("$.errors.length()") { value(1) }
                    jsonPath("$.errors[0].parameter") { value("organizationId") }
                    jsonPath("$.errors[0].message") { value("unknown organization") }
                }
            }
        }

        @Test
        fun `lists the publishers, most recent first, with a cursor and an organization filter`() {
            val other = jdbc.insertOrganization("Fictif Autre mosquée")
            val oldest = jdbc.insertPublisher(mosque, code = "AAAAAAAAAAAA", createdAt = TEST_NOW.minus(Duration.ofDays(3)))
            val middle = jdbc.insertPublisher(other, code = "BBBBBBBBBBBB", createdAt = TEST_NOW.minus(Duration.ofDays(2)))
            val newest = jdbc.insertPublisher(mosque, code = "CCCCCCCCCCCC", createdAt = TEST_NOW.minus(Duration.ofDays(1)))

            val first = json(list("limit" to "2").andExpect { status { isOk() } })
            assertEquals(listOf(newest, middle), ids(first))
            assertTrue(first["pagination"]["hasMore"].asBoolean())
            val second = json(list("limit" to "2", "cursor" to first["pagination"]["nextCursor"].asString()))
            assertEquals(listOf(oldest), ids(second).filter { it in setOf(oldest, middle, newest) })
            assertFalse(second["pagination"]["hasMore"].asBoolean())
            assertTrue(second["pagination"]["nextCursor"].isNull)

            assertEquals(listOf(newest, oldest), ids(json(list("organizationId" to mosque.toString()))))
            assertEquals(VIEW_PROPERTIES, json(list())["data"][0].propertyNames().toSet())
        }

        @Test
        fun `refuses an invalid limit, cursor or organization id`() {
            listOf(
                listOf("limit" to "0") to "limit",
                listOf("limit" to "101") to "limit",
                listOf("limit" to "x") to "limit",
                listOf("cursor" to "not-a-cursor") to "cursor",
                listOf("organizationId" to "not-a-uuid") to "organizationId",
            ).forEach { (params, parameter) ->
                list(*params.toTypedArray()).andExpect {
                    status { isBadRequest() }
                    jsonPath("$.errors[0].parameter") { value(parameter) }
                }
            }
        }

        @Test
        fun `gets a publisher, and answers 404 for an unknown one`() {
            val id = jdbc.insertPublisher(mosque)

            get(id).andExpect {
                status { isOk() }
                jsonPath("$.id") { value(id.toString()) }
                jsonPath("$.status") { value("INVITED") }
            }
            get(UUID.randomUUID()).andExpect {
                status { isNotFound() }
                jsonPath("$.type") { value("/problems/not-found") }
                jsonPath("$.detail") { value("No publisher has this id") }
            }
        }

        @Test
        fun `D2 issues a new invitation code that replaces the previous one`() {
            val id = jdbc.insertPublisher(mosque, invitationExpiresAt = TEST_NOW.minusSeconds(1))
            get(id).andExpect { jsonPath("$.status") { value("INVITATION_EXPIRED") } }

            val code =
                json(
                    action(id, "invitation").andExpect {
                        status { isCreated() }
                        jsonPath("$.invitationExpiresAt") { value(TEST_NOW.plus(VALIDITY).toString()) }
                        jsonPath("$.length()") { value(2) }
                    },
                )["invitationCode"].asString()

            val hash = jdbc.queryForObject("SELECT invitation_code_hash FROM publisher WHERE id = ?", String::class.java, id)
            assertEquals(InvitationCode.hash(checkNotNull(InvitationCode.normalize(code))), hash)
            assertNotEquals(InvitationCode.hash(FIXTURE_CODE), hash)
            get(id).andExpect { jsonPath("$.status") { value("INVITED") } }
            assertEquals(listOf("PUBLISHER_INVITATION_RENEWED"), actions(id))
        }

        @Test
        fun `D2 refuses a new code for a publisher linked, even with its account deleted since, revoked, expired or purged`() {
            val account = jdbc.insertAccount("test-uid-linked")
            mapOf(
                jdbc.insertPublisher(mosque, accountId = account) to "the publisher is already linked to an account",
                // Linked once, then its account deleted: no code, no account.
                jdbc.insertPublisher(org(), code = null) to "the publisher was linked to an account that no longer exists",
                jdbc.insertPublisher(org(), code = "AAAAAAAAAAAA", revokedAt = TEST_NOW, purgedAt = TEST_NOW) to "the publisher is revoked",
                jdbc.insertPublisher(org(), code = "BBBBBBBBBBBB", verifiedAt = TEST_NOW.minus(Duration.ofDays(366))) to
                    "the verification of the publisher has expired",
                jdbc.insertPublisher(org(), purgedAt = TEST_NOW) to "the publisher is purged",
            ).forEach { (id, detail) ->
                action(id, "invitation").andExpect {
                    status { isConflict() }
                    jsonPath("$.type") { value("/problems/conflict") }
                    jsonPath("$.detail") { value(detail) }
                }
            }
            action(UUID.randomUUID(), "invitation").andExpect { status { isNotFound() } }
        }

        @Test
        fun `E1 refuses to confirm a publisher before its test announcement, or one that is not active`() {
            val account = jdbc.insertAccount("test-uid-publisher")
            val linked = linked(mosque, account, linkedAt = TEST_NOW.minusSeconds(60))
            action(linked, "trust").andExpect {
                status { isConflict() }
                jsonPath("$.detail") { value("the test announcement has not been made by the linked account") }
            }
            listOf(
                jdbc.insertPublisher(org(), testAnnouncementAt = TEST_NOW),
                jdbc.insertPublisher(org(), accountId = account, testAnnouncementAt = TEST_NOW, revokedAt = TEST_NOW),
                jdbc.insertPublisher(org(withdrawn = true), accountId = account, testAnnouncementAt = TEST_NOW),
            ).forEach { id ->
                action(id, "trust").andExpect {
                    status { isConflict() }
                    jsonPath("$.detail") { value("the publisher is not active") }
                }
            }
            assertNull(jdbc.queryForObject("SELECT trusted_at FROM publisher WHERE id = ?", Timestamp::class.java, linked))
        }

        @Test
        fun `E1 P5_2 refuses a test announcement made before the latest link of an account, by someone else`() {
            val account = jdbc.insertAccount("test-uid-publisher")
            // Made at 07:55, but an account was linked at 07:59: the announcement was not made by that account.
            val id = linked(mosque, account, linkedAt = TEST_NOW.minusSeconds(60), testAnnouncementAt = TEST_NOW.minusSeconds(300))
            action(id, "trust").andExpect {
                status { isConflict() }
                jsonPath("$.detail") { value("the test announcement has not been made by the linked account") }
            }
            // At the same time as the link: not after it either.
            val same = linked(org(), account, linkedAt = TEST_NOW.minusSeconds(60), testAnnouncementAt = TEST_NOW.minusSeconds(60))
            action(same, "trust").andExpect { status { isConflict() } }
            // A row linked without any trace in the audit (by SQL) cannot be confirmed.
            val untraced = jdbc.insertPublisher(org(), accountId = account, testAnnouncementAt = TEST_NOW)
            action(untraced, "trust").andExpect { status { isConflict() } }
        }

        @Test
        fun `E1 confirms a publisher after its test announcement, once`() {
            val id =
                linked(
                    mosque,
                    jdbc.insertAccount("test-uid-publisher"),
                    linkedAt = TEST_NOW.minusSeconds(60),
                    testAnnouncementAt = TEST_NOW,
                )

            repeat(2) {
                action(id, "trust").andExpect {
                    status { isOk() }
                    jsonPath("$.status") { value("TRUSTED") }
                    jsonPath("$.trustedAt") { value("2026-11-02T08:00:00Z") }
                    jsonPath("$.linked") { value(true) }
                }
            }
            assertEquals(listOf("PUBLISHER_LINKED", "PUBLISHER_TRUSTED"), actions(id))
        }

        @Test
        fun `D2 E1 a person whose row was revoked is verified again with the same account, and tests again before the trust`() {
            val account = jdbc.insertAccount(RELINKED_UID)
            val revoked = linked(mosque, account, linkedAt = TEST_NOW.minusSeconds(120), testAnnouncementAt = TEST_NOW.minusSeconds(60))
            action(revoked, "trust").andExpect { status { isOk() } }
            action(revoked, "revocation").andExpect { status { isOk() } }

            val created = json(create(validBody()).andExpect { status { isCreated() } })
            val renewed = UUID.fromString(created["publisher"]["id"].asString())
            mockMvc
                .post("/api/v1/me/invitation") {
                    header(HttpHeaders.AUTHORIZATION, TestIdToken(uid = RELINKED_UID).bearer())
                    contentType = MediaType.APPLICATION_JSON
                    content = jsonMapper.writeValueAsString(mapOf("code" to created["invitationCode"].asString()))
                }.andExpect {
                    status { isOk() }
                    jsonPath("$.publishers.length()") { value(1) }
                    jsonPath("$.publishers[0].id") { value(renewed.toString()) }
                    jsonPath("$.publishers[0].testAnnouncementAt") { value(null) }
                    jsonPath("$.publishers[0].trustedAt") { value(null) }
                }

            // The new row has neither the test nor the trust of the revoked one: a new test announcement first.
            action(renewed, "trust").andExpect {
                status { isConflict() }
                jsonPath("$.detail") { value("the test announcement has not been made by the linked account") }
            }
            // The test announcement made a minute after the link (the clock of the tests does not move).
            jdbc.update("UPDATE publisher SET test_announcement_at = ? WHERE id = ?", Timestamp.from(TEST_NOW.plusSeconds(60)), renewed)
            action(renewed, "trust").andExpect {
                status { isOk() }
                jsonPath("$.status") { value("TRUSTED") }
            }
            assertEquals(listOf("PUBLISHER_CREATED", "PUBLISHER_LINKED", "PUBLISHER_TRUSTED"), actions(renewed))
            assertEquals(
                2,
                jdbc.queryForObject(
                    "SELECT count(*) FROM publisher WHERE account_id = ? AND organization_id = ?",
                    Int::class.java,
                    account,
                    mosque,
                ),
            )
        }

        @Test
        fun `D2 an account already on an active row of the organization still gets 409 for a second invitation`() {
            val account = jdbc.insertAccount(RELINKED_UID)
            linked(mosque, account, linkedAt = TEST_NOW.minusSeconds(60))
            val code = json(create(validBody()).andExpect { status { isCreated() } })["invitationCode"].asString()

            mockMvc
                .post("/api/v1/me/invitation") {
                    header(HttpHeaders.AUTHORIZATION, TestIdToken(uid = RELINKED_UID).bearer())
                    contentType = MediaType.APPLICATION_JSON
                    content = jsonMapper.writeValueAsString(mapOf("code" to code))
                }.andExpect {
                    status { isConflict() }
                    jsonPath("$.detail") { value("this account already publishes for this organization") }
                }
        }

        @Test
        fun `N7 ADR 0003 revocation purges the reference person and the code at once, idempotent`() {
            val id = jdbc.insertPublisher(mosque)

            repeat(2) {
                action(id, "revocation").andExpect {
                    status { isOk() }
                    jsonPath("$.status") { value("REVOKED") }
                    jsonPath("$.referenceName") { value(null) }
                    jsonPath("$.referencePhone") { value(null) }
                    jsonPath("$.invitationExpiresAt") { value(null) }
                    jsonPath("$.revokedAt") { value("2026-11-02T08:00:00Z") }
                    jsonPath("$.purgedAt") { value("2026-11-02T08:00:00Z") }
                }
            }

            val row = jdbc.queryForMap("SELECT * FROM publisher WHERE id = ?", id)
            listOf("reference_name", "reference_phone", "invitation_code_hash", "invitation_expires_at").forEach { assertNull(row[it], it) }
            assertEquals(listOf("PUBLISHER_REVOKED", "PUBLISHER_PURGED"), actions(id))
            assertEquals(
                listOf("{revoked_at}", "{invitation_code_hash,invitation_expires_at,purged_at,reference_name,reference_phone}"),
                jdbc.queryForList(
                    "SELECT changed_fields::text FROM audit_log WHERE target_id = ? ORDER BY action DESC",
                    String::class.java,
                    id,
                ),
            )
        }

        @Test
        fun `N7 revoking a publisher already purged keeps the time of its purge, and audits the revocation only`() {
            val purgedAt = TEST_NOW.minus(Duration.ofDays(10))
            val id = jdbc.insertPublisher(mosque, purgedAt = purgedAt)

            action(id, "revocation").andExpect {
                jsonPath("$.purgedAt") { value(purgedAt.toString()) }
                jsonPath("$.revokedAt") { value(TEST_NOW.toString()) }
            }
            assertEquals(listOf("PUBLISHER_REVOKED"), actions(id))
        }

        @Test
        fun `E3 ADR 0003 audits each action with the admin as the actor and column names only, never a value`() {
            val created = json(create(validBody()).andExpect { status { isCreated() } })
            val id = UUID.fromString(created["publisher"]["id"].asString())
            action(id, "invitation").andExpect { status { isCreated() } }
            val code = json(action(id, "invitation"))["invitationCode"].asString()
            mockMvc
                .post("/api/v1/me/invitation") {
                    header(HttpHeaders.AUTHORIZATION, TestIdToken(uid = "test-uid-publisher").bearer())
                    contentType = MediaType.APPLICATION_JSON
                    content = """{"code": "$code"}"""
                }.andExpect { status { isOk() } }
            // After the link at TEST_NOW, as M2-17 will record it.
            jdbc.update("UPDATE publisher SET test_announcement_at = ? WHERE id = ?", Timestamp.from(TEST_NOW.plusSeconds(60)), id)
            action(id, "trust").andExpect { status { isOk() } }
            action(id, "revocation").andExpect { status { isOk() } }

            val rows = jdbc.queryForList("SELECT * FROM audit_log WHERE target_id = ? ORDER BY id", id)
            assertEquals(
                listOf(
                    "PUBLISHER_CREATED",
                    "PUBLISHER_INVITATION_RENEWED",
                    "PUBLISHER_INVITATION_RENEWED",
                    "PUBLISHER_LINKED",
                    "PUBLISHER_TRUSTED",
                    "PUBLISHER_REVOKED",
                    "PUBLISHER_PURGED",
                ),
                rows.map { it["action"] },
            )
            val publisherAccount = jdbc.queryForObject("SELECT id FROM account WHERE firebase_uid = 'test-uid-publisher'", UUID::class.java)
            assertEquals(listOf(admin, admin, admin, publisherAccount, admin, admin, admin), rows.map { it["actor_id"] })
            assertTrue(rows.all { it["actor_kind"] == "ACCOUNT" && it["target_kind"] == "PUBLISHER" })
            // The whole table, as text: no value of the scenario, nor any other test's.
            val table = jdbc.queryForList("SELECT audit_log::text FROM audit_log", String::class.java).joinToString("\n")
            listOf("Fictif", REFERENCE_PHONE, "0000000000", code, code.replace("-", "")).forEach { assertFalse(it in table, it) }
        }

        /** A publisher of [organization] linked to [account] at [linkedAt], as the redemption of its code records it. */
        private fun linked(
            organization: UUID,
            account: UUID,
            linkedAt: Instant,
            testAnnouncementAt: Instant? = null,
        ): UUID {
            val id = jdbc.insertPublisher(organization, accountId = account, testAnnouncementAt = testAnnouncementAt)
            audit.record(
                AuditActor.Account(account),
                AuditAction.PUBLISHER_LINKED,
                AuditTarget.publisher(id),
                setOf(PublisherField.ACCOUNT_ID),
                linkedAt,
            )
            return id
        }

        private fun org(withdrawn: Boolean = false): UUID =
            jdbc.insertOrganization("Fictif Mosquée ${UUID.randomUUID()}", withdrawn = withdrawn)

        @Suppress("LongParameterList")
        private fun validBody(
            organizationId: UUID = mosque,
            referenceName: String = REFERENCE_NAME,
            referencePhone: String = REFERENCE_PHONE,
            verificationKind: String = "BCE",
            verificationNumber: String = "0000000000",
        ): String =
            """
            {"organizationId": "$organizationId", "referenceName": "$referenceName", "referencePhone": "$referencePhone",
             "verificationMethod": "PHONE_CALL", "verificationKind": "$verificationKind", "verificationNumber": "$verificationNumber"}
            """

        private fun create(body: String): ResultActionsDsl =
            mockMvc.post(PUBLISHERS) {
                header(HttpHeaders.AUTHORIZATION, ADMIN.bearer())
                contentType = MediaType.APPLICATION_JSON
                content = body
            }

        private fun createdId(body: String): UUID =
            UUID.fromString(json(create(body).andExpect { status { isCreated() } })["publisher"]["id"].asString())

        private fun list(vararg params: Pair<String, String>): ResultActionsDsl =
            mockMvc.get(PUBLISHERS) {
                header(HttpHeaders.AUTHORIZATION, ADMIN.bearer())
                params.forEach { (name, value) -> param(name, value) }
            }

        private fun get(id: UUID): ResultActionsDsl = mockMvc.get("$PUBLISHERS/$id") { header(HttpHeaders.AUTHORIZATION, ADMIN.bearer()) }

        private fun action(
            id: UUID,
            name: String,
        ): ResultActionsDsl = mockMvc.post("$PUBLISHERS/$id/$name") { header(HttpHeaders.AUTHORIZATION, ADMIN.bearer()) }

        private fun json(result: ResultActionsDsl): JsonNode = jsonMapper.readTree(result.andReturn().response.contentAsString)

        private fun ids(page: JsonNode): List<UUID> = page["data"].values().map { UUID.fromString(it["id"].asString()) }

        private fun errors(answer: String): List<String> =
            jsonMapper.readTree(answer)["errors"].values().map { "${it["parameter"].asString()}: ${it["message"].asString()}" }

        private fun actions(target: UUID): List<String?> =
            jdbc.queryForList("SELECT action FROM audit_log WHERE target_id = ? ORDER BY id", String::class.java, target)

        private companion object {
            const val ADMIN_UID = "test-uid-admin"
            const val RELINKED_UID = "test-uid-publisher-relinked"
            const val PUBLISHERS = "/api/v1/admin/publishers"
            val ADMIN = TestIdToken(uid = ADMIN_UID)
            val VIEW_PROPERTIES =
                setOf(
                    "id",
                    "organization",
                    "status",
                    "linked",
                    "referenceName",
                    "referencePhone",
                    "verificationMethod",
                    "verificationKind",
                    "verificationNumber",
                    "verifiedAt",
                    "verifiedBy",
                    "invitationExpiresAt",
                    "testAnnouncementAt",
                    "trustedAt",
                    "expiresAt",
                    "revokedAt",
                    "purgedAt",
                    "createdAt",
                )
        }
    }
