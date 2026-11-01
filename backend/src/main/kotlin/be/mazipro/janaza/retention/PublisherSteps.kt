package be.mazipro.janaza.retention

import be.mazipro.janaza.audit.AuditAction
import be.mazipro.janaza.audit.AuditActor
import be.mazipro.janaza.audit.AuditLog
import be.mazipro.janaza.audit.AuditTargetKind
import be.mazipro.janaza.audit.PublisherField
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.time.Instant
import java.util.UUID

// Step 5 of the pass (M2-20 spec, sections 3.5 and 3.5b; ADR 0003, point 7; privacy review P3): the reference person of a
// publisher, its only personal data, and its pseudonymous row.

private const val UNREDEEMED_INVITATION_DAYS = 30L

/** What the purge of a publisher writes, as at the revocation (AdminPublisherService). */
private val PURGED_FIELDS =
    setOf(
        PublisherField.REFERENCE_NAME,
        PublisherField.REFERENCE_PHONE,
        PublisherField.INVITATION_CODE_HASH,
        PublisherField.INVITATION_EXPIRES_AT,
        PublisherField.PURGED_AT,
    )

/**
 * Step 5: the reference person and the invitation code are purged at the revocation (a net: the revocation purges at
 * once), at the end of the verification, once the account is deleted (a net for M2-31), or 30 days after an invitation
 * that was never redeemed. The pseudonymous row stays 12 months (step 5b). Audited PUBLISHER_PURGED.
 */
@Component
class PublisherPurgeStep(
    jdbc: JdbcClient,
    batches: RetentionBatches,
    private val auditLog: AuditLog,
) : TableStep(jdbc, batches, BATCH_SIZE) {
    override val name = "publishers"
    override val order = 50
    override val table = "publisher"
    override val condition =
        "purged_at IS NULL AND (revoked_at IS NOT NULL OR expires_at <= :now " +
            "OR (account_id IS NULL AND invitation_code_hash IS NULL) " +
            "OR (account_id IS NULL AND invitation_expires_at <= :invitationEndedBefore))"
    override val write =
        "UPDATE publisher SET reference_name = NULL, reference_phone = NULL, invitation_code_hash = NULL, " +
            "invitation_expires_at = NULL, purged_at = :now"
    override val counter = RetentionCounter.PUBLISHERS_PURGED

    override fun parameters(now: Instant): Map<String, Any> =
        mapOf("now" to utc(now), "invitationEndedBefore" to utc(daysBefore(now, UNREDEEMED_INVITATION_DAYS)))

    override fun audit(
        now: Instant,
        ids: List<UUID>,
    ) = auditLog.recordBatch(AuditActor.System, AuditAction.PUBLISHER_PURGED, AuditTargetKind.Publisher, ids, PURGED_FIELDS, now)
}

/**
 * Step 5b (P3): the pseudonymous row of a purged publisher is deleted 12 months after its purge. announcement.publisher_id
 * becomes NULL (ON DELETE SET NULL, which the trigger of announcement allows): the private log reads organization_id.
 * Audited PUBLISHER_DELETED.
 */
@Component
class PublisherDeletionStep(
    jdbc: JdbcClient,
    batches: RetentionBatches,
    private val auditLog: AuditLog,
) : TableStep(jdbc, batches, BATCH_SIZE) {
    override val name = "purgedPublishers"
    override val order = 51
    override val table = "publisher"
    override val condition = "purged_at IS NOT NULL AND purged_at <= :purgedBefore"
    override val write = "DELETE FROM publisher"
    override val counter = RetentionCounter.PUBLISHERS_DELETED

    override fun parameters(now: Instant): Map<String, Any> = mapOf("purgedBefore" to utc(twelveMonthsBefore(now)))

    override fun audit(
        now: Instant,
        ids: List<UUID>,
    ) = auditLog.recordBatch(AuditActor.System, AuditAction.PUBLISHER_DELETED, AuditTargetKind.Publisher, ids, emptySet(), now)
}
