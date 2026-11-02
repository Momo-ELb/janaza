package be.mazipro.janaza.announcement

import be.mazipro.janaza.NonProductionNameGuard
import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.announcement.rules.Deadlines
import be.mazipro.janaza.announcement.rules.DeceasedNames
import be.mazipro.janaza.api.describeSafely
import be.mazipro.janaza.publisher.PublisherTableTests
import be.mazipro.janaza.reference.CemeteryTableTests
import be.mazipro.janaza.reference.OrganizationTableTests
import be.mazipro.janaza.reference.Refusal
import be.mazipro.janaza.reference.RolledBackSql
import be.mazipro.janaza.reference.RolledBackSql.Companion.rolledBack
import be.mazipro.janaza.reference.SqlStates
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.Arguments.arguments
import org.junit.jupiter.params.provider.MethodSource
import org.postgresql.util.PSQLException
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.core.io.ClassPathResource
import org.springframework.dao.DataAccessException
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import javax.sql.DataSource
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The announcement table of V10 and the guard of db/nonprod (C1, C2, C5, N5; ADR 0003, points 1, 4 to 6; M2-16 spec,
 * section 2.1, with the privacy review of the sprint 3 specs, P7): each case of the verification on the image, provoked
 * with a fictitious name that the refusal never quotes. Every row is rolled back.
 */
