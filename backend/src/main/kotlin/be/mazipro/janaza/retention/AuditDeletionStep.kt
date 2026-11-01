package be.mazipro.janaza.retention

import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.time.Instant

private const val AUDIT_BATCH_SIZE = 1_000

/**
 * Step 6 of the pass (M2-20 spec, section 3.6; ADR 0003, point 8): the audit rows older than 12 months. The append-only
 * trigger of audit_log refuses a row younger than 12 months by the database's clock: the same bound here, beside the
 * injected clock's, so that a driven clock (e2e) or a clock skew never makes the step fail. Equal clocks in production.
 */
@Component
class AuditDeletionStep(
    jdbc: JdbcClient,
    batches: RetentionBatches,
) : TableStep(jdbc, batches, AUDIT_BATCH_SIZE) {
    override val name = "audit"
    override val order = 60
    override val table = "audit_log"
    override val condition = "occurred_at <= :occurredBefore AND occurred_at <= now() - interval '12 months'"
    override val write = "DELETE FROM audit_log"
    override val counter = RetentionCounter.AUDIT_DELETED

    override fun parameters(now: Instant): Map<String, Any> = mapOf("occurredBefore" to utc(twelveMonthsBefore(now)))
}
