package be.mazipro.janaza.announcement.lifecycle

import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.TEST_NOW
import be.mazipro.janaza.announcement.AnnouncementDraft
import be.mazipro.janaza.announcement.AnnouncementStatus
import be.mazipro.janaza.announcement.Burial
import be.mazipro.janaza.announcement.BurialKind
import be.mazipro.janaza.announcement.CemeteryReference
import be.mazipro.janaza.announcement.Gender
import be.mazipro.janaza.announcement.MosqueReference
import be.mazipro.janaza.announcement.Prayer
import be.mazipro.janaza.announcement.WithdrawnBy
import be.mazipro.janaza.announcement.rules.ConsentText
import be.mazipro.janaza.announcement.rules.DeceasedNames
import be.mazipro.janaza.api.ForbiddenException
import be.mazipro.janaza.api.InvalidParameterException
import be.mazipro.janaza.api.ParameterError
import be.mazipro.janaza.api.PublisherNotConfirmedException
import be.mazipro.janaza.audit.AuditLog
import be.mazipro.janaza.content.Location
import be.mazipro.janaza.insertAccount
import be.mazipro.janaza.insertCemetery
import be.mazipro.janaza.insertOrganization
import be.mazipro.janaza.insertPublisher
import be.mazipro.janaza.publisher.PublisherOrganization
import be.mazipro.janaza.publisher.PublisherOrganizationType
import be.mazipro.janaza.publisher.PublisherRepository
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.Arguments.arguments
import org.junit.jupiter.params.provider.MethodSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.context.ApplicationEventPublisher
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.transaction.annotation.Transactional
import java.sql.Timestamp
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The single writer of the announcement table (ADR 0003, point 5; M2-17 spec, sections 4 and 5.2) and its repository: the
 * locked publisher row, the short ids drawn again on a collision, the hash of the withdrawal token, the rules of V10
 * reported on the field they come from, never with a value. Rolled back; fictitious names only.
 */
