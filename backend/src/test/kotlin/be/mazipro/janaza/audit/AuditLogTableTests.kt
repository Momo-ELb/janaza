package be.mazipro.janaza.audit

import be.mazipro.janaza.PostgisIntegrationTest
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
import org.springframework.dao.DataAccessException
import javax.sql.DataSource
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * The audit_log table of V9 (E3; ADR 0003, point 8; M2-15 spec, section 3, with the privacy review of the sprint 3 specs,
 * P8): append-only, a closed list of actions, column names only. Every row is rolled back.
 */
class AuditLogTableTests
    @Autowired
    constructor(
        private val dataSource: DataSource,
    ) : PostgisIntegrationTest() {
        @Test
        fun `M2-15 E3 accepts a row of each kind of actor`() {
            rolledBack(dataSource) {
                listOf(
                    ROW,
                    ROW + mapOf("actor_kind" to "PUBLISHER"),
                    ROW + mapOf("actor_kind" to "PUBLIC_REPORT", "target_kind" to "ANNOUNCEMENT", "action" to "ANNOUNCEMENT_ANONYMISED"),
                    ROW + mapOf("actor_kind" to "RELATIVE_LINK", "actor_id" to null, "action" to "ANNOUNCEMENT_WITHDRAWN"),
                    ROW + mapOf("actor_kind" to "SYSTEM", "actor_id" to null, "changed_fields" to "{}"),
                ).forEach { insert("audit_log", COLUMNS, it) }

                assertEquals(
                    5L,
                    single(
                        "SELECT count(*) FROM audit_log WHERE target_id = CAST(:id AS uuid)",
                        Long::class.java,
                        "id" to TARGET,
                    ),
                )
            }
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("refusedRows")
        fun `M2-15 refuses a row that breaks a constraint`(
            case: String,
            row: Map<String, String?>,
            expected: Refusal,
        ) {
            rolledBack(dataSource) { assertEquals(expected, refusal("audit_log", COLUMNS, row), case) }
        }

        @Test
        fun `M2-15 P8 lists in the database exactly the actions of the code`() {
            rolledBack(dataSource) {
                val definition =
                    single(
                        "SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conname = 'audit_log_action_check'",
                        String::class.java,
                    )
                val actions = Regex("'([A-Z_]+)'").findAll(definition).map { it.groupValues[1] }.toSet()

                assertEquals(AuditAction.entries.map { it.name }.toSet(), actions)
            }
        }

        @Test
        fun `ADR 0003 the trigger refuses any update, and the deletion of a row younger than 12 months`() {
            rolledBack(dataSource) {
                insert("audit_log", COLUMNS, ROW + ("occurred_at" to "now"))
                insert("audit_log", COLUMNS, ROW + mapOf("occurred_at" to OLD, "target_id" to OLD_TARGET))

                listOf(
                    "UPDATE audit_log SET changed_fields = '{}' WHERE target_id = CAST(:id AS uuid) RETURNING 1" to TARGET,
                    "UPDATE audit_log SET changed_fields = '{}' WHERE target_id = CAST(:id AS uuid) RETURNING 1" to OLD_TARGET,
                    "DELETE FROM audit_log WHERE target_id = CAST(:id AS uuid) RETURNING 1" to TARGET,
                ).forEach { (sql, id) ->
                    val refused = savepointed { single(sql, Int::class.java, "id" to id) }
                    assertEquals(SqlStates.RESTRICT, refused.sqlState, sql)
                }
                // A row older than 12 months by the database's clock goes (M2-20).
                assertEquals(
                    1,
                    single(
                        "DELETE FROM audit_log WHERE target_id = CAST(:id AS uuid) RETURNING 1",
                        Int::class.java,
                        "id" to OLD_TARGET,
                    ),
                )
            }
        }

        @Test
        fun `ADR 0003 the trigger's messages carry no value`() {
            rolledBack(dataSource) {
                insert("audit_log", COLUMNS, ROW + ("occurred_at" to "now"))

                val refused =
                    savepointed {
                        single(
                            "DELETE FROM audit_log WHERE target_id = CAST(:id AS uuid) RETURNING 1",
                            Int::class.java,
                            "id" to TARGET,
                        )
                    }

                assertEquals("audit_log rows are kept 12 months", refused.serverErrorMessage?.message)
                assertTrue(TARGET !in refused.message.orEmpty())
            }
        }

        /** The PostgreSQL error of [work], the connection rolled back to where it was. */
        private fun RolledBackSql.savepointed(work: () -> Unit): PSQLException =
            withSavepoint {
                val exception = assertFailsWith<DataAccessException> { work() }
                generateSequence<Throwable>(exception) { it.cause }.filterIsInstance<PSQLException>().first()
            }

        companion object {
            const val TARGET = "0192f0c4-0000-7000-8000-0000000000a1"
            const val OLD_TARGET = "0192f0c4-0000-7000-8000-0000000000a2"
            const val OLD = "2020-01-01T00:00:00Z"

            val COLUMNS =
                mapOf(
                    "occurred_at" to "timestamptz",
                    "actor_kind" to "text",
                    "actor_id" to "uuid",
                    "action" to "text",
                    "target_kind" to "text",
                    "target_id" to "uuid",
                    "changed_fields" to "text[]",
                )

            val ROW: Map<String, String?> =
                mapOf(
                    "occurred_at" to "2026-11-02T08:00:00Z",
                    "actor_kind" to "ACCOUNT",
                    "actor_id" to "0192f0c4-0000-7000-8000-00000000000a",
                    "action" to "PUBLISHER_TRUSTED",
                    "target_kind" to "PUBLISHER",
                    "target_id" to TARGET,
                    "changed_fields" to "{trusted_at}",
                )

            private fun check(constraint: String) = Refusal(SqlStates.CHECK, constraint)

            @JvmStatic
            fun refusedRows(): List<Arguments> =
                listOf(
                    arguments(
                        "a field name that looks like a value",
                        ROW + ("changed_fields" to "{\"Fictif Exemple\"}"),
                        check("audit_log_changed_fields_check"),
                    ),
                    arguments(
                        "a NULL field name",
                        ROW + ("changed_fields" to "{trusted_at,NULL}"),
                        check("audit_log_changed_fields_check"),
                    ),
                    arguments(
                        "P8 an action outside the list, though well formed",
                        ROW + ("action" to "FICTIF_ACTION"),
                        check("audit_log_action_check"),
                    ),
                    arguments("P8 an action in lower case", ROW + ("action" to "publisher_trusted"), check("audit_log_action_check")),
                    arguments("an account without its id", ROW + ("actor_id" to null), check("audit_log_actor_id")),
                    arguments("the system with an id", ROW + ("actor_kind" to "SYSTEM"), check("audit_log_actor_id")),
                    arguments("a relative link with an id", ROW + ("actor_kind" to "RELATIVE_LINK"), check("audit_log_actor_id")),
                    arguments(
                        "an unknown kind of actor",
                        ROW + mapOf("actor_kind" to "ANONYMOUS", "actor_id" to null),
                        check("audit_log_actor_kind_check"),
                    ),
                    arguments("an unknown kind of target", ROW + ("target_kind" to "DECEASED"), check("audit_log_target_kind_check")),
                    arguments("no target", ROW + ("target_id" to null), Refusal(SqlStates.NOT_NULL, "target_id")),
                )
        }
    }
