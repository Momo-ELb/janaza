package be.mazipro.janaza.publisher

import be.mazipro.janaza.PostgisIntegrationTest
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
import org.springframework.beans.factory.annotation.Autowired
import javax.sql.DataSource
import kotlin.test.assertEquals

/**
 * The publisher table of V9 (D2, E1, N7; M2-15 spec, section 3, with the privacy review of the sprint 3 specs, P3): a valid
 * row is accepted, then each constraint refuses the row that breaks it, and only that one. Fictitious data only; every
 * row is rolled back.
 */
class PublisherTableTests
    @Autowired
    constructor(
        private val dataSource: DataSource,
    ) : PostgisIntegrationTest() {
        @Test
        fun `M2-15 N7 P3 has the columns of V9, no free text but the name of the reference person`() {
            rolledBack(dataSource) {
                val columns =
                    single(
                        "SELECT string_agg(column_name, ',' ORDER BY ordinal_position) FROM information_schema.columns " +
                            "WHERE table_name = 'publisher'",
                        String::class.java,
                    )

                assertEquals(
                    "id,organization_id,organization_type,account_id,reference_name,reference_phone,verification_method," +
                        "verification_kind,verification_number,verified_at,verified_by,invitation_code_hash,invitation_expires_at," +
                        "test_announcement_at,trusted_at,expires_at,revoked_at,purged_at,created_at",
                    columns,
                )
            }
        }

        @Test
        fun `M2-15 D2 accepts an invited publisher, then the same account for two organizations`() {
            rolledBack(dataSource) {
                givenOrganizationsAndAccount()
                insert("publisher", COLUMNS, INVITED)
                insert("publisher", COLUMNS, LINKED)
                insert("publisher", COLUMNS, LINKED + ("organization_id" to OTHER_MOSQUE))

                assertEquals(3L, single("SELECT count(*) FROM publisher WHERE reference_name = 'Fictif Référent'", Long::class.java))
            }
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("refusedRows")
        fun `M2-15 refuses a row that breaks a constraint`(
            case: String,
            row: Map<String, String?>,
            expected: Refusal,
        ) {
            rolledBack(dataSource) {
                givenOrganizationsAndAccount()
                assertEquals(expected, refusal("publisher", COLUMNS, row), case)
            }
        }

        @Test
        fun `M2-15 D2 links an account once per organization`() {
            rolledBack(dataSource) {
                givenOrganizationsAndAccount()
                insert("publisher", COLUMNS, LINKED)

                assertEquals(Refusal(SqlStates.UNIQUE, "publisher_account_once_per_organization"), refusal("publisher", COLUMNS, LINKED))
            }
        }

        @Test
        fun `M2-15 D2 links the same account again on a new row once the previous one is revoked, never twice among the others`() {
            rolledBack(dataSource) {
                givenOrganizationsAndAccount()
                val revoked = LINKED + mapOf("revoked_at" to NOW, "purged_at" to NOW, "reference_name" to null, "reference_phone" to null)
                insert("publisher", COLUMNS, revoked)
                insert("publisher", COLUMNS, revoked)
                insert("publisher", COLUMNS, LINKED)

                assertEquals(Refusal(SqlStates.UNIQUE, "publisher_account_once_per_organization"), refusal("publisher", COLUMNS, LINKED))
                assertEquals(
                    3L,
                    single("SELECT count(*) FROM publisher WHERE account_id = CAST(:id AS uuid)", Long::class.java, "id" to ACCOUNT),
                )
            }
        }

        @Test
        fun `M2-15 N9 the deletion of an account unlinks its publisher rows, which stay`() {
            rolledBack(dataSource) {
                givenOrganizationsAndAccount()
                insert("publisher", COLUMNS, LINKED)
                single("DELETE FROM account WHERE id = CAST(:id AS uuid) RETURNING 1", Int::class.java, "id" to ACCOUNT)

                assertEquals(
                    1L,
                    single(
                        "SELECT count(*) FROM publisher WHERE organization_id = CAST(:id AS uuid) AND account_id IS NULL",
                        Long::class.java,
                        "id" to MOSQUE,
                    ),
                )
            }
        }

        @Test
        fun `M2-15 P3 nothing blocks the deletion of a purged row 12 months later (M2-20)`() {
            rolledBack(dataSource) {
                givenOrganizationsAndAccount()
                insert("publisher", COLUMNS, PURGED)

                // The only foreign key to publisher sets announcement.publisher_id to NULL (V10, P7).
                val referencing =
                    single(
                        "SELECT string_agg(conname || ':' || confdeltype::text, ',') FROM pg_constraint " +
                            "WHERE contype = 'f' AND confrelid = 'publisher'::regclass",
                        String::class.java,
                    )
                assertEquals("announcement_publisher_id_fkey:n", referencing)
                assertEquals(1, single("DELETE FROM publisher WHERE purged_at IS NOT NULL RETURNING 1", Int::class.java))
            }
        }

        private fun RolledBackSql.givenOrganizationsAndAccount() {
            insert(
                "account",
                ACCOUNT_COLUMNS,
                mapOf(
                    "id" to ACCOUNT,
                    "firebase_uid" to "test-uid-table",
                    "last_active_on" to "2026-11-02",
                    "created_at" to NOW,
                    "updated_at" to NOW,
                ),
            )
            val mosque = OrganizationTableTests.MOSQUE + ("verified_by" to null)
            insert("organization", OrganizationTableTests.COLUMNS + ("id" to "uuid"), mosque + ("id" to MOSQUE))
            insert("organization", OrganizationTableTests.COLUMNS + ("id" to "uuid"), mosque + ("id" to OTHER_MOSQUE))
            insert(
                "organization",
                OrganizationTableTests.COLUMNS + ("id" to "uuid"),
                OrganizationTableTests.COMMUNE + ("id" to COMMUNE),
            )
        }

        companion object {
            const val NOW = "2026-11-02T08:00:00Z"
            const val ACCOUNT = "0192f0c4-0000-7000-8000-00000000000a"
            const val MOSQUE = "0192f0c4-0000-7000-8000-0000000000b1"
            const val OTHER_MOSQUE = "0192f0c4-0000-7000-8000-0000000000b2"
            const val COMMUNE = "0192f0c4-0000-7000-8000-0000000000c1"

            val ACCOUNT_COLUMNS =
                mapOf(
                    "id" to "uuid",
                    "firebase_uid" to "text",
                    "last_active_on" to "date",
                    "created_at" to "timestamptz",
                    "updated_at" to "timestamptz",
                )

            val COLUMNS =
                mapOf(
                    "organization_id" to "uuid",
                    "organization_type" to "text",
                    "account_id" to "uuid",
                    "reference_name" to "text",
                    "reference_phone" to "text",
                    "verification_method" to "text",
                    "verification_kind" to "text",
                    "verification_number" to "text",
                    "verified_at" to "timestamptz",
                    "verified_by" to "uuid",
                    "invitation_code_hash" to "text",
                    "invitation_expires_at" to "timestamptz",
                    "test_announcement_at" to "timestamptz",
                    "trusted_at" to "timestamptz",
                    "expires_at" to "timestamptz",
                    "revoked_at" to "timestamptz",
                    "purged_at" to "timestamptz",
                    "created_at" to "timestamptz",
                )

            val INVITED: Map<String, String?> =
                mapOf(
                    "organization_id" to MOSQUE,
                    "organization_type" to "MOSQUE",
                    "reference_name" to "Fictif Référent",
                    "reference_phone" to "+32000000001",
                    "verification_method" to "PHONE_CALL",
                    "verification_kind" to "BCE",
                    "verification_number" to "0000000000",
                    "verified_at" to NOW,
                    "verified_by" to ACCOUNT,
                    "invitation_code_hash" to "0".repeat(64),
                    "invitation_expires_at" to "2026-11-05T08:00:00Z",
                    "expires_at" to "2027-11-02T08:00:00Z",
                    "created_at" to NOW,
                )

            val LINKED: Map<String, String?> =
                INVITED + mapOf("account_id" to ACCOUNT, "invitation_code_hash" to null, "invitation_expires_at" to null)

            val PURGED: Map<String, String?> =
                INVITED + mapOf("reference_name" to null, "reference_phone" to null, "purged_at" to NOW) +
                    mapOf("invitation_code_hash" to null, "invitation_expires_at" to null)

            private fun check(constraint: String) = Refusal(SqlStates.CHECK, constraint)

            @JvmStatic
            fun refusedRows(): List<Arguments> =
                listOf(
                    arguments(
                        "a publisher of a commune",
                        INVITED + mapOf("organization_id" to COMMUNE, "organization_type" to "COMMUNE"),
                        check("publisher_organization_type_check"),
                    ),
                    arguments(
                        "a type that is not the organization's",
                        INVITED + ("organization_type" to "FUNERAL_HOME"),
                        Refusal(SqlStates.FOREIGN_KEY, "publisher_organization_fkey"),
                    ),
                    arguments(
                        "a code on a linked row",
                        LINKED + mapOf("invitation_code_hash" to "0".repeat(64), "invitation_expires_at" to "2026-11-05T08:00:00Z"),
                        check("publisher_invitation_not_linked"),
                    ),
                    arguments("a hash without its expiry", INVITED + ("invitation_expires_at" to null), check("publisher_invitation_pair")),
                    arguments("an expiry without its hash", INVITED + ("invitation_code_hash" to null), check("publisher_invitation_pair")),
                    arguments(
                        "a hash in upper case",
                        INVITED + ("invitation_code_hash" to "A".repeat(64)),
                        check("publisher_invitation_code_hash_check"),
                    ),
                    arguments("trusted without a test announcement", LINKED + ("trusted_at" to NOW), check("publisher_trusted_after_test")),
                ) + refusedReferences()

            /** The reference person and the verification of the organization (N7, R19, P3). */
            private fun refusedReferences(): List<Arguments> =
                listOf(
                    arguments(
                        "a purge that keeps the name",
                        PURGED + ("reference_name" to "Fictif Référent"),
                        check("publisher_reference_until_purge"),
                    ),
                    arguments(
                        "a purge that keeps the code",
                        PURGED + ("invitation_code_hash" to "0".repeat(64)) + ("invitation_expires_at" to NOW),
                        check("publisher_reference_until_purge"),
                    ),
                    arguments("no name before the purge", INVITED + ("reference_name" to null), check("publisher_reference_until_purge")),
                    arguments("no phone before the purge", INVITED + ("reference_phone" to null), check("publisher_reference_until_purge")),
                    arguments(
                        "a phone that is not E.164",
                        INVITED + ("reference_phone" to "0470000000"),
                        check("publisher_reference_phone_check"),
                    ),
                    arguments("a name of one character", INVITED + ("reference_name" to "F"), check("publisher_reference_name_check")),
                    arguments(
                        "a name with a trailing space",
                        INVITED + ("reference_name" to "Fictif Référent "),
                        check("publisher_reference_name_check"),
                    ),
                    arguments("expires_at = verified_at", INVITED + ("expires_at" to NOW), check("publisher_expires_after_verification")),
                    arguments(
                        "an unknown method",
                        INVITED + ("verification_method" to "E_MAIL"),
                        check("publisher_verification_method_check"),
                    ),
                    arguments(
                        "P3 an unknown kind of number",
                        INVITED + ("verification_kind" to "PASSPORT"),
                        check("publisher_verification_kind_check"),
                    ),
                    arguments(
                        "P3 a number with letters",
                        INVITED + ("verification_number" to "Fictif 000"),
                        check("publisher_verification_number_check"),
                    ),
                    arguments(
                        "P3 a number with dots",
                        INVITED + ("verification_number" to "0000.000.000"),
                        check("publisher_verification_number_check"),
                    ),
                    arguments(
                        "P3 a national register number, 11 digits",
                        INVITED + ("verification_number" to "00000000000"),
                        check("publisher_verification_number_check"),
                    ),
                    arguments(
                        "an unknown verifier",
                        INVITED + ("verified_by" to COMMUNE),
                        Refusal(SqlStates.FOREIGN_KEY, "publisher_verified_by_fkey"),
                    ),
                    arguments("no expiry", INVITED + ("expires_at" to null), Refusal(SqlStates.NOT_NULL, "expires_at")),
                )
        }
    }
