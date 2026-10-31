package be.mazipro.janaza.account

import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.TEST_NOW
import be.mazipro.janaza.insertAccount
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Timestamp
import java.time.Clock
import java.time.ZoneOffset
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The adminCommand command (M2-15 spec, section 6; ADR 0003, point 3), on the database of the tests through plain JDBC,
 * without the Spring context: its arguments, its output, its exit codes and its audit lines. It commits: the accounts are
 * deleted after each test, the audit lines stay (append-only, and without any value).
 */
class AdminCommandTests
    @Autowired
    constructor(
        private val jdbc: JdbcTemplate,
        private val postgres: PostgreSQLContainer,
    ) : PostgisIntegrationTest() {
        private val clock = Clock.fixed(TEST_NOW, ZoneOffset.UTC)

        private val env: Map<String, String>
            get() =
                mapOf(
                    "POSTGRES_HOST" to postgres.host,
                    "POSTGRES_PORT" to postgres.firstMappedPort.toString(),
                    "POSTGRES_DB" to postgres.databaseName,
                    "POSTGRES_USER" to postgres.username,
                    "POSTGRES_PASSWORD" to postgres.password,
                )

        @AfterEach
        fun deleteAccounts() {
            jdbc.update("DELETE FROM account WHERE firebase_uid LIKE 'test-uid-command-%'")
        }

        private fun run(
            vararg args: String,
            env: Map<String, String> = this.env,
        ): Pair<Int, List<String>> {
            val lines = mutableListOf<String>()
            val code = adminCommand(args.toList(), env, clock) { lines += it }
            return code to lines
        }

        @Test
        fun `ADR 0003 grant sets is_admin, with an ADMIN_GRANTED audit line of the system, and exits with 0`() {
            val id = jdbc.insertAccount(UID)

            assertEquals(0 to listOf("$id is now an admin"), run("grant", id.toString()))

            assertTrue(isAdmin(id))
            assertEquals(
                TEST_NOW,
                jdbc.queryForObject("SELECT updated_at FROM account WHERE id = ?", Timestamp::class.java, id)?.toInstant(),
            )
            val audit = jdbc.queryForMap("SELECT * FROM audit_log WHERE target_id = ?", id)
            assertEquals("ADMIN_GRANTED", audit["action"])
            assertEquals("SYSTEM", audit["actor_kind"])
            assertEquals(null, audit["actor_id"])
            assertEquals("ACCOUNT", audit["target_kind"])
            assertEquals(
                "{is_admin}",
                jdbc.queryForObject("SELECT changed_fields::text FROM audit_log WHERE target_id = ?", String::class.java, id),
            )
        }

        @Test
        fun `ADR 0003 revoke clears is_admin, with an ADMIN_REVOKED audit line, and exits with 0`() {
            val id = jdbc.insertAccount(UID, admin = true)

            assertEquals(0 to listOf("$id is no longer an admin"), run("revoke", id.toString()))

            assertFalse(isAdmin(id))
            assertEquals(
                listOf("ADMIN_REVOKED"),
                jdbc.queryForList("SELECT action FROM audit_log WHERE target_id = ?", String::class.java, id),
            )
        }

        @Test
        fun `exits with 1 for an unknown account or one already in that state, without writing anything`() {
            val admin = jdbc.insertAccount(UID, admin = true)
            val member = jdbc.insertAccount("test-uid-command-member")

            assertEquals(1 to listOf("error: no account has this id"), run("grant", UUID.randomUUID().toString()))
            assertEquals(1 to listOf("error: the account is already an admin"), run("grant", admin.toString()))
            assertEquals(1 to listOf("error: the account is not an admin"), run("revoke", member.toString()))
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE target_id IN (?, ?)", Int::class.java, admin, member))
        }

        @Test
        fun `list prints one line per admin, its id, creation and last activity, never its Firebase UID`() {
            val admin = jdbc.insertAccount(UID, admin = true)
            jdbc.insertAccount("test-uid-command-member")

            val (code, lines) = run("list")

            assertEquals(0, code)
            assertTrue("$admin created 2026-11-02T08:00:00Z, last active on 2026-11-02" in lines, "$lines")
            assertFalse(lines.any { "test-uid" in it }, "$lines")
        }

        @Test
        fun `exits with 2 on a wrong usage, before connecting`() {
            val usage = "usage: adminCommand grant <account-id> | revoke <account-id> | list"
            listOf(
                listOf<String>() to "error: unknown arguments",
                listOf("promote", UUID.randomUUID().toString()) to "error: unknown arguments",
                listOf("list", "all") to "error: unknown arguments",
                listOf("grant") to "error: unknown arguments",
                listOf("grant", "not-a-uuid") to "error: the account id is not a UUID",
                listOf("grant", "1-1-1-1-1") to "error: the account id is not a UUID",
            ).forEach { (args, error) -> assertEquals(2 to listOf(error, usage), run(*args.toTypedArray()), "$args") }

            val id = UUID.randomUUID().toString()
            assertEquals(2 to listOf("error: POSTGRES_PASSWORD is not set", usage), run("grant", id, env = env - "POSTGRES_PASSWORD"))
            assertEquals(2 to listOf("error: POSTGRES_HOST is not set", usage), run("list", env = env + ("POSTGRES_HOST" to "")))
            assertEquals(
                2 to listOf("error: POSTGRES_PORT is not a port number", usage),
                run("list", env = env + ("POSTGRES_PORT" to "5432x")),
            )
        }

        @Test
        fun `rolls the change back when its audit line cannot be written`() {
            val id = jdbc.insertAccount(UID)
            // An audit line can only fail on a broken database: a trigger that refuses every insert stands for it.
            jdbc.execute(
                """
                CREATE FUNCTION test_refuse_audit() RETURNS trigger LANGUAGE plpgsql AS ${'$'}${'$'}
                BEGIN RAISE EXCEPTION 'refused by the test'; END ${'$'}${'$'};
                CREATE TRIGGER test_refuse_audit BEFORE INSERT ON audit_log FOR EACH ROW EXECUTE FUNCTION test_refuse_audit();
                """,
            )
            try {
                runCatching { run("grant", id.toString()) }.also { assertTrue(it.isFailure) }
            } finally {
                jdbc.execute("DROP TRIGGER test_refuse_audit ON audit_log; DROP FUNCTION test_refuse_audit();")
            }

            assertFalse(isAdmin(id))
        }

        private fun isAdmin(id: UUID): Boolean =
            jdbc.queryForObject("SELECT is_admin FROM account WHERE id = ?", Boolean::class.java, id) == true

        private companion object {
            const val UID = "test-uid-command-admin"
        }
    }
