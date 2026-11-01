package be.mazipro.janaza.audit

import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

/** Who did it (ADR 0003, point 8): a closed list, each with the id the audit keeps, if any. */
sealed interface AuditActor {
    val kind: String
    val id: UUID?

    /** A team member, by the id of the admin account. */
    data class Account(
        override val id: UUID,
    ) : AuditActor {
        override val kind: String get() = "ACCOUNT"
    }

    /** A publisher, by the id of its publisher row, which survives the deletion of the account. */
    data class Publisher(
        override val id: UUID,
    ) : AuditActor {
        override val kind: String get() = "PUBLISHER"
    }

    /** A relative, through the withdrawal link of an announcement: nobody is identified. */
    data object RelativeLink : AuditActor {
        override val kind: String get() = "RELATIVE_LINK"
        override val id: UUID? get() = null
    }

    /** An anonymous report, by its id. */
    data class PublicReport(
        val reportId: UUID,
    ) : AuditActor {
        override val kind: String get() = "PUBLIC_REPORT"
        override val id: UUID get() = reportId
    }

    /** The backend itself: the hourly job, or a server command such as AdminCommand. */
    data object System : AuditActor {
        override val kind: String get() = "SYSTEM"
        override val id: UUID? get() = null
    }
}

/**
 * What was done: the closed list of audit_log.action (V9; privacy review of the sprint 3 specs, P8), the actions of ADR
 * 0003, point 8, through M2-21. A task that adds an action adds it here and to the CHECK of audit_log, by a migration.
 */
enum class AuditAction {
    PUBLISHER_CREATED,
    PUBLISHER_INVITATION_RENEWED,
    PUBLISHER_LINKED,
    PUBLISHER_TEST_ANNOUNCEMENT,
    PUBLISHER_TRUSTED,
    PUBLISHER_REVOKED,
    PUBLISHER_PURGED,
    PUBLISHER_DELETED,
    ADMIN_GRANTED,
    ADMIN_REVOKED,
    ANNOUNCEMENT_PUBLISHED,
    ANNOUNCEMENT_CORRECTED,
    ANNOUNCEMENT_POSTPONED,
    ANNOUNCEMENT_REVIEWED,
    ANNOUNCEMENT_ANONYMISED,
    ANNOUNCEMENT_WITHDRAWN,
    ANNOUNCEMENT_EXPIRED,
    ANNOUNCEMENT_DELETED,
    WITHDRAWAL_LINK_REGENERATED,
    REPORT_DECIDED,
    REPORT_COMMENT_ERASED,
}

/**
 * A column that an action may change, named in the audit, never its value (ADR 0003, point 8). Each kind of target has
 * its own allow-list of the real columns of its table (privacy review P8): no other string can reach changed_fields.
 */
sealed interface AuditField {
    /** The name of the enumeration constant. */
    val name: String

    /** The column name, in snake_case. */
    val column: String get() = name.lowercase()
}

/** Columns of account (V9). */
enum class AccountField : AuditField { IS_ADMIN, }

/** Columns of publisher (V9). */
enum class PublisherField : AuditField {
    ORGANIZATION_ID,
    ORGANIZATION_TYPE,
    ACCOUNT_ID,
    REFERENCE_NAME,
    REFERENCE_PHONE,
    VERIFICATION_METHOD,
    VERIFICATION_KIND,
    VERIFICATION_NUMBER,
    VERIFIED_AT,
    VERIFIED_BY,
    INVITATION_CODE_HASH,
    INVITATION_EXPIRES_AT,
    TEST_ANNOUNCEMENT_AT,
    TRUSTED_AT,
    EXPIRES_AT,
    REVOKED_AT,
    PURGED_AT,
    CREATED_AT,
}

/**
 * Columns of announcement (V10) that an action may write; the generated deadlines (name_expires_at, expires_at) are never
 * written. Naming deceased_display records that a name was written or erased, never the name (ADR 0003, point 8).
 */
enum class AnnouncementField : AuditField {
    SHORT_ID,
    ORGANIZATION_ID,
    ORGANIZATION_TYPE,
    PUBLISHER_ID,
    MOSQUE_ID,
    MOSQUE_TYPE,
    CREATED_AT,
    PRAYER_DATE,
    PRAYER,
    ESTIMATED_TIME,
    BURIAL_KIND,
    BURIAL_CEMETERY_KEY,
    REPATRIATION_COUNTRY,
    CEREMONY_LANGUAGE,
    GENDER,
    CONSENT_NAME,
    CONSENT_TEXT_VERSION,
    DECEASED_DISPLAY,
    STATUS,
    PUBLISHED_AT,
    CORRECTED_AT,
    UPDATE_PUSHED_AT,
    REVIEWED_AT,
    WITHDRAWN_AT,
    WITHDRAWN_BY,
    WITHDRAWAL_TOKEN_HASH,
    PURGED_AT,
}

