package be.mazipro.janaza.announcement.lifecycle

import be.mazipro.janaza.FIXTURE_WITHDRAWAL_TOKEN
import be.mazipro.janaza.MutableClock
import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.SECRET_COMMENT
import be.mazipro.janaza.TEST_NOW
import be.mazipro.janaza.announcement.AnnouncementStatus
import be.mazipro.janaza.announcement.WithdrawnBy
import be.mazipro.janaza.announcement.rules.AnnouncementPatch
import be.mazipro.janaza.api.ConflictException
import be.mazipro.janaza.api.InvalidParameterException
import be.mazipro.janaza.api.NotFoundException
import be.mazipro.janaza.api.ParameterError
import be.mazipro.janaza.audit.AnnouncementField
import be.mazipro.janaza.audit.AuditActor
import be.mazipro.janaza.audit.AuditLog
import be.mazipro.janaza.auditOf
import be.mazipro.janaza.insertAccount
import be.mazipro.janaza.insertAnnouncement
import be.mazipro.janaza.insertAnnouncementReport
import be.mazipro.janaza.insertCemetery
import be.mazipro.janaza.insertOrganization
import be.mazipro.janaza.insertPublisher
import be.mazipro.janaza.publisher.PublisherRepository
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.context.ApplicationEventPublisher
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.node.ObjectNode
import java.sql.Timestamp
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The transitions of M2-18 and M2-19 on the single writer of the announcement table (ADR 0003, points 4 to 6; M2-18 and
 * M2-19 spec, sections 3 to 6 and 9): each on the locked row, published and live, with its audit and its event, the
 * comments of the reports purged with the name (S1). The clock is moved by hand; every test is rolled back.
 */