@Transactional
@RecordApplicationEvents
@ExtendWith(OutputCaptureExtension::class)
class AnnouncementTransitionsTests
    @Autowired
    constructor(
        private val jdbc: JdbcTemplate,
        private val repository: AnnouncementRepository,
        private val publishers: PublisherRepository,
        private val audit: AuditLog,
        private val eventPublisher: ApplicationEventPublisher,
        private val clock: Clock,
    ) : PostgisIntegrationTest() {
        @Autowired
        private lateinit var events: ApplicationEvents

        private lateinit var account: UUID
        private lateinit var mosque: MosqueReference
        private lateinit var publisher: UUID

        @BeforeEach
        fun givenAConfirmedPublisher() {
            account = jdbc.insertAccount(UID)
            val id = jdbc.insertOrganization("Fictif Mosquée des transitions")
            mosque = checkNotNull(repository.activeMosque(id))
            publisher = jdbc.insertPublisher(id, accountId = account, testAnnouncementAt = TEST_NOW, trustedAt = TEST_NOW)
        }

        @Test
        fun `ADR 0005 a short id is 10 base62 characters from a cryptographic generator`() {
            val generator = SecureShortIdGenerator()
            val ids = List(1_000) { generator.next() }

            ids.forEach { assertTrue(Regex("^[0-9A-Za-z]{10}$").matches(it), it) }
            assertEquals(1_000, ids.toSet().size)
            assertEquals(62, SecureShortIdGenerator.ALPHABET.toSet().size)
        }

        @Test
        fun `ADR 0005 draws another short id on a collision`() {
            val first = transitions("AAAAAAAAAA").publish(account, draft())
            val second = transitions("AAAAAAAAAA", "BBBBBBBBBB").publish(account, draft())

            assertEquals("AAAAAAAAAA", first.shortId)
            assertEquals("BBBBBBBBBB", second.shortId)
            assertEquals(
                listOf("AAAAAAAAAA", "BBBBBBBBBB"),
                jdbc.queryForList("SELECT short_id FROM announcement ORDER BY short_id", String::class.java),
            )
            assertEquals(
                listOf(AnnouncementEvent.Published(first.id), AnnouncementEvent.Published(second.id)),
                events.stream(AnnouncementEvent::class.java).toList(),
            )
            assertEquals("Publication(id=${first.id})", first.toString())
        }

        @Test
        fun `ADR 0005 gives up after three collisions, with a message without value, and writes nothing more`() {
            transitions("AAAAAAAAAA").publish(account, draft())

            val failure =
                assertFailsWith<IllegalStateException> { transitions("AAAAAAAAAA", "AAAAAAAAAA", "AAAAAAAAAA").publish(account, draft()) }

            assertEquals("no free short id after 3 attempts", failure.message)
            assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM announcement", Int::class.java))
            assertEquals(
                1,
                jdbc.queryForObject(
                    "SELECT count(*) FROM audit_log WHERE action = 'ANNOUNCEMENT_PUBLISHED' AND target_id IN (SELECT id FROM announcement)",
                    Int::class.java,
                ),
            )
            assertEquals(1L, events.stream(AnnouncementEvent::class.java).count())
        }

        @Test
        fun `E1 N7 publishes only for a confirmed active publisher row of the account, locked`() {
            val untrusted = jdbc.insertPublisher(jdbc.insertOrganization("Fictif Mosquée en essai"), accountId = account)
            val revoked =
                jdbc.insertPublisher(
                    jdbc.insertOrganization("Fictif Mosquée révoquée"),
                    accountId = account,
                    trustedAt = TEST_NOW,
                    testAnnouncementAt = TEST_NOW,
                    revokedAt = TEST_NOW,
                )

            assertFailsWith<ForbiddenException> { transitions("AAAAAAAAAA").publish(account, draft(publisherId = UUID.randomUUID())) }
            assertFailsWith<ForbiddenException> { transitions("AAAAAAAAAA").publish(account, draft(publisherId = revoked)) }
            assertFailsWith<ForbiddenException> { transitions("AAAAAAAAAA").publish(UUID.randomUUID(), draft()) }
            assertFailsWith<PublisherNotConfirmedException> { transitions("AAAAAAAAAA").publish(account, draft(publisherId = untrusted)) }
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM announcement", Int::class.java))
        }

        @Test
        fun `C6 R7 the withdrawal token is 22 base64url characters of 128 bits, stored by its SHA-256 only`() {
            val tokens = List(100) { WithdrawalToken.issue() }

            tokens.forEach {
                assertTrue(Regex("^[A-Za-z0-9_-]{22}$").matches(it.token), it.token)
                assertEquals(WithdrawalToken.hash(it.token), it.hash)
                assertEquals("WithdrawalToken(<redacted>)", it.toString())
            }
            assertEquals(100, tokens.map { it.token }.toSet().size)
            // SHA-256 of the 22 ASCII characters, in lower-case hexadecimal.
            assertEquals("2d711642b726b04401627ca9fbac32f5c8530fb1903cc4db02258717921a4881", WithdrawalToken.hash("x"))

            val publication = transitions("AAAAAAAAAA").publish(account, draft())
            assertEquals(
                WithdrawalToken.hash(publication.withdrawalToken.token),
                jdbc.queryForObject("SELECT withdrawal_token_hash FROM announcement WHERE id = ?", String::class.java, publication.id),
            )
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("refusedByTheDatabase")
        fun `ADR 0003 a rule of the database is reported on the field it comes from, without value`(
            case: String,
            change: (Fixture) -> NewAnnouncement,
            expected: ParameterError,
        ) {
            val refused = assertFailsWith<InvalidParameterException> { repository.insert(change(fixture())) }

            assertEquals(listOf(expected), refused.errors, case)
            assertFalse("Contrainte" in refused.stackTraceToString(), case)
        }

        @Test
        fun `M2-16 the guard of the non-production environments logs an error without the name`(output: CapturedOutput) {
            val fixture = fixture()

            assertFailsWith<InvalidParameterException> {
                repository.insert(
                    fixture.announcement(
                        draft(consentName = true, name = listOf("Contrainte", DeceasedNames.FICTITIOUS_MARKER).joinToString(" ")),
                    ),
                )
            }

            val lines = output.out.lines().filter { "Non-production name guard refused a name: check JANAZA_ENVIRONMENT" in it }
            assertEquals(1, lines.size, output.out)
            assertFalse("Contrainte" in output.toString())
        }

        @Test
        fun `ADR 0003 a new announcement never prints its name`() {
            val announcement = fixture().announcement(draft(consentName = true, name = "Fictif Impression"))

            assertEquals("NewAnnouncement(organization=${mosque.id}, draft=${announcement.draft})", announcement.toString())
            assertFalse("Impression" in announcement.toString())
        }

        @Test
        fun `ADR 0003 any other refusal goes on, its exception without value`() {
            val refused =
                assertFailsWith<DataIntegrityViolationException> {
                    repository.insert(
                        fixture().announcement(draft(consentName = true, name = "Fictif Contrainte"), tokenHash = "Fictif Contrainte"),
                    )
                }

            assertFalse("Contrainte" in refused.stackTraceToString())
            assertFalse("Failing row" in refused.stackTraceToString())
        }

        @Test
        fun `M2-21 reads a withdrawn and purged announcement without name nor detail, and none for an unknown id`() {
            val id =
                transitions(
                    "AAAAAAAAAA",
                ).publish(account, draft(consentName = true, name = "Fictif Lecture", estimatedTime = LocalTime.of(13, 30))).id
            jdbc.update(
                """
                UPDATE announcement SET status = 'WITHDRAWN', withdrawn_at = ?, withdrawn_by = 'RELATIVE', purged_at = ?,
                       deceased_display = NULL, gender = NULL, withdrawal_token_hash = NULL, estimated_time = NULL WHERE id = ?
                """,
                Timestamp.from(TEST_NOW),
                Timestamp.from(TEST_NOW),
                id,
            )

            val record = checkNotNull(repository.find(id))

            assertEquals(AnnouncementStatus.WITHDRAWN, record.status)
            assertEquals(WithdrawnBy.RELATIVE, record.withdrawnBy)
            assertEquals(TEST_NOW, record.withdrawnAt)
            assertEquals(TEST_NOW, record.purgedAt)
            assertNull(record.gender)
            assertNull(record.deceasedDisplay)
            assertNull(record.estimatedTime)
            assertEquals(true, record.consentName)
            assertEquals(ConsentText.CURRENT_VERSION, record.consentTextVersion)
            assertEquals(publisher, record.publisherId)
            assertNull(repository.find(UUID.randomUUID()))
        }

        @Test
        fun `reads the cemetery of an announcement, and finds only existing cemeteries and active mosques`() {
            jdbc.insertOrganization(
                "Fictif Intercommunale des transitions",
                type = "INTERCOMMUNALE",
                commune = null,
                contentKey = "intercommunale-fictif-transitions",
            )
            jdbc.insertCemetery("cimetiere-fictif-transitions", "Fictif Cimetière des transitions", "intercommunale-fictif-transitions")
            val cemetery = checkNotNull(repository.existingCemetery("cimetiere-fictif-transitions"))

            val id = transitions("AAAAAAAAAA").publish(account, draft(burial = Burial(BurialKind.CEMETERY, cemetery))).id

            assertEquals(cemetery, checkNotNull(repository.find(id)).cemetery)
            assertNull(repository.existingCemetery("cimetiere-fictif-inconnu"))
            assertNull(repository.activeMosque(UUID.randomUUID()))
            assertEquals(Location(50.84, 4.35), mosque.location)
        }

        /** The service with its own generator of short ids, which draws [shortIds] in order. */
        private fun transitions(vararg shortIds: String): AnnouncementTransitions {
            val next = shortIds.iterator()
            return AnnouncementTransitions(repository, publishers, ShortIdGenerator { next.next() }, audit, eventPublisher, clock)
        }

        private fun draft(
            publisherId: UUID = publisher,
            consentName: Boolean = false,
            name: String? = null,
            estimatedTime: LocalTime? = null,
            burial: Burial = Burial(BurialKind.UNKNOWN),
            prayerDate: LocalDate = LocalDate.of(2026, 11, 3),
            prayer: Prayer = Prayer.DHUHR,
            mosque: MosqueReference = this.mosque,
        ) = AnnouncementDraft(
            organizationId = this.mosque.id,
            publisherId = publisherId,
            mosque = mosque,
            prayerDate = prayerDate,
            prayer = prayer,
            estimatedTime = estimatedTime,
            gender = Gender.MALE,
            burial = burial,
            ceremonyLanguage = null,
            consentName = consentName,
            consentTextVersion = ConsentText.CURRENT_VERSION.takeIf { consentName },
            deceasedName = name,
        )

        private fun fixture() = Fixture(this, PublisherOrganization(mosque.id, PublisherOrganizationType.MOSQUE, mosque.name))

        /** What a case of [refusedByTheDatabase] changes: a new announcement built from the fixtures of the test. */
        class Fixture(
            private val test: AnnouncementTransitionsTests,
            val organization: PublisherOrganization,
        ) {
            val funeralHome: UUID by lazy { test.jdbc.insertOrganization("Fictif Pompes funèbres des transitions", type = "FUNERAL_HOME") }

            fun draft(
                consentName: Boolean = false,
                name: String? = null,
                burial: Burial = Burial(BurialKind.UNKNOWN),
                prayerDate: LocalDate = LocalDate.of(2026, 11, 3),
                prayer: Prayer = Prayer.DHUHR,
                mosque: MosqueReference? = null,
            ) = test.draft(
                consentName = consentName,
                name = name,
                burial = burial,
                prayerDate = prayerDate,
                prayer = prayer,
                mosque = mosque ?: test.mosque,
            )

            fun announcement(
                draft: AnnouncementDraft = draft(),
                organization: PublisherOrganization = this.organization,
                tokenHash: String = "a".repeat(64),
            ) = NewAnnouncement("AAAAAAAAAA", organization, draft, tokenHash, TEST_NOW)
        }

        private companion object {
            const val UID = "test-uid-transitions"

            @JvmStatic
            fun refusedByTheDatabase(): List<Arguments> =
                listOf(
                    arguments(
                        "N5 announcement_name_format",
                        { f: Fixture -> f.announcement(f.draft(consentName = true, name = "Fictif Contrainte 1950")) },
                        ParameterError("deceasedName", DeceasedNames.FORMAT_MESSAGE),
                    ),
                    arguments(
                        "M2-16 announcement_fictitious_name_nonprod",
                        { f: Fixture ->
                            f.announcement(f.draft(consentName = true, name = listOf("Contrainte", "Fictif").joinToString(" ")))
                        },
                        ParameterError("deceasedName", "outside production, a name must start with \"Fictif\""),
                    ),
                    arguments(
                        "C2 announcement_name_needs_consent",
                        { f: Fixture -> f.announcement(f.draft(name = "Fictif Contrainte")) },
                        ParameterError("deceasedName", "requires consentName"),
                    ),
                    arguments(
                        "C5 announcement_prayer_date_bound, the day before in Brussels",
                        { f: Fixture ->
                            f.announcement(f.draft(prayerDate = TEST_NOW.atOffset(ZoneOffset.UTC).toLocalDate().minusDays(1)))
                        },
                        ParameterError("prayerDate", "must be within the next 10 days"),
                    ),
                    arguments(
                        "announcement_jumua_on_friday",
                        { f: Fixture -> f.announcement(f.draft(prayer = Prayer.JUMUA)) },
                        ParameterError("prayer", "JUMUA is only on Fridays"),
                    ),
                    arguments(
                        "announcement_mosque_fkey",
                        { f: Fixture ->
                            f.announcement(f.draft(mosque = MosqueReference(f.funeralHome, "Fictif", "Rue Fictive", Location(50.0, 4.0))))
                        },
                        ParameterError("mosqueId", "unknown mosque"),
                    ),
                    arguments(
                        "announcement_organization_fkey",
                        { f: Fixture ->
                            f.announcement(
                                organization = PublisherOrganization(UUID.randomUUID(), PublisherOrganizationType.MOSQUE, "Fictif"),
                            )
                        },
                        ParameterError("organizationId", "not a publisher of this organization"),
                    ),
                    arguments(
                        "announcement_burial_cemetery_key_fkey",
                        { f: Fixture ->
                            f.announcement(
                                f.draft(burial = Burial(BurialKind.CEMETERY, CemeteryReference("cimetiere-fictif-inconnu", "Fictif"))),
                            )
                        },
                        ParameterError("burial.cemeteryKey", "unknown cemetery"),
                    ),
                )
        }
    }
