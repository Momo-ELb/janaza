package be.mazipro.janaza.retention

import be.mazipro.janaza.api.describeSafely
import org.postgresql.util.PSQLException
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.time.Duration
import java.time.Instant
import java.util.EnumMap

/** What a pass did: every counter (zero included), the rows skipped, and the steps that failed. */
data class PassResult(
    val counts: Map<RetentionCounter, Int>,
    val skipped: Int,
    val failedSteps: Int,
)

/**
 * The hourly expiry and purge pass (M2-20 spec, sections 1 and 2; ADR 0003, points 6 to 8): every [RetentionStep] in
 * order. Idempotent, so a missed pass is caught up by the next. A step that fails is logged without its message and does
 * not stop the next ones. One INFO line per pass, with numbers only (section 4).
 *
 * One pass at a time in an instance: the scheduled pass and the one of the e2e's driven clock (M2-23) wait for each other,
 * so that a pass never finds the advisory lock of the job taken by the other and leaves its rows to the next one. Across
 * instances, the advisory lock of each batch (RetentionBatches).
 */
@Component
class RetentionPass(
    steps: List<RetentionStep>,
) {
    private val steps = steps.sortedBy { it.order }

    @Synchronized
    @Suppress("TooGenericExceptionCaught") // Any failure, a bug included, must be logged without its message.
    fun runPass(now: Instant): PassResult {
        val started = System.nanoTime()
        val counts = EnumMap<RetentionCounter, Int>(RetentionCounter::class.java)
        var skipped = 0
        var failedSteps = 0
        for (step in steps) {
            try {
                val result = step.run(now)
                result.counts.forEach { (counter, count) -> counts.merge(counter, count, Int::plus) }
                skipped += result.skipped
            } catch (failure: Exception) {
                failedSteps++
                log.error("retention.step {} failed: {}", step.name, diagnosis(failure))
            }
        }
        val pass = PassResult(RetentionCounter.entries.associateWith { counts.getOrDefault(it, 0) }, skipped, failedSteps)
        log.info(
            "retention.pass {} skipped={} failedSteps={} durationMs={}",
            RetentionCounter.entries.joinToString(" ") { "${it.label}=${pass.counts.getValue(it)}" },
            skipped,
            failedSteps,
            Duration.ofNanos(System.nanoTime() - started).toMillis(),
        )
        return pass
    }
}

/**
 * What a failure logs (M2-20 spec, section 4, as StageKamp's AlertScheduling): the exception types, the SQLState, the
 * constraint and the table of a database error, and the first frame of our code. Never a message nor a DETAIL: a database
 * error may quote a row, a name or a comment included.
 */
internal fun diagnosis(failure: Throwable): String {
    val table =
        generateSequence(failure) { it.cause }
            .take(MAX_CAUSES)
            .filterIsInstance<PSQLException>()
            .firstNotNullOfOrNull { it.serverErrorMessage?.table }
    return listOfNotNull(describeSafely(failure), table?.let { "table $it" }).joinToString(", ")
}

private const val MAX_CAUSES = 10

private val log = LoggerFactory.getLogger(RetentionPass::class.java)
