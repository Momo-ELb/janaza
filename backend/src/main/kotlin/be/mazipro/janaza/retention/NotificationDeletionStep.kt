package be.mazipro.janaza.retention

import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.time.Instant

private const val NOTIFICATION_BATCH_SIZE = 1_000

private const val NOTIFICATION_DAYS = 90L

/**
 * Step 7 of the pass (M2-20 spec, section 3.7; M2-18 and M2-19 spec, section 8): the internal notifications, 90 days after
 * their creation, in Brussels. Identifiers only, hence no audit. A notification also goes with its announcement (step 3),
 * its report (step 4b) or its organization, in cascade (V11).
 */
@Component
class NotificationDeletionStep(
    jdbc: JdbcClient,
    batches: RetentionBatches,
) : TableStep(jdbc, batches, NOTIFICATION_BATCH_SIZE) {
    override val name = "notifications"
    override val order = 70
    override val table = "internal_notification"
    override val condition = "created_at <= :createdBefore"
    override val write = "DELETE FROM internal_notification"
    override val counter = RetentionCounter.NOTIFICATIONS_DELETED

    override fun parameters(now: Instant): Map<String, Any> = mapOf("createdBefore" to utc(daysBefore(now, NOTIFICATION_DAYS)))
}
