package be.mazipro.janaza.retention

import be.mazipro.janaza.BRUSSELS
import be.mazipro.janaza.announcement.rules.Deadlines
import org.slf4j.LoggerFactory
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.EnumMap
import java.util.UUID

/** The advisory lock of the job, "JZretent" (M2-20 spec, section 2): one batch of one pass at a time, across instances. */
internal const val RETENTION_LOCK = 0x4A5A_7265_7465_6E74L

/** Rows per batch, one batch per transaction (M2-20 spec, section 2). */
const val BATCH_SIZE = 500

/**
 * A step that processes its rows in batches (M2-20 spec, section 2): [due] finds and locks a batch, [process] writes it
 * with its audit rows, in the same transaction; [RetentionBatches] runs them.
 */
abstract class BatchedStep(
    private val batches: RetentionBatches,
    /** Rows per batch. */
    val batchSize: Int,
) : RetentionStep {
    /**
     * At most [limit] rows due at [now], none of [excluded], locked FOR UPDATE SKIP LOCKED: a row that an API request holds
     * is left to the next pass.
     */
    abstract fun due(
        now: Instant,
        excluded: Set<UUID>,
        limit: Int,
    ): List<UUID>

    /**
     * Writes those of [ids] still due at [now], locked again (the retry of a row runs in its own transaction), with their
     * audit rows; returns the counts.
     */
    abstract fun process(
        now: Instant,
        ids: List<UUID>,
    ): Map<RetentionCounter, Int>

    final override fun run(now: Instant): StepResult = batches.run(this, now)
}

/**
 * Runs a [BatchedStep] (M2-20 spec, section 2; ADR 0003, pre-mortem 3): one batch per transaction, each starting with the
 * advisory lock of the job, until a batch is not full. A transaction that cannot take the lock, held by another instance,
 * finds nothing: the rest of the step is left to the next pass. When a batch fails, its rows are retried one by one, each
 * in its own transaction: a row that fails again is counted, logged by its id only (a pseudonymous identifier, P11) and
 * skipped for the rest of the pass, so that it never blocks the others.
 */
@Component
class RetentionBatches(
    private val jdbc: JdbcClient,
    transactionManager: PlatformTransactionManager,
) {
    private val transactions = TransactionTemplate(transactionManager)

    fun run(
        step: BatchedStep,
        now: Instant,
    ): StepResult {
        val counts = EnumMap<RetentionCounter, Int>(RetentionCounter::class.java)
        val excluded = mutableSetOf<UUID>()
        var skipped = 0
        var more = true
        while (more) {
            val batch = attempt(step, now) { step.due(now, excluded, step.batchSize) }
            counts.add(batch.counts)
            more = batch.found.size == step.batchSize
            batch.failure?.let { failure ->
                log.warn("retention.step {} batch failed, its rows retried one by one: {}", step.name, diagnosis(failure))
                excluded += batch.found
                skipped += retry(step, now, batch.found, counts)
            }
        }
        return StepResult(counts, skipped)
    }

    /** The rows [ids] of a failed batch, one transaction each, their counts added to [counts]; returns the rows skipped. */
    private fun retry(
        step: BatchedStep,
        now: Instant,
        ids: List<UUID>,
        counts: EnumMap<RetentionCounter, Int>,
    ): Int {
        var skipped = 0
        for (id in ids) {
            val row = attempt(step, now) { listOf(id) }
            counts.add(row.counts)
            row.failure?.let {
                skipped++
                log.error("retention.step {} skipped row {}: {}", step.name, id, diagnosis(it))
            }
        }
        return skipped
    }

    /**
     * One transaction: the lock, the rows that [find] returns, and their writing. Without the lock, nothing is found. A
     * failed writing is rolled back here, so that nothing outside sees its exception, whose message may quote a row.
     */
    @Suppress("TooGenericExceptionCaught") // Any failure of a batch, a bug included, sends its rows to the retry.
    private fun attempt(
        step: BatchedStep,
        now: Instant,
        find: () -> List<UUID>,
    ): Attempt =
        transactions.execute { status ->
            val ids = if (locked()) find() else emptyList()
            try {
                Attempt(ids, if (ids.isEmpty()) emptyMap() else step.process(now, ids), failure = null)
            } catch (failure: RuntimeException) {
                status.setRollbackOnly()
                Attempt(ids, emptyMap(), failure)
            }
        }

    /** True when this transaction holds the lock of the job, released at its end; false when another one holds it. */
    private fun locked(): Boolean =
        jdbc
            .sql("SELECT pg_try_advisory_xact_lock(:key)")
            .param("key", RETENTION_LOCK)
            .query(Boolean::class.java)
            .single()
}

/** One transaction of a step: the rows [found], their [counts] once written, or the [failure] that rolled them back. */
private class Attempt(
    val found: List<UUID>,
    val counts: Map<RetentionCounter, Int>,
    val failure: RuntimeException?,
)

private fun EnumMap<RetentionCounter, Int>.add(more: Map<RetentionCounter, Int>) {
    more.forEach { (counter, count) -> merge(counter, count, Int::plus) }
}

// The deadlines of the job, computed in Kotlin from the injected clock, in Brussels, then bound as parameters (M2-20 spec,
// section 2): no query uses the database's now(), but the bound of the audit step (section 3.6).

private const val KEPT_MONTHS = 12L

/** [now] minus 12 months, in Brussels: the end of the audit trail, of the report rows and of the purged publisher rows. */
internal fun twelveMonthsBefore(now: Instant): Instant = now.atZone(BRUSSELS).minusMonths(KEPT_MONTHS).toInstant()

/** [now] minus [days] days, in Brussels. */
internal fun daysBefore(
    now: Instant,
    days: Long,
): Instant = now.atZone(BRUSSELS).minusDays(days).toInstant()

/** The last prayer date whose private log has ended at [now]: today in Brussels, 12 months back (ADR 0003, point 6). */
internal fun lastPrivateLogDate(now: Instant): LocalDate = Deadlines.today(now).minusMonths(KEPT_MONTHS)

/** An instant as a bound parameter of type timestamptz. */
internal fun utc(instant: Instant): OffsetDateTime = instant.atOffset(ZoneOffset.UTC)

/** [ids] as a PostgreSQL array literal, bound as one parameter and cast to uuid[]: a UUID holds no character to escape. */
internal fun uuidArray(ids: Collection<UUID>): String = ids.joinToString(",", "{", "}")

private val log = LoggerFactory.getLogger(RetentionBatches::class.java)
