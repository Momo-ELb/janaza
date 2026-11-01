package be.mazipro.janaza.audit

import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.TEST_NOW
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import java.sql.Timestamp
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/**
 * The single writer of audit_log (M2-15 spec, section 7; privacy review of the sprint 3 specs, P8): a closed list of
 * actors and actions, and for each kind of target an allow-list of the real columns of its table. Rolled back.
 */
@Transactional
class AuditLogTests
    @Autowired
    constructor(
        private val audit: AuditLog,
        private val jdbc: JdbcTemplate,
    ) : PostgisIntegrationTest() {
        @Test
        fun `E3 records the actor, the action, the target and the column names, sorted, at the given time`() {
            val publisher = UUID.randomUUID()
            val admin = UUID.randomUUID()

            audit.record(
                AuditActor.Account(admin),
                AuditAction.PUBLISHER_CREATED,
                AuditTarget.publisher(publisher),
                setOf(PublisherField.REFERENCE_PHONE, PublisherField.ACCOUNT_ID),
                TEST_NOW,
            )

            val row = jdbc.queryForMap("SELECT *, changed_fields::text AS fields FROM audit_log WHERE target_id = ?", publisher)
            assertEquals("ACCOUNT", row["actor_kind"])
            assertEquals(admin, row["actor_id"])
            assertEquals("PUBLISHER_CREATED", row["action"])
            assertEquals("PUBLISHER", row["target_kind"])
            assertEquals("{account_id,reference_phone}", row["fields"])
            assertEquals(TEST_NOW, (row["occurred_at"] as Timestamp).toInstant())
        }

        @Test
        fun `E3 writes the id of each kind of actor, and none for the system and a relative`() {
            val target = UUID.randomUUID()
            val id = UUID.randomUUID()
            val actors =
                listOf(
                    AuditActor.Account(id) to id,
                    AuditActor.Publisher(id) to id,
                    AuditActor.PublicReport(id) to id,
                    AuditActor.RelativeLink to null,
                    AuditActor.System to null,
                )
            val trusted = setOf(PublisherField.TRUSTED_AT)

            actors.forEach { (actor, _) ->
                audit.record(
                    actor,
                    AuditAction.PUBLISHER_TRUSTED,
                    AuditTarget.publisher(target),
                    trusted,
                    TEST_NOW,
                )
            }

            val written =
                jdbc.query(
                    "SELECT actor_kind, actor_id FROM audit_log WHERE target_id = ? ORDER BY id",
                    { rs, _ -> rs.getString(1) to rs.getObject(2, UUID::class.java) },
                    target,
                )
            assertEquals(actors.map { (actor, actorId) -> actor.kind to actorId }, written)
        }

        @Test
        fun `M2-20 records one row per target of a batch, and nothing for an empty batch`() {
            val targets = List(3) { UUID.randomUUID() }
            val purged = setOf(PublisherField.PURGED_AT)

            audit.recordBatch(AuditActor.System, AuditAction.PUBLISHER_PURGED, AuditTargetKind.Publisher, targets, purged, TEST_NOW)
            audit.recordBatch(AuditActor.System, AuditAction.PUBLISHER_PURGED, AuditTargetKind.Publisher, emptyList(), purged, TEST_NOW)

            targets.forEach { target ->
                val actions = jdbc.queryForList("SELECT action FROM audit_log WHERE target_id = ?", String::class.java, target)
                assertEquals(listOf("PUBLISHER_PURGED"), actions)
            }
        }

        @Test
        fun `P8 every field of an allow-list is a real column of its target's table`() {
            mapOf(
                AuditTargetKind.Account to "account",
                AuditTargetKind.Publisher to "publisher",
                AuditTargetKind.Announcement to "announcement",
                AuditTargetKind.Report to "report",
            ).forEach { (kind, table) ->
                val columns =
                    jdbc
                        .queryForList("SELECT column_name FROM information_schema.columns WHERE table_name = ?", String::class.java, table)
                        .toSet()
                kind.fields.forEach { field -> assertEquals(true, field.column in columns, "$table.${field.column}") }
            }
            assertEquals(listOf("is_admin"), AuditTargetKind.Account.fields.map { it.column })
            assertEquals(
                setOf("status", "reviewed_at", "comment", "purged_at"),
                AuditTargetKind.Report.fields
                    .map { it.column }
                    .toSet(),
            )
        }

        @Test
        fun `M2-16 ADR 0003 every column of announcement can be named, but the id and the generated deadlines`() {
            val columns =
                jdbc
                    .queryForList(
                        "SELECT column_name FROM information_schema.columns WHERE table_name = 'announcement' AND is_generated = 'NEVER'",
                        String::class.java,
                    ).toSet()

            assertEquals(
                columns - "id",
                AuditTargetKind.Announcement.fields
                    .map { it.column }
                    .toSet(),
            )
            assertEquals("ANNOUNCEMENT", AuditTarget.announcement(UUID.randomUUID()).kind.name)
            assertEquals("REPORT", AuditTarget.report(UUID.randomUUID()).kind.name)
        }

        @Test
        fun `P8 refuses a field outside the allow-list of the target, even through an unchecked cast`() {
            val target = UUID.randomUUID()

            @Suppress("UNCHECKED_CAST")
            val foreign = setOf(AccountField.IS_ADMIN) as Set<PublisherField>

            assertFailsWith<IllegalArgumentException> {
                audit.record(AuditActor.System, AuditAction.PUBLISHER_PURGED, AuditTarget.publisher(target), foreign, TEST_NOW)
            }
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE target_id = ?", Int::class.java, target))
        }

        @Test
        fun `E1 reads when an action was last recorded on a target`() {
            val target = UUID.randomUUID()
            val account = UUID.randomUUID()
            val linked = setOf(PublisherField.ACCOUNT_ID)
            assertNull(audit.lastRecorded(AuditAction.PUBLISHER_LINKED, AuditTarget.publisher(target)))

            listOf(TEST_NOW.minusSeconds(120), TEST_NOW.minusSeconds(60), TEST_NOW.minusSeconds(180)).forEach { at ->
                audit.record(AuditActor.Account(account), AuditAction.PUBLISHER_LINKED, AuditTarget.publisher(target), linked, at)
            }
            audit.record(AuditActor.System, AuditAction.PUBLISHER_PURGED, AuditTarget.publisher(target), emptySet(), TEST_NOW)

            assertEquals(TEST_NOW.minusSeconds(60), audit.lastRecorded(AuditAction.PUBLISHER_LINKED, AuditTarget.publisher(target)))
            assertNull(audit.lastRecorded(AuditAction.PUBLISHER_LINKED, AuditTarget.account(target)))
        }
    }