class AnnouncementTableTests
    @Autowired
    constructor(
        private val dataSource: DataSource,
    ) : PostgisIntegrationTest() {
        @Test
        fun `M2-16 ADR 0003 has the columns of V10, no other free text than the consented name`() {
            rolledBack(dataSource) {
                val columns =
                    single(
                        "SELECT string_agg(column_name, ',' ORDER BY ordinal_position) FROM information_schema.columns " +
                            "WHERE table_name = 'announcement'",
                        String::class.java,
                    )

                assertEquals(
                    "id,short_id,organization_id,organization_type,publisher_id,mosque_id,mosque_type,created_at,prayer_date," +
                        "prayer,estimated_time,burial_kind,burial_cemetery_key,repatriation_country,ceremony_language,gender," +
                        "consent_name,consent_text_version,deceased_display,status,published_at,corrected_at,update_pushed_at," +
                        "reviewed_at,withdrawn_at,withdrawn_by,withdrawal_token_hash,name_expires_at,expires_at,purged_at",
                    columns,
                )
            }
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("acceptedRows")
        fun `C1 C2 N5 accepts an anonymous announcement and consented names of any script`(
            case: String,
            row: Map<String, String?>,
        ) {
            rolledBack(dataSource) {
                givenDirectory()
                insert("announcement", COLUMNS, row)

                assertEquals(1L, single("SELECT count(*) FROM announcement WHERE short_id = 'AbCdEfGhIj'", Long::class.java), case)
            }
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("refusedRows")
        fun `ADR 0003 refuses a row that breaks a rule, without quoting the row nor the name`(
            case: String,
            row: Map<String, String?>,
            expected: Refusal,
        ) {
            rolledBack(dataSource) {
                givenDirectory()
                val refused = refused { insert("announcement", COLUMNS, row) }

                assertEquals(expected, refused.refusal(), case)
                assertNoValue(refused, case)
            }
        }

        @Test
        fun `C5 the deadlines are generated, never written`() {
            rolledBack(dataSource) {
                givenDirectory()
                val refused =
                    refused { insert("announcement", COLUMNS + ("expires_at" to "timestamptz"), ANONYMOUS + ("expires_at" to NOW)) }

                // generated_always: cannot insert a non-DEFAULT value into a generated column.
                assertEquals("428C9", refused.sqlState)
            }
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("refusedUpdates")
        fun `ADR 0003 R18 the trigger refuses a change that breaks a rule, with a message without value`(
            case: String,
            start: Map<String, String?>,
            update: String,
            message: String,
        ) {
            rolledBack(dataSource) {
                givenDirectory()
                insert("announcement", COLUMNS, start)

                val refused = refused { update(update, "name" to CONSTRAINT_NAME) }

                assertEquals(SqlStates.RESTRICT, refused.sqlState, case)
                assertEquals(message, refused.serverMessage, case)
                assertNoValue(refused, case)
            }
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("acceptedUpdates")
        fun `ADR 0003 the trigger lets the transitions of M2-18 to M2-20 through`(
            case: String,
            start: Map<String, String?>,
            update: String,
        ) {
            rolledBack(dataSource) {
                givenDirectory()
                insert("announcement", COLUMNS, start)

                assertEquals(1, update(update), case)
            }
        }

        @Test
        fun `ADR 0003 a postponement beyond the creation plus 10 days is refused by the constraint`() {
            rolledBack(dataSource) {
                givenDirectory()
                insert("announcement", COLUMNS, ANONYMOUS)

                val refused =
                    refused { update("UPDATE announcement SET prayer_date = '2026-12-11' WHERE short_id = 'AbCdEfGhIj' RETURNING 1") }

                assertEquals("announcement_prayer_date_bound", refused.constraint())
            }
        }

        @Test
        fun `P3 P7 the deletion of a publisher clears it on a live and on a purged announcement, through the trigger`() {
            rolledBack(dataSource) {
                givenDirectory()
                insert("announcement", COLUMNS, NAMED)
                insert("announcement", COLUMNS, WITHDRAWN + mapOf("id" to OTHER_ANNOUNCEMENT, "short_id" to "ZyXwVuTsRq"))

                assertEquals(1, update("DELETE FROM publisher WHERE id = CAST('$PUBLISHER' AS uuid) RETURNING 1"))
                assertEquals(
                    2L,
                    single(
                        "SELECT count(*) FROM announcement WHERE publisher_id IS NULL AND consent_text_version IS NOT NULL",
                        Long::class.java,
                    ),
                )
            }
        }

        @Test
        fun `C5 N5 the deadlines follow the prayer date in Brussels, across daylight saving time, whatever the session time zone`() {
            rolledBack(dataSource) {
                givenDirectory()
                ZONES.forEachIndexed { zone, name ->
                    single("SELECT set_config('TimeZone', :zone, true)", String::class.java, "zone" to name)
                    DEADLINES.keys.forEachIndexed { index, prayerDate ->
                        insertFor(
                            prayerDate,
                            "Dst${zone}Case%02d".format(index),
                            zone * 10 + index,
                        )
                    }
                }

                ZONES.indices.forEach { zone ->
                    DEADLINES.entries.forEachIndexed { index, (prayerDate, expected) ->
                        assertEquals(
                            expected,
                            deadlines("Dst${zone}Case%02d".format(index)),
                            "$prayerDate, inserted in a session at ${ZONES[zone]}",
                        )
                    }
                }
            }
        }

        @Test
        fun `M2-17 section 6 the deadlines of the test mode are the generated ones`() {
            rolledBack(dataSource) {
                givenDirectory()
                DEADLINES.entries.forEachIndexed { index, (prayerDate, expected) ->
                    insertFor(prayerDate, "Parity%04d".format(index), index)

                    assertEquals(expected, Deadlines.nameExpiresAt(prayerDate) to Deadlines.expiresAt(prayerDate), "$prayerDate")
                    assertEquals(
                        deadlines("Parity%04d".format(index)),
                        Deadlines.nameExpiresAt(prayerDate) to Deadlines.expiresAt(prayerDate),
                    )
                }
            }
        }

        @Test
        fun `N5 M2-17 section 5_3 every name the API accepts is accepted by the database`() {
            rolledBack(dataSource) {
                givenDirectory()
                ACCEPTED_NAMES.forEachIndexed { index, raw ->
                    val name = DeceasedNames.normalize(raw)
                    assertTrue(DeceasedNames.isValid(name), "API: $index")
                    insert(
                        "announcement",
                        COLUMNS,
                        NAMED +
                            mapOf(
                                "id" to "0192f0c4-0000-7000-8000-0000000003%02d".format(index),
                                "short_id" to "Accept%04d".format(index),
                                "withdrawal_token_hash" to "%064d".format(index),
                                "deceased_display" to name,
                            ),
                    )
                }

                assertEquals(ACCEPTED_NAMES.size.toLong(), single("SELECT count(*) FROM announcement", Long::class.java))
            }
        }

        @Test
        fun `N5 M2-17 section 5_3 the names the API refuses are refused by the database too`() {
            rolledBack(dataSource) {
                givenDirectory()
                REFUSED_NAMES.forEachIndexed { index, name ->
                    assertFalse(DeceasedNames.isValid(DeceasedNames.normalize(name)), "API: $index")
                    val refused = refused { insert("announcement", COLUMNS, NAMED + ("deceased_display" to name)) }
                    assertEquals("announcement_name_format", refused.constraint(), "database: $index")
                }
            }
        }

        @Test
        fun `N5 M2-17 section 5_3 the API accepts exactly the Arabic nonspacing marks that the database accepts`() {
            // Every nonspacing mark of U+0600 to U+06FF, after a letter (tech-lead review of M2-23): glibc's [[:alpha:]] of
            // the image is the reference, so that every name the API accepts is accepted by the database.
            val marks = (0x0600..0x06FF).filter { Character.getType(it) == Character.NON_SPACING_MARK.toInt() }
            val refusedByTheApi = mutableListOf<Int>()
            rolledBack(dataSource) {
                givenDirectory()
                marks.forEach { mark ->
                    // Fictif, then ba and the mark.
                    val name = "Fictif \u0628" + String(Character.toChars(mark))
                    val case = "U+%04X".format(mark)
                    assertEquals(name, DeceasedNames.normalize(name), case)
                    val row = NAMED + ("deceased_display" to name)
                    if (DeceasedNames.isValid(name)) {
                        withSavepoint { insert("announcement", COLUMNS, row) }
                    } else {
                        refusedByTheApi += mark
                        assertEquals("announcement_name_format", refused { insert("announcement", COLUMNS, row) }.constraint(), case)
                    }
                }
            }

            assertEquals(listOf(0x0658, 0x06DF, 0x06E0, 0x06EA, 0x06EB, 0x06EC), refusedByTheApi)
            assertTrue(marks.size > refusedByTheApi.size + 40, "the harakat and the Quranic marks stay accepted")
        }

        @Test
        fun `M2-16 the locale probe holds on the image, and fails where non-ASCII letters are not letters`() {
            rolledBack(dataSource) {
                val probe = "U&'Fictif \\0627\\0628\\062A \\0130\\00D6\\00C7'"

                assertTrue(single("SELECT $probe ~ '^[[:alpha:] ]+$'", Boolean::class.java))
                assertFalse(single("SELECT ($probe COLLATE \"C\") ~ '^[[:alpha:] ]+$'", Boolean::class.java))
            }
        }

        @Test
        fun `M2-16 outside production, only a fictitious name, by the constraint of the callback, idempotent`() {
            rolledBack(dataSource) {
                givenDirectory()
                val constraints = "SELECT count(*) FROM pg_constraint WHERE conname = '${NonProductionNameGuard.CONSTRAINT}'"
                assertEquals(1L, single(constraints, Long::class.java), "JANAZA_ENVIRONMENT=test adds db/nonprod")
                // Run again, as after every migrate: still one constraint.
                execute(ClassPathResource("db/nonprod/afterMigrate.sql").getContentAsString(Charsets.UTF_8))
                assertEquals(1L, single(constraints, Long::class.java))

                listOf("Fictif", "Fictif Exemple").forEachIndexed { index, name ->
                    insert(
                        "announcement",
                        COLUMNS,
                        NAMED +
                            mapOf(
                                "id" to "0192f0c4-0000-7000-8000-0000000004%02d".format(index),
                                "short_id" to "Guard%05d".format(index),
                                "withdrawal_token_hash" to "%064d".format(index),
                                "deceased_display" to name,
                            ),
                    )
                }
                listOf(NOT_FICTITIOUS, "Fictifx Exemple").forEach { name ->
                    val refused = refused { insert("announcement", COLUMNS, NAMED + ("deceased_display" to name)) }
                    assertEquals(NonProductionNameGuard.CONSTRAINT, refused.constraint())
                    assertNoValue(refused, "guard", name)
                }
            }
        }

        @Test
        fun `S10 a report on an announcement needs that announcement, and is deleted with it`() {
            rolledBack(dataSource) {
                givenDirectory()
                val refused = refused { insert("report", REPORT_COLUMNS, REPORT) }
                assertEquals(Refusal(SqlStates.FOREIGN_KEY, "report_announcement_id_fkey"), refused.refusal())

                insert("announcement", COLUMNS, ANONYMOUS)
                insert("report", REPORT_COLUMNS, REPORT)
                assertEquals(1, update("DELETE FROM announcement WHERE id = CAST('$ANNOUNCEMENT' AS uuid) RETURNING 1"))
                assertEquals(0L, single("SELECT count(*) FROM report WHERE announcement_id IS NOT NULL", Long::class.java))
            }
        }

        @Test
        fun `ADR 0003 the comment of a report never outlives the announcement it is about`() {
            rolledBack(dataSource) {
                givenDirectory()
                insert("announcement", COLUMNS, ANONYMOUS)

                val later = refused { insert("report", REPORT_COLUMNS, REPORT + ("expires_at" to "2026-12-07T23:00:01Z")) }
                assertEquals(Refusal(SqlStates.CHECK, "report_announcement_deadline"), later.refusal())
                assertEquals("report deadline after the announcement deadline", later.serverMessage)

                // At the deadline of the announcement (2026-12-08 00:00 in Brussels), then moved later by an update.
                insert("report", REPORT_COLUMNS, REPORT)
                val moved = refused { update("UPDATE report SET expires_at = expires_at + interval '1 second' RETURNING 1") }
                assertEquals("report_announcement_deadline", moved.constraint())
                // A postponement of the announcement keeps the shorter deadline of the report (S10).
                assertEquals(
                    1,
                    update("UPDATE announcement SET prayer_date = '2026-12-02' WHERE id = CAST('$ANNOUNCEMENT' AS uuid) RETURNING 1"),
                )
                assertEquals(1, update("UPDATE report SET expires_at = expires_at + interval '1 day' RETURNING 1"))
            }
        }

        private fun RolledBackSql.givenDirectory() = givenDirectory(this)

        /** Runs an UPDATE or a DELETE ... RETURNING 1 on one row, with [params] bound; returns 1. */
        private fun RolledBackSql.update(
            sql: String,
            vararg params: Pair<String, Any?>,
        ): Int = single(sql, Int::class.java, *params)

        /** The generated deadlines of the row [shortId], as instants. */
        private fun RolledBackSql.deadlines(shortId: String): Pair<Instant, Instant> =
            single(
                "SELECT extract(epoch FROM name_expires_at)::bigint || '|' || extract(epoch FROM expires_at)::bigint FROM announcement " +
                    "WHERE short_id = :shortId",
                String::class.java,
                "shortId" to shortId,
            ).split('|').map { Instant.ofEpochSecond(it.toLong()) }.let { (name, end) -> name to end }

        /** Inserts an anonymous announcement for [prayerDate], created the day before, under the short id [shortId]. */
        private fun RolledBackSql.insertFor(
            prayerDate: LocalDate,
            shortId: String,
            index: Int,
        ) {
            insert(
                "announcement",
                COLUMNS,
                ANONYMOUS +
                    mapOf(
                        "id" to "0192f0c4-0000-7000-8000-%012d".format(index),
                        "short_id" to shortId,
                        "prayer_date" to prayerDate.toString(),
                        "created_at" to "${prayerDate.minusDays(1)}T10:00:00Z",
                        "published_at" to "${prayerDate.minusDays(1)}T10:00:00Z",
                        "withdrawal_token_hash" to "%064d".format(index),
                    ),
            )
        }

        /** The exception the code receives for [work], the connection rolled back to where it was. */
        private fun RolledBackSql.refused(work: () -> Unit): DataAccessException =
            withSavepoint { assertFailsWith<DataAccessException> { work() } }

        private val DataAccessException.psql: PSQLException
            get() = generateSequence<Throwable>(this) { it.cause }.filterIsInstance<PSQLException>().first()

        private val DataAccessException.sqlState: String get() = checkNotNull(psql.sqlState)

        private val DataAccessException.serverMessage: String? get() = psql.serverErrorMessage?.message

        private fun DataAccessException.constraint(): String = psql.serverErrorMessage?.constraint ?: "no constraint"

        private fun DataAccessException.refusal(): Refusal = Refusal(sqlState, constraint())

        /**
         * ADR 0003, point 1: neither the row ("Failing row contains") nor the fictitious name in the exception the code
         * receives as any log would print it (messages and stack traces of the whole chain, logServerErrorDetail=false),
         * nor in what the error handler logs. The server still sends its detail, kept on the PSQLException as a field that
         * no code reads: describeSafely logs the constraint only.
         */
        private fun assertNoValue(
            refused: DataAccessException,
            case: String,
            name: String = CONSTRAINT_NAME,
        ) {
            val printed = refused.stackTraceToString() + describeSafely(refused)
            assertFalse("Failing row" in printed, "$case: the row is in the exception")
            assertFalse(name in printed, "$case: the name is in the exception")
        }

        companion object {
            /** The account, the organizations, the cemetery and the publishers the rows of these tests refer to. */
            fun givenDirectory(sql: RolledBackSql) {
                sql.insert("account", PublisherTableTests.ACCOUNT_COLUMNS, ACCOUNT_ROW)
                val organizations = OrganizationTableTests.COLUMNS + ("id" to "uuid")
                sql.insert("organization", organizations, OrganizationTableTests.MOSQUE + mapOf("id" to MOSQUE, "verified_by" to null))
                sql.insert("organization", organizations, OrganizationTableTests.FUNERAL_HOME + ("id" to FUNERAL_HOME))
                sql.insert("organization", organizations, OrganizationTableTests.COMMUNE + ("id" to COMMUNE))
                sql.insert("cemetery", CemeteryTableTests.COLUMNS, CemeteryTableTests.EXISTING)
                sql.insert("publisher", PublisherTableTests.COLUMNS + ("id" to "uuid"), PUBLISHER_ROW + ("id" to PUBLISHER))
                sql.insert(
                    "publisher",
                    PublisherTableTests.COLUMNS + ("id" to "uuid"),
                    PUBLISHER_ROW + mapOf("id" to OTHER_PUBLISHER, "account_id" to null),
                )
            }

            /** The rows of [givenDirectory] and the announcement [ANONYMOUS]. */
            fun givenAnnouncement(sql: RolledBackSql) {
                givenDirectory(sql)
                sql.insert("announcement", COLUMNS, ANONYMOUS)
            }

            private const val SQL_TEXT = "text"

            /** Session time zones: the generated deadlines do not depend on them. */
            private val ZONES = listOf("UTC", "Pacific/Auckland", "America/New_York")

            const val NOW = "2026-11-30T10:00:00Z"
            const val ANNOUNCEMENT = "0192f0c4-0000-7000-8000-000000000a01"
            const val OTHER_ANNOUNCEMENT = "0192f0c4-0000-7000-8000-000000000a02"
            const val ACCOUNT = "0192f0c4-0000-7000-8000-000000000a0a"
            const val MOSQUE = "0192f0c4-0000-7000-8000-000000000ab1"
            const val FUNERAL_HOME = "0192f0c4-0000-7000-8000-000000000ab2"
            const val COMMUNE = "0192f0c4-0000-7000-8000-000000000ac1"
            const val PUBLISHER = "0192f0c4-0000-7000-8000-000000000ad1"
            const val OTHER_PUBLISHER = "0192f0c4-0000-7000-8000-000000000ad2"

            /** The fictitious name each refusal is provoked with, and must never quote. */
            const val CONSTRAINT_NAME = "Fictif Contrainte"

            /** A name the guard of the non-production environments refuses (CLAUDE.md: still manifestly fictitious). */
            private val NOT_FICTITIOUS = listOf("Exemple", DeceasedNames.FICTITIOUS_MARKER).joinToString(" ")

            private val ACCOUNT_ROW =
                mapOf(
                    "id" to ACCOUNT,
                    "firebase_uid" to "test-uid-announcement-table",
                    "last_active_on" to "2026-11-30",
                    "created_at" to NOW,
                    "updated_at" to NOW,
                )

            private val PUBLISHER_ROW: Map<String, String?> =
                PublisherTableTests.LINKED +
                    mapOf(
                        "organization_id" to MOSQUE,
                        "account_id" to ACCOUNT,
                        "verified_by" to null,
                        "trusted_at" to NOW,
                        "test_announcement_at" to NOW,
                    )

            val COLUMNS =
                mapOf(
                    "id" to "uuid",
                    "short_id" to "text",
                    "organization_id" to "uuid",
                    "organization_type" to "text",
                    "publisher_id" to "uuid",
                    "mosque_id" to "uuid",
                    "mosque_type" to "text",
                    "created_at" to "timestamptz",
                    "prayer_date" to "date",
                    "prayer" to "text",
                    "estimated_time" to "time",
                    "burial_kind" to "text",
                    "burial_cemetery_key" to "text",
                    "repatriation_country" to "text",
                    "ceremony_language" to "text",
                    "gender" to "text",
                    "consent_name" to "boolean",
                    "consent_text_version" to "text",
                    // The SQL type of the column, not a name: the fictitious-names guard reads literals only.
                    "deceased_display" to SQL_TEXT,
                    "status" to "text",
                    "published_at" to "timestamptz",
                    "corrected_at" to "timestamptz",
                    "update_pushed_at" to "timestamptz",
                    "reviewed_at" to "timestamptz",
                    "withdrawn_at" to "timestamptz",
                    "withdrawn_by" to "text",
                    "withdrawal_token_hash" to "text",
                    "purged_at" to "timestamptz",
                )

            /** Published on 2026-11-30 (Brussels) for the prayer of Tuesday 2026-12-01: anonymous. */
            val ANONYMOUS: Map<String, String?> =
                mapOf(
                    "id" to ANNOUNCEMENT,
                    "short_id" to "AbCdEfGhIj",
                    "organization_id" to MOSQUE,
                    "organization_type" to "MOSQUE",
                    "publisher_id" to PUBLISHER,
                    "mosque_id" to MOSQUE,
                    "created_at" to NOW,
                    "prayer_date" to "2026-12-01",
                    "prayer" to "DHUHR",
                    "burial_kind" to "UNKNOWN",
                    "gender" to "FEMALE",
                    "status" to "PUBLISHED",
                    "published_at" to NOW,
                    "withdrawal_token_hash" to "a".repeat(64),
                )

            val NAMED: Map<String, String?> =
                ANONYMOUS + mapOf("consent_name" to "true", "consent_text_version" to "2026-10-28", "deceased_display" to CONSTRAINT_NAME)

            /** Withdrawn and purged in the same transaction (ADR 0003, point 6). */
            val WITHDRAWN: Map<String, String?> =
                NAMED +
                    mapOf(
                        "status" to "WITHDRAWN",
                        "withdrawn_at" to "2026-11-30T11:00:00Z",
                        "withdrawn_by" to "RELATIVE",
                        "purged_at" to "2026-11-30T11:00:00Z",
                        "deceased_display" to null,
                        "gender" to null,
                        "withdrawal_token_hash" to null,
                    )

            /** The deadlines in Brussels, daylight saving time changes included (M2-16 spec, section 2.1). */
            val DEADLINES: Map<LocalDate, Pair<Instant, Instant>> =
                mapOf(
                    "2026-12-01" to ("2026-12-03T00:00:00+01:00" to "2026-12-08T00:00:00+01:00"),
                    "2027-03-26" to ("2027-03-28T00:00:00+01:00" to "2027-04-02T00:00:00+02:00"),
                    "2027-03-27" to ("2027-03-29T00:00:00+02:00" to "2027-04-03T00:00:00+02:00"),
                    "2027-10-24" to ("2027-10-26T00:00:00+02:00" to "2027-10-31T00:00:00+02:00"),
                    "2027-10-29" to ("2027-10-31T00:00:00+02:00" to "2027-11-05T00:00:00+01:00"),
                    "2027-10-30" to ("2027-11-01T00:00:00+01:00" to "2027-11-06T00:00:00+01:00"),
                ).map { (date, deadlines) ->
                    LocalDate.parse(date) to
                        (OffsetDateTime.parse(deadlines.first).toInstant() to OffsetDateTime.parse(deadlines.second).toInstant())
                }.toMap()

            /**
             * Names the API accepts, all fictitious: accented Latin, Dutch particles, Turkish, Arabic with and without
             * harakat, Urdu, written with Unicode escapes outside Latin (P14), and 80 characters.
             */
            val ACCEPTED_NAMES =
                listOf(
                    "Fictif Élodie Müller-Lefèvre",
                    "Fictif van der Berg",
                    "Fictif M. O'Neil d\u2019Ath",
                    "Fictif İbrahim Öztürk-Çağlar",
                    // Fictif + mim, ha, mim, dal; then ba, nun; then ayn, ba, dal; then alif, lam, lam, ha.
                    "Fictif \u0645\u062D\u0645\u062F \u0628\u0646 \u0639\u0628\u062F \u0627\u0644\u0644\u0647",
                    // The same first word with harakat (damma, fatha, shadda, fatha).
                    "Fictif \u0645\u064F\u062D\u064E\u0645\u0651\u064E\u062F",
                    // Urdu letters: ddal, heh goal, farsi yeh, yeh barree.
                    "Fictif \u0688\u0627\u0631 \u06C1\u06CC\u06D2",
                    // A decomposed e acute and a no-break space: normalized by the API.
                    "Fictif E\u0301lodie\u00A0Exemple",
                    "Fictif " + "a".repeat(73),
                )

            /** Names both refuse: digits of five scripts and full width, a comma, an emoji, a right-to-left mark. */
            val REFUSED_NAMES =
                listOf(
                    "Fictif Exemple 1950",
                    "Fictif \u0661\u0669\u0665\u0660",
                    "Fictif \u06F1\u06F9\u06F5\u06F0",
                    "Fictif \u0967\u096F\u096B\u0966",
                    "Fictif \u09E7\u09EF\u09EB\u09E6",
                    "Fictif \uFF11\uFF19\uFF15\uFF10",
                    "Fictif Exemple, cancer",
                    "Fictif Exemple \uD83D\uDE4F",
                    "Fictif \u200FExemple",
                )

            private fun check(constraint: String) = Refusal(SqlStates.CHECK, constraint)

            @JvmStatic
            fun acceptedRows(): List<Arguments> =
                listOf(
                    arguments("anonymous", ANONYMOUS),
                    arguments("a consented name with its version", NAMED + ("deceased_display" to "Fictif Exemple")),
                    arguments(
                        "a CEMETERY burial",
                        ANONYMOUS + mapOf("burial_kind" to "CEMETERY", "burial_cemetery_key" to "cimetiere-fictif-test"),
                    ),
                    arguments("a REPATRIATION burial", ANONYMOUS + mapOf("burial_kind" to "REPATRIATION", "repatriation_country" to "MA")),
                    arguments("JUMUA on Friday 2026-12-04", ANONYMOUS + mapOf("prayer" to "JUMUA", "prayer_date" to "2026-12-04")),
                    arguments("a prayer on the day of the creation", ANONYMOUS + ("prayer_date" to "2026-11-30")),
                    arguments("10 days after the creation", ANONYMOUS + ("prayer_date" to "2026-12-10")),
                    arguments(
                        "published by a funeral home",
                        ANONYMOUS + mapOf("organization_id" to FUNERAL_HOME, "organization_type" to "FUNERAL_HOME"),
                    ),
                    arguments("a draft", ANONYMOUS + mapOf("status" to "DRAFT", "published_at" to null, "withdrawal_token_hash" to null)),
                    arguments("withdrawn and purged", WITHDRAWN),
                    arguments(
                        "expired and purged",
                        WITHDRAWN + mapOf("status" to "EXPIRED", "withdrawn_at" to null, "withdrawn_by" to null),
                    ),
                )

            @JvmStatic
            @Suppress("LongMethod") // One line per case of the verification on the image (M2-16 spec, section 2.1).
            fun refusedRows(): List<Arguments> =
                listOf(
                    arguments("C2 a name without consent", NAMED + ("consent_name" to "false"), check("announcement_name_needs_consent")),
                    arguments(
                        "R18 a consent without version",
                        NAMED + ("consent_text_version" to null),
                        check("announcement_consent_has_version"),
                    ),
                    arguments(
                        "N5 a year in the name",
                        NAMED + ("deceased_display" to "Fictif Contrainte 1950"),
                        check("announcement_name_format"),
                    ),
                    arguments(
                        "N5 Arabic-Indic digits in the name",
                        NAMED + ("deceased_display" to "Fictif Contrainte \u0661\u0669\u0665\u0660"),
                        check("announcement_name_format"),
                    ),
                    arguments(
                        "N5 81 characters",
                        NAMED + ("deceased_display" to "Fictif Contrainte" + "a".repeat(64)),
                        check("announcement_name_format"),
                    ),
                    arguments(
                        "N5 a trailing space",
                        NAMED + ("deceased_display" to "Fictif Contrainte "),
                        check("announcement_name_format"),
                    ),
                    arguments("N5 a comma", NAMED + ("deceased_display" to "Fictif Contrainte, cancer"), check("announcement_name_format")),
                    arguments(
                        "N5 an emoji",
                        NAMED + ("deceased_display" to "Fictif Contrainte \uD83D\uDE4F"),
                        check("announcement_name_format"),
                    ),
                    arguments(
                        "N5 a decomposed letter, which the API normalizes",
                        NAMED + ("deceased_display" to "Fictif Contrainte E\u0301"),
                        check("announcement_name_format"),
                    ),
                    arguments(
                        "C5 a prayer the day before the creation",
                        NAMED + ("prayer_date" to "2026-11-29"),
                        check("announcement_prayer_date_bound"),
                    ),
                    arguments(
                        "C5 a prayer 11 days after the creation",
                        NAMED + ("prayer_date" to "2026-12-11"),
                        check("announcement_prayer_date_bound"),
                    ),
                    arguments(
                        "C5 created at 23:30 UTC on 30/11, already 1/12 in Brussels, for a prayer on 30/11",
                        NAMED +
                            mapOf(
                                "created_at" to "2026-11-30T23:30:00Z",
                                "published_at" to "2026-11-30T23:30:00Z",
                                "prayer_date" to "2026-11-30",
                            ),
                        check("announcement_prayer_date_bound"),
                    ),
                    arguments(
                        "JUMUA on a Thursday",
                        NAMED + mapOf("prayer" to "JUMUA", "prayer_date" to "2026-12-03"),
                        check("announcement_jumua_on_friday"),
                    ),
                    arguments(
                        "an estimated time with seconds",
                        NAMED + ("estimated_time" to "13:30:15"),
                        check("announcement_estimated_time_check"),
                    ),
                    arguments("CEMETERY without a key", NAMED + ("burial_kind" to "CEMETERY"), check("announcement_burial_details")),
                    arguments(
                        "REPATRIATION with a cemetery",
                        NAMED +
                            mapOf(
                                "burial_kind" to "REPATRIATION",
                                "repatriation_country" to "MA",
                                "burial_cemetery_key" to "cimetiere-fictif-test",
                            ),
                        check("announcement_burial_details"),
                    ),
                    arguments("UNKNOWN with a country", NAMED + ("repatriation_country" to "MA"), check("announcement_burial_details")),
                    arguments(
                        "an unknown cemetery",
                        NAMED + mapOf("burial_kind" to "CEMETERY", "burial_cemetery_key" to "cimetiere-fictif-inconnu"),
                        Refusal(SqlStates.FOREIGN_KEY, "announcement_burial_cemetery_key_fkey"),
                    ),
                    arguments(
                        "the mosque of the prayer is a funeral home",
                        NAMED + ("mosque_id" to FUNERAL_HOME),
                        Refusal(SqlStates.FOREIGN_KEY, "announcement_mosque_fkey"),
                    ),
                    arguments(
                        "published by a commune",
                        NAMED + mapOf("organization_id" to COMMUNE, "organization_type" to "COMMUNE"),
                        check("announcement_organization_type_check"),
                    ),
                    arguments("PUBLISHED without published_at", NAMED + ("published_at" to null), check("announcement_status_timestamps")),
                    arguments("PUBLISHED without a token", NAMED + ("withdrawal_token_hash" to null), check("announcement_live_fields")),
                    arguments("PUBLISHED without a gender", NAMED + ("gender" to null), check("announcement_live_fields")),
                    arguments(
                        "a draft reviewed",
                        NAMED + mapOf("status" to "DRAFT", "published_at" to null, "reviewed_at" to NOW),
                        check("announcement_published_fields"),
                    ),
                    arguments(
                        "withdrawn and not purged",
                        NAMED + mapOf("status" to "WITHDRAWN", "withdrawn_at" to NOW, "withdrawn_by" to "TEAM"),
                        check("announcement_purged_when_ended"),
                    ),
                    arguments(
                        "published with purged_at",
                        WITHDRAWN + mapOf("status" to "PUBLISHED", "withdrawn_at" to null, "withdrawn_by" to null),
                        check("announcement_purged_when_ended"),
                    ),
                    arguments("withdrawn without withdrawn_by", WITHDRAWN + ("withdrawn_by" to null), check("announcement_withdrawn_by")),
                    arguments("R21 purged, keeping the gender", WITHDRAWN + ("gender" to "MALE"), check("announcement_purged_row")),
                    arguments(
                        "R21 purged, keeping the name",
                        WITHDRAWN + ("deceased_display" to CONSTRAINT_NAME),
                        check("announcement_purged_row"),
                    ),
                    arguments("a short id of 9 characters", NAMED + ("short_id" to "AbCdEfGhI"), check("announcement_short_id_check")),
                    arguments(
                        "a token hash in capitals",
                        NAMED + ("withdrawal_token_hash" to "A".repeat(64)),
                        check("announcement_withdrawal_token_hash_check"),
                    ),
                )

            private const val WHERE = "WHERE short_id = 'AbCdEfGhIj' RETURNING 1"

            @JvmStatic
            @Suppress("LongMethod") // One line per case of the trigger (M2-16 spec, section 2.1).
            fun refusedUpdates(): List<Arguments> =
                listOf(
                    arguments(
                        "R18 a name after publication",
                        ANONYMOUS,
                        "UPDATE announcement SET consent_name = true, deceased_display = :name $WHERE",
                        "name cannot be added after publication",
                    ),
                    arguments(
                        "R18 a name back after the anonymisation",
                        NAMED + ("deceased_display" to null),
                        "UPDATE announcement SET deceased_display = :name $WHERE",
                        "name cannot be added after publication",
                    ),
                    arguments(
                        "R18 the consent given after publication",
                        ANONYMOUS,
                        "UPDATE announcement SET consent_name = true, consent_text_version = '2026-10-28' $WHERE",
                        "consent proof is immutable after publication",
                    ),
                    arguments(
                        "R18 consent_name from false to true",
                        ANONYMOUS + ("consent_text_version" to "2026-10-28"),
                        "UPDATE announcement SET consent_name = true $WHERE",
                        "consent cannot be given after publication",
                    ),
                    arguments(
                        "C5 a prayer moved earlier",
                        ANONYMOUS,
                        "UPDATE announcement SET prayer_date = '2026-11-30' $WHERE",
                        "prayer date can only move later",
                    ),
                    arguments(
                        "created_at",
                        ANONYMOUS,
                        "UPDATE announcement SET created_at = created_at - interval '1 day' $WHERE",
                        "immutable announcement column",
                    ),
                    arguments(
                        "the short id",
                        ANONYMOUS,
                        "UPDATE announcement SET short_id = 'ZyXwVuTsRq' $WHERE",
                        "immutable announcement column",
                    ),
                    arguments(
                        "the organization",
                        ANONYMOUS,
                        "UPDATE announcement SET organization_id = '$FUNERAL_HOME', organization_type = 'FUNERAL_HOME' $WHERE",
                        "immutable announcement column",
                    ),
                    arguments(
                        "a withdrawn announcement published again",
                        WITHDRAWN,
                        "UPDATE announcement SET status = 'PUBLISHED', withdrawn_at = NULL, withdrawn_by = NULL, purged_at = NULL $WHERE",
                        "announcement status is final",
                    ),
                    arguments("a purge undone", WITHDRAWN, "UPDATE announcement SET purged_at = NULL $WHERE", "purged announcement"),
                    arguments(
                        "P7 the version of the consent text",
                        NAMED,
                        "UPDATE announcement SET consent_text_version = '2027-01-01' $WHERE",
                        "consent proof is immutable after publication",
                    ),
                    arguments(
                        "P7 published_at",
                        NAMED,
                        "UPDATE announcement SET published_at = published_at + interval '1 minute' $WHERE",
                        "consent proof is immutable after publication",
                    ),
                    arguments(
                        "P7 another publisher",
                        NAMED,
                        "UPDATE announcement SET publisher_id = '$OTHER_PUBLISHER' $WHERE",
                        "publisher can only be cleared after publication",
                    ),
                )

            @JvmStatic
            fun acceptedUpdates(): List<Arguments> =
                listOf(
                    arguments(
                        "ADR 0003 the spelling of a consented name",
                        NAMED,
                        "UPDATE announcement SET deceased_display = 'Fictif Exemplaire' $WHERE",
                    ),
                    arguments(
                        "ADR 0003 the anonymisation, which keeps the version of the consent text",
                        NAMED,
                        "UPDATE announcement SET deceased_display = NULL, consent_name = false $WHERE",
                    ),
                    arguments("C5 a postponement of 2 days", ANONYMOUS, "UPDATE announcement SET prayer_date = '2026-12-03' $WHERE"),
                    arguments(
                        "ADR 0003 a withdrawal and its purge in one statement",
                        NAMED,
                        "UPDATE announcement SET status = 'WITHDRAWN', withdrawn_at = '$NOW', withdrawn_by = 'PUBLISHER', " +
                            "purged_at = '$NOW', deceased_display = NULL, gender = NULL, withdrawal_token_hash = NULL $WHERE",
                    ),
                    arguments(
                        "ADR 0003 an expiry and its purge in one statement",
                        NAMED + mapOf("estimated_time" to "13:30", "ceremony_language" to "ar"),
                        "UPDATE announcement SET status = 'EXPIRED', purged_at = '$NOW', deceased_display = NULL, gender = NULL, " +
                            "withdrawal_token_hash = NULL, estimated_time = NULL, ceremony_language = NULL $WHERE",
                    ),
                    arguments(
                        "R18 a draft that gets a name as it is published",
                        ANONYMOUS + mapOf("status" to "DRAFT", "published_at" to null, "withdrawal_token_hash" to null),
                        "UPDATE announcement SET status = 'PUBLISHED', published_at = '$NOW', withdrawal_token_hash = '${"b".repeat(
                            64,
                        )}', " +
                            "consent_name = true, consent_text_version = '2026-10-28', deceased_display = 'Fictif Exemple' $WHERE",
                    ),
                    arguments("P3 P7 the publisher cleared", NAMED, "UPDATE announcement SET publisher_id = NULL $WHERE"),
                )

            val REPORT_COLUMNS =
                mapOf("announcement_id" to "uuid", "type" to "text", "created_at" to "timestamptz", "expires_at" to "timestamptz")

            /** A report on [ANNOUNCEMENT], due at its deadline: 2026-12-08 00:00 in Brussels. */
            val REPORT: Map<String, String?> =
                mapOf(
                    "announcement_id" to ANNOUNCEMENT,
                    "type" to "WRONG_INFO",
                    "created_at" to NOW,
                    "expires_at" to "2026-12-07T23:00:00Z",
                )
        }
    }
