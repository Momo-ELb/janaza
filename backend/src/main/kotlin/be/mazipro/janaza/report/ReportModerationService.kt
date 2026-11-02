package be.mazipro.janaza.report

import be.mazipro.janaza.account.AccountRepository
import be.mazipro.janaza.announcement.rules.AnnouncementViews
import be.mazipro.janaza.api.ConflictException
import be.mazipro.janaza.api.CursorPagination
import be.mazipro.janaza.api.ForbiddenException
import be.mazipro.janaza.api.InvalidParameterException
import be.mazipro.janaza.api.NotFoundException
import be.mazipro.janaza.api.OpaqueCursor
import be.mazipro.janaza.api.ParameterError
import be.mazipro.janaza.audit.AuditAction
import be.mazipro.janaza.audit.AuditActor
import be.mazipro.janaza.audit.AuditLog
import be.mazipro.janaza.audit.AuditTarget
import be.mazipro.janaza.audit.ReportField
import be.mazipro.janaza.security.FirebaseUid
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.util.UUID

/** The detail of the 404 of an unknown report. */
const val REPORT_NOT_FOUND = "No report has this id"

/** The detail of the 409 of a second decision. */
const val REPORT_ALREADY_DECIDED = "the report is already decided"

/** What a decision writes on every report (M2-21 spec, section 7). */
private val DECIDED_FIELDS = setOf(ReportField.STATUS, ReportField.REVIEWED_AT)

/** What a decision writes on a report on an announcement too, and what the erasure of a comment writes (S1). */
private val ERASED_FIELDS = setOf(ReportField.COMMENT, ReportField.PURGED_AT)

private const val MAX_LIMIT = 100

/** The parts of a cursor of the queue: the queue, the creation and the id of the last report of the page. */
private const val QUEUE_CURSOR_PARTS = 3

/**
 * The reports as the team decides them (F3, N9, S1; M2-21 spec, section 7), on the routes of the admins (`is_admin` read
 * in the database before the controller). A decision withdraws and masks nothing: the team does it on the routes of
 * M2-18. Every write is audited, never with a value: the comment is never copied anywhere.
 */
@Service
class ReportModerationService(
    private val accounts: AccountRepository,
    private val reports: ReportModerationRepository,
    private val audit: AuditLog,
    private val clock: Clock,
) {
    /** A page of the queue: the reports on an announcement first (P12), then the oldest first. */
    @Transactional
    fun queue(
        uid: FirebaseUid,
        status: ReportStatus?,
        queue: ReportQueue?,
        limit: Int,
        cursor: String?,
    ): AdminReportPage {
        admin(uid, clock.instant())
        val errors = mutableListOf<ParameterError>()
        if (limit !in 1..MAX_LIMIT) errors += ParameterError("limit", "must be between 1 and $MAX_LIMIT")
        val after = cursor?.let { decode(it, errors) }
        if (errors.isNotEmpty()) throw InvalidParameterException(errors)
        val rows = reports.queue(status, queue, after, limit + 1)
        val page = rows.take(limit)
        val next = if (rows.size > limit) page.last().let { OpaqueCursor.encode(it.queue, it.createdAt, it.id) } else null
        return AdminReportPage(page.map(::view), CursorPagination(next, next != null))
    }

    /**
     * Decides the pending report [id]: ACCEPTED or REJECTED, reviewed_at at now; on an announcement, its comment erased in
     * the same statement (S1). 400 for another status, 404 when unknown, 409 when already decided. Audited REPORT_DECIDED.
     */
    @Transactional
    fun decide(
        uid: FirebaseUid,
        id: UUID,
        request: ReportDecisionRequest,
    ): AdminReportView {
        val now = clock.instant()
        val admin = admin(uid, now)
        val status = decision(request)
        val report = pending(id)
        reports.decide(id, status, now)
        val fields = if (report.onAnnouncement) DECIDED_FIELDS + ERASED_FIELDS else DECIDED_FIELDS
        audit.record(AuditActor.Account(admin), AuditAction.REPORT_DECIDED, AuditTarget.report(id), fields, now)
        return view(reports.find(id) ?: throw NotFoundException(REPORT_NOT_FOUND))
    }

    /** The status of a decision, or the 400 of every error of its body. */
    private fun decision(request: ReportDecisionRequest): ReportStatus {
        val errors = request.formatErrors()
        val status = request.decision()
        if (errors.isNotEmpty() || status == null) throw InvalidParameterException(errors)
        return status
    }

    /** The report [id], locked: 404 when unknown, 409 when already decided. */
    private fun pending(id: UUID): LockedReport {
        val report = reports.lock(id) ?: throw NotFoundException(REPORT_NOT_FOUND)
        if (report.status != ReportStatus.PENDING) throw ConflictException(REPORT_ALREADY_DECIDED)
        return report
    }

    /**
     * Erases the comment of the report [id] (M2-14 spec, section 8; docs/legal/m2-14-signalements.md, section 6):
     * idempotent, audited REPORT_COMMENT_ERASED when it writes; 404 when unknown.
     */
    @Transactional
    fun eraseComment(
        uid: FirebaseUid,
        id: UUID,
    ) {
        val now = clock.instant()
        val admin = admin(uid, now)
        if (reports.eraseComment(id, now)) {
            audit.record(AuditActor.Account(admin), AuditAction.REPORT_COMMENT_ERASED, AuditTarget.report(id), ERASED_FIELDS, now)
        } else if (!reports.exists(id)) {
            throw NotFoundException(REPORT_NOT_FOUND)
        }
    }

    private fun view(row: ReportRow): AdminReportView {
        val announcement = row.announcement
        val kind =
            when {
                announcement != null -> ReportTargetKind.ANNOUNCEMENT
                row.organizationId != null -> ReportTargetKind.ORGANIZATION
                else -> ReportTargetKind.CEMETERY
            }
        return AdminReportView(
            id = row.id,
            type = row.type,
            status = row.status,
            comment = row.comment,
            target = ReportTargetView(kind, row.organizationId, row.cemeteryKey, announcement?.let(AnnouncementViews::summary)),
            createdAt = row.createdAt,
            reviewedAt = row.reviewedAt,
            expiresAt = row.expiresAt,
            purgedAt = row.purgedAt,
        )
    }

    /** The key of an opaque cursor of the queue, or null with its error added to [errors]. */
    private fun decode(
        cursor: String,
        errors: MutableList<ParameterError>,
    ): ReportQueueKey? =
        try {
            val (queue, createdAt, id) = OpaqueCursor.decode(cursor, QUEUE_CURSOR_PARTS)
            OpaqueCursor.parse { ReportQueueKey(ReportQueue.valueOf(queue), Instant.parse(createdAt), UUID.fromString(id)) }
        } catch (exception: InvalidParameterException) {
            errors += exception.errors
            null
        }

    /** The admin account of [uid]: `is_admin` was read in the database before the controller. */
    private fun admin(
        uid: FirebaseUid,
        now: Instant,
    ): UUID = accounts.lock(uid, now) ?: throw ForbiddenException()
}