@Transactional
@RecordApplicationEvents
@ExtendWith(OutputCaptureExtension::class)
class AnnouncementChangeTransitionsTests
    @Autowired
    constructor(
        private val jdbc: JdbcTemplate,
        private val repository: AnnouncementRepository,
        private val publishers: PublisherRepository,
        private val audit: AuditLog,
        private val eventPublisher: ApplicationEventPublisher,
        private val jsonMapper: JsonMapper,
    ) : PostgisIntegrationTest() {
        @Autowired
        private lateinit var events: ApplicationEvents

        private val clock = MutableClock(TEST_NOW)
        private lateinit var transitions: AnnouncementTransitions
        private lateinit var mosque: UUID
        private lateinit var publisher: UUID
        private lateinit var actor: AuditActor

        @BeforeEach
        fun givenAPublisher() {
            mosque = jdbc.insertOrganization("Fictif Mosquée des changements")
            publisher =
                jdbc.insertPublisher(mosque, accountId = jdbc.insertAccount(UID), testAnnouncementAt = TEST_NOW, trustedAt = TEST_NOW)
            actor = AuditActor.Publisher(publisher)
            transitions = AnnouncementTransitions(repository, publishers, { "ZZZZZZZZZZ" }, audit, eventPublisher, clock)
        }

        @Test
        fun `C5 E3 a correction writes only what changes, corrected_at, two audit rows and one event per kind`() {
            val id = announcement(deceasedDisplay = NAME, reviewedAt = TEST_NOW.minusSeconds(60), estimatedTime = LocalTime.of(13, 30))

            val record =
                transitions.correct(id, patch("""{"prayerDate": "2026-11-04", "prayer": "ASR", "deceasedName": "Fictif Exemplé"}"""), actor)

            assertEquals(LocalDate.of(2026, 11, 4), record.prayerDate)
            assertEquals("Fictif Exemplé", record.deceasedDisplay)
            assertEquals(TEST_NOW, record.correctedAt)
            assertNull(record.reviewedAt)
            assertEquals(LocalTime.of(13, 30), record.estimatedTime)
            // The deadlines follow the postponement: generated columns.
            assertEquals(Instant.parse("2026-11-05T23:00:00Z"), record.nameExpiresAt)
            assertEquals(Instant.parse("2026-11-10T23:00:00Z"), record.expiresAt)
            assertEquals(
                listOf(
                    "PUBLISHER $publisher ANNOUNCEMENT_POSTPONED {prayer_date}",
                    "PUBLISHER $publisher ANNOUNCEMENT_CORRECTED {deceased_display,prayer,reviewed_at}",
                ),
                jdbc.auditOf(id),
            )
            assertEquals(
                listOf(
                    AnnouncementEvent.Updated(id, UpdateKind.POSTPONEMENT),
                    AnnouncementEvent.Updated(id, UpdateKind.CORRECTION),
                    AnnouncementEvent.Updated(id, UpdateKind.NAME_SPELLING),
                ),
                events.stream(AnnouncementEvent::class.java).toList(),
            )
        }

        @Test
        fun `M2-18 an empty correction writes nothing, audits nothing and publishes nothing`() {
            val id = announcement()

            val record = transitions.correct(id, patch("""{"prayer": "DHUHR"}"""), actor)

            assertNull(record.correctedAt)
            assertEquals(emptyList(), jdbc.auditOf(id))
            assertEquals(0L, events.stream(AnnouncementEvent::class.java).count())
        }

        @Test
        fun `C5 postpones until the last minute of the prayer day in Brussels, not at midnight`() {
            val id = announcement(prayerDate = LocalDate.of(2026, 11, 3))
            clock.now = Instant.parse("2026-11-03T22:59:00Z")

            assertEquals(LocalDate.of(2026, 11, 4), transitions.correct(id, patch("""{"prayerDate": "2026-11-04"}"""), actor).prayerDate)

            clock.now = Instant.parse("2026-11-04T23:00:00Z")
            val refused =
                assertFailsWith<InvalidParameterException> { transitions.correct(id, patch("""{"prayerDate": "2026-11-05"}"""), actor) }
            assertEquals("prayerDate", refused.parameter)
        }

        @Test
        fun `M2-18 a postponement, a mosque and a cemetery are looked up in the directory`() {
            val other = jdbc.insertOrganization("Fictif Autre mosquée des changements")
            jdbc.insertOrganization(MANAGER, type = "INTERCOMMUNALE", commune = null, contentKey = MANAGER_KEY)
            jdbc.insertCemetery(CEMETERY_KEY, "Fictif Cimetière des changements", MANAGER_KEY)
            val id = announcement()

            val record =
                transitions.correct(
                    id,
                    patch("""{"mosqueId": "$other", "burial": {"kind": "CEMETERY", "cemeteryKey": "$CEMETERY_KEY"}}"""),
                    actor,
                )

            assertEquals(other, record.mosque.id)
            assertEquals(CEMETERY_KEY, record.cemetery?.key)
            assertEquals(
                listOf(AnnouncementEvent.Updated(id, UpdateKind.CORRECTION)),
                events.stream(AnnouncementEvent::class.java).toList(),
            )
        }

        @Test
        fun `M2-18 every error of the body and of the rules at once, nothing written`() {
            val id = announcement()

            val refused =
                assertFailsWith<InvalidParameterException> {
                    transitions.correct(
                        id,
                        patch("""{"prayerDate": "2026-11-01", "mosqueId": "${UUID.randomUUID()}", "gender": 1}"""),
                        actor,
                    )
                }

            assertEquals(listOf("prayerDate", "mosqueId", "gender"), refused.errors.map { it.parameter })
            assertEquals(emptyList(), jdbc.auditOf(id))
        }

        @Test
        fun `M2-16 a name the guard refuses is reported on deceasedName, logged without the name`(output: CapturedOutput) {
            val id = announcement(deceasedDisplay = NAME)
            val notFictitious = listOf("Garde", "Fictif").joinToString(" ")

            val refused =
                assertFailsWith<InvalidParameterException> {
                    transitions.correct(id, patch(jsonMapper.writeValueAsString(mapOf("deceasedName" to notFictitious))), actor)
                }

            assertEquals(listOf(ParameterError("deceasedName", "outside production, a name must start with \"Fictif\"")), refused.errors)
            assertEquals(1, output.out.lines().count { "Non-production name guard refused a name: check JANAZA_ENVIRONMENT" in it })
            assertFalse("Garde" in output.toString())
        }

        @Test
        fun `ADR 0003 any other refusal of a correction goes on, its exception without value`() {
            val id = announcement()

            val refused =
                assertFailsWith<DataIntegrityViolationException> {
                    repository.correct(id, mapOf(AnnouncementField.ESTIMATED_TIME to LocalTime.of(13, 30, 17)), TEST_NOW)
                }

            assertFalse("13:30:17" in refused.stackTraceToString())
        }

        @Test
        fun `M2-18 404 for an unknown announcement, 409 once withdrawn or past its end, for every transition`() {
            val withdrawn = announcement(shortId = "Withdrawn0", token = "Fictif0Token0Retrait01")
            transitions.withdraw(withdrawn, WithdrawnBy.PUBLISHER, actor)
            val expired = announcement(shortId = "Expired000", token = "Fictif0Token0Retrait02")
            val calls: List<(UUID) -> Unit> =
                listOf(
                    { transitions.correct(it, patch("{}"), actor) },
                    { transitions.anonymise(it, actor) },
                    { transitions.withdraw(it, WithdrawnBy.TEAM, actor) },
                    { transitions.regenerateWithdrawalLink(it, actor) },
                )

            calls.forEach { call ->
                assertEquals("No announcement has this id", assertFailsWith<NotFoundException> { call(UUID.randomUUID()) }.message)
                assertEquals("the announcement is no longer published", assertFailsWith<ConflictException> { call(withdrawn) }.message)
            }
            clock.now = repository.get(expired).expiresAt
            calls.forEach { call -> assertFailsWith<ConflictException> { call(expired) } }
        }

        @Test
        fun `ADR 0003 S1 anonymises a named announcement, purges the comments of its reports only, once`() {
            val id = announcement(deceasedDisplay = NAME)
            val other = announcement(shortId = "OtherAnnc0", token = "Fictif0Token0Retrait03")
            val report = jdbc.insertAnnouncementReport(id, repository.get(id).expiresAt)
            val untouched = jdbc.insertAnnouncementReport(other, repository.get(other).expiresAt)

            val result = transitions.anonymise(id, actor)

            assertTrue(result.changed)
            assertNull(result.record.deceasedDisplay)
            assertFalse(result.record.consentName)
            assertEquals("2026-10-28", result.record.consentTextVersion)
            assertEquals(listOf(null, TEST_NOW), reportState(report))
            assertEquals(listOf(SECRET_COMMENT, null), reportState(untouched))
            assertEquals(listOf("PUBLISHER $publisher ANNOUNCEMENT_ANONYMISED {consent_name,deceased_display}"), jdbc.auditOf(id))
            assertEquals(listOf(AnnouncementEvent.Anonymised(id)), events.stream(AnnouncementEvent::class.java).toList())

            val again = transitions.anonymise(id, actor)
            assertFalse(again.changed)
            assertEquals(1, jdbc.auditOf(id).size)
            // A name never comes back (trigger of V10), even through a correction.
            val refused =
                assertFailsWith<InvalidParameterException> {
                    transitions.correct(
                        id,
                        patch("""{"deceasedName": "Fictif Exemple"}"""),
                        actor,
                    )
                }
            assertEquals("a name cannot be added after publication", refused.errors.single().message)
        }

        @Test
        fun `C6 ADR 0003 S1 a withdrawal purges the row and the comments at once, audited with its actor`() {
            val id =
                announcement(
                    deceasedDisplay = NAME,
                    estimatedTime = LocalTime.of(13, 30),
                    ceremonyLanguage = "ar",
                    burialKind = "REPATRIATION",
                    country = "MA",
                )
            val report = jdbc.insertAnnouncementReport(id, repository.get(id).expiresAt)

            val record = transitions.withdraw(id, WithdrawnBy.RELATIVE, AuditActor.RelativeLink)

            assertEquals(AnnouncementStatus.WITHDRAWN, record.status)
            assertEquals(WithdrawnBy.RELATIVE, record.withdrawnBy)
            assertEquals(TEST_NOW, record.withdrawnAt)
            assertEquals(TEST_NOW, record.purgedAt)
            val row =
                jdbc.queryForMap(
                    """
                    SELECT deceased_display, gender, withdrawal_token_hash, burial_cemetery_key, repatriation_country,
                           ceremony_language, estimated_time FROM announcement WHERE id = ?
                    """,
                    id,
                )
            assertEquals(List<Any?>(7) { null }, row.values.toList())
            assertEquals(listOf(null, TEST_NOW), reportState(report))
            assertEquals(
                listOf(
                    "RELATIVE_LINK null ANNOUNCEMENT_WITHDRAWN {burial_cemetery_key,ceremony_language,deceased_display,estimated_time," +
                        "gender,purged_at,repatriation_country,status,withdrawal_token_hash,withdrawn_at,withdrawn_by}",
                ),
                jdbc.auditOf(id),
            )
            assertEquals(listOf(AnnouncementEvent.Withdrawn(id)), events.stream(AnnouncementEvent::class.java).toList())
            assertNull(repository.liveByWithdrawalToken(WithdrawalToken.hash(FIXTURE_WITHDRAWAL_TOKEN), TEST_NOW))
        }

        @Test
        fun `C6 R7 a new withdrawal link replaces the previous one, audited without value`() {
            val id = announcement()

            val token = transitions.regenerateWithdrawalLink(id, actor)

            assertNull(repository.liveByWithdrawalToken(WithdrawalToken.hash(FIXTURE_WITHDRAWAL_TOKEN), TEST_NOW))
            assertEquals(id, repository.liveByWithdrawalToken(token.hash, TEST_NOW)?.id)
            assertEquals(id, repository.lockLiveByWithdrawalToken(token.hash, TEST_NOW))
            assertEquals(listOf("PUBLISHER $publisher WITHDRAWAL_LINK_REGENERATED {withdrawal_token_hash}"), jdbc.auditOf(id))
            assertFalse(token.token in jdbc.queryForList("SELECT * FROM audit_log WHERE target_id = ?", id).toString())
            assertEquals(0L, events.stream(AnnouncementEvent::class.java).count())
        }

        @Test
        fun `M2-19 S10 a report finds a published live announcement by its short id, named only while the name is shown`() {
            val named = announcement(deceasedDisplay = NAME)
            val anonymous = announcement(shortId = "Anonymous0", token = "Fictif0Token0Retrait04")
            val expiresAt = repository.get(named).expiresAt

            assertEquals(
                ReportableAnnouncement(named, mosque, expiresAt, named = true),
                repository.lockReportable(SHORT_ID, TEST_NOW),
            )
            assertEquals(false, repository.lockReportable("Anonymous0", TEST_NOW)?.named)
            assertEquals(false, repository.lockReportable(SHORT_ID, repository.get(named).nameExpiresAt)?.named)
            assertNull(repository.lockReportable(SHORT_ID, expiresAt))
            assertNull(repository.lockReportable("Unknown000", TEST_NOW))
            assertEquals(true, repository.nameShownIfLive(SHORT_ID, TEST_NOW))
            assertEquals(false, repository.nameShownIfLive(SHORT_ID, repository.get(named).nameExpiresAt))
            assertEquals(false, repository.nameShownIfLive("Anonymous0", TEST_NOW))
            assertNull(repository.nameShownIfLive(SHORT_ID, expiresAt))
            assertNull(repository.nameShownIfLive("Unknown000", TEST_NOW))
            assertEquals(mosque, repository.organizationOf(anonymous))
            assertNull(repository.organizationOf(UUID.randomUUID()))
            jdbc.insertAnnouncementReport(named, expiresAt)
            assertEquals(1, repository.purgeReportComments(named, TEST_NOW))
            assertEquals(0, repository.purgeReportComments(named, TEST_NOW))
        }

        private fun announcement(
            shortId: String = SHORT_ID,
            prayerDate: LocalDate = LocalDate.of(2026, 11, 3),
            deceasedDisplay: String? = null,
            reviewedAt: Instant? = null,
            estimatedTime: LocalTime? = null,
            ceremonyLanguage: String? = null,
            burialKind: String = "UNKNOWN",
            country: String? = null,
            token: String = FIXTURE_WITHDRAWAL_TOKEN,
        ): UUID =
            jdbc.insertAnnouncement(
                mosque,
                publisher,
                shortId,
                prayerDate = prayerDate,
                deceasedDisplay = deceasedDisplay,
                reviewedAt = reviewedAt,
                estimatedTime = estimatedTime,
                ceremonyLanguage = ceremonyLanguage,
                burialKind = burialKind,
                country = country,
                token = token,
            )

        private fun patch(json: String): AnnouncementPatch = AnnouncementPatch.parse(jsonMapper.readTree(json) as ObjectNode)

        /** The comment and the purge of the report [id]. */
        private fun reportState(id: UUID): List<Any?> =
            jdbc.queryForMap("SELECT comment, purged_at FROM report WHERE id = ?", id).let { row ->
                listOf(row["comment"], (row["purged_at"] as Timestamp?)?.toInstant())
            }

        private companion object {
            const val UID = "test-uid-changes"
            const val SHORT_ID = "Changes000"
            const val NAME = "Fictif Exemple"
            const val MANAGER = "Fictif Intercommunale des changements"
            const val MANAGER_KEY = "intercommunale-fictif-changements"
            const val CEMETERY_KEY = "cimetiere-fictif-changements"
        }
    }
