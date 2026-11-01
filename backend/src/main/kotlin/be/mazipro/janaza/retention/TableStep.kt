package be.mazipro.janaza.retention

import org.springframework.jdbc.core.simple.JdbcClient
import java.time.Instant
import java.util.UUID

/**
 * A step on a table that the job writes itself (M2-20 spec, sections 3.4 to 3.6): [condition] tells the rows due, [write]
 * is the UPDATE or the DELETE applied to them, with the [parameters] of both, and [audit] records them. The SQL is put
 * together from these constants only: every value is a bound parameter.
 */
abstract class TableStep(
    private val jdbc: JdbcClient,
    batches: RetentionBatches,
    batchSize: Int,
) : BatchedStep(batches, batchSize) {
    /** The table. */
    protected abstract val table: String

    /** The rows due, an SQL condition on [table] without comment (it is followed by other conditions). */
    protected abstract val condition: String

    /** `UPDATE <table> SET ...` or `DELETE FROM <table>`, applied to the rows due. */
    protected abstract val write: String

    /** What the line `retention.pass` counts. */
    protected abstract val counter: RetentionCounter

    /** The parameters of [condition] and [write] at [now], beyond the ids. */
    protected abstract fun parameters(now: Instant): Map<String, Any>

    /** Records the rows [ids] written at [now] in audit_log, in the same transaction; nothing by default. */
    protected open fun audit(
        now: Instant,
        ids: List<UUID>,
    ) = Unit

    override fun due(
        now: Instant,
        excluded: Set<UUID>,
        limit: Int,
    ): List<UUID> =
        jdbc
            .sql(
                "SELECT id FROM $table WHERE $condition AND id <> ALL (CAST(:excluded AS uuid[])) " +
                    "ORDER BY id LIMIT :limit FOR UPDATE SKIP LOCKED",
            ).params(parameters(now))
            .param("excluded", uuidArray(excluded))
            .param("limit", limit)
            .query { rs, _ -> rs.getObject("id", UUID::class.java) }
            .list()

    override fun process(
        now: Instant,
        ids: List<UUID>,
    ): Map<RetentionCounter, Int> {
        val written =
            jdbc
                .sql(
                    "$write WHERE id IN (SELECT id FROM $table WHERE id = ANY (CAST(:ids AS uuid[])) AND $condition " +
                        "FOR UPDATE SKIP LOCKED) RETURNING id",
                ).params(parameters(now))
                .param("ids", uuidArray(ids))
                .query { rs, _ -> rs.getObject("id", UUID::class.java) }
                .list()
        audit(now, written)
        return mapOf(counter to written.size)
    }
}