/** Columns of report (V6) that the moderation and the hourly job change (M2-20, M2-28). */
enum class ReportField : AuditField {
    STATUS,
    REVIEWED_AT,
    COMMENT,
    PURGED_AT,
}

/**
 * The kinds of target of audit_log.target_kind, each with the allow-list of its columns ([fields]). The back office of
 * the directory (M2-27b) adds the organizations.
 */
sealed class AuditTargetKind<F : AuditField>(
    val name: String,
    val fields: Set<F>,
) {
    data object Account : AuditTargetKind<AccountField>("ACCOUNT", AccountField.entries.toSet())

    data object Publisher : AuditTargetKind<PublisherField>("PUBLISHER", PublisherField.entries.toSet())

    data object Announcement : AuditTargetKind<AnnouncementField>("ANNOUNCEMENT", AnnouncementField.entries.toSet())

    data object Report : AuditTargetKind<ReportField>("REPORT", ReportField.entries.toSet())
}

/** What it was done to. */
data class AuditTarget<F : AuditField>(
    val kind: AuditTargetKind<F>,
    val id: UUID,
) {
    companion object {
        fun account(id: UUID) = AuditTarget(AuditTargetKind.Account, id)

        fun publisher(id: UUID) = AuditTarget(AuditTargetKind.Publisher, id)

        fun announcement(id: UUID) = AuditTarget(AuditTargetKind.Announcement, id)

        fun report(id: UUID) = AuditTarget(AuditTargetKind.Report, id)
    }
}

/**
 * The only writer of audit_log (M2-15 spec, section 7; ADR 0003, point 8): no other package inserts into it. It runs in
 * the transaction of the action it records, so that an action and its audit are written together or not at all. The
 * table is append-only: its trigger refuses any update, and the deletion of a row younger than 12 months.
 */
@Component
class AuditLog(
    private val jdbc: JdbcClient,
) {
    /** Records that [actor] did [action] to [target] at [occurredAt], changing the columns [changedFields] of the target. */
    fun <F : AuditField> record(
        actor: AuditActor,
        action: AuditAction,
        target: AuditTarget<F>,
        changedFields: Set<F>,
        occurredAt: Instant,
    ) {
        recordBatch(actor, action, target.kind, listOf(target.id), changedFields, occurredAt)
    }

    /**
     * The same action on several targets of one kind, one row each: for the batches of the hourly job (M2-20). A field
     * outside the allow-list of the target is refused, even through an unchecked cast that the compiler cannot see.
     */
    @Suppress("LongParameterList") // The columns of an audit row.
    fun <F : AuditField> recordBatch(
        actor: AuditActor,
        action: AuditAction,
        targetKind: AuditTargetKind<F>,
        targetIds: List<UUID>,
        changedFields: Set<F>,
        occurredAt: Instant,
    ) {
        require(changedFields.all { it in targetKind.fields }) { "every changed field must be a column of the target" }
        if (targetIds.isEmpty()) return
        jdbc
            .sql(
                """
                INSERT INTO audit_log (occurred_at, actor_kind, actor_id, action, target_kind, target_id, changed_fields)
                SELECT CAST(:occurredAt AS timestamptz), :actorKind, CAST(:actorId AS uuid), :action, :targetKind,
                       CAST(target_id AS uuid), ARRAY(SELECT jsonb_array_elements_text(CAST(:changedFields AS jsonb)))
                FROM jsonb_array_elements_text(CAST(:targetIds AS jsonb)) AS target_id
                """,
            ).param("occurredAt", occurredAt.atOffset(ZoneOffset.UTC))
            .param("actorKind", actor.kind)
            .param("actorId", actor.id)
            .param("action", action.name)
            .param("targetKind", targetKind.name)
            .param("targetIds", jsonArray(targetIds))
            .param("changedFields", jsonArray(changedFields.map { it.column }.sorted()))
            .update()
    }

    /** When [action] was last recorded on [target], within the 12 months the table keeps; null if never. */
    fun lastRecorded(
        action: AuditAction,
        target: AuditTarget<*>,
    ): Instant? =
        jdbc
            .sql(
                """
                SELECT occurred_at FROM audit_log WHERE action = :action AND target_kind = :targetKind AND target_id = :targetId
                ORDER BY occurred_at DESC LIMIT 1
                """,
            ).param("action", action.name)
            .param("targetKind", target.kind.name)
            .param("targetId", target.id)
            .query { rs, _ -> rs.getObject("occurred_at", OffsetDateTime::class.java).toInstant() }
            .optional()
            .orElse(null)

    // UUIDs and column names hold no character that JSON would escape.
    private fun jsonArray(values: List<Any>): String = values.joinToString(",", "[", "]") { "\"$it\"" }
}
