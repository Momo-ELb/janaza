package be.mazipro.janaza.report

import be.mazipro.janaza.announcement.lifecycle.AnnouncementRepository
import be.mazipro.janaza.announcement.lifecycle.AnnouncementTransitions
import be.mazipro.janaza.announcement.lifecycle.ReportableAnnouncement
import be.mazipro.janaza.api.InvalidParameterException
import be.mazipro.janaza.api.ParameterError
import be.mazipro.janaza.audit.AuditActor
import be.mazipro.janaza.notification.InternalNotificationKind
import be.mazipro.janaza.notification.InternalNotifications
import be.mazipro.janaza.notification.NotificationAudience
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID

@Service
class ReportService(
    private val repository: ReportRepository,
    private val rateLimiter: ReportRateLimiter,
    private val announcements: AnnouncementRepository,
    private val transitions: AnnouncementTransitions,
    private val notifications: InternalNotifications,
    private val clock: Clock,
) {
    /**
     * Records an anonymous report on a directory entry (B6) or on a published, live announcement by its short id (C6;
     * M2-19 spec, section 10). Every format and reference error is reported together, and none quotes a value received
     * (ADR 0003, point 1). Every request has already counted against the global limit of its bucket
     * ([ReportGlobalLimitFilter]); only valid reports count against their entry's limit.
     *
     * On an announcement whose name is shown, NAME_WITHOUT_CONSENT masks the name in this transaction (ADR 0003, point 4);
     * the team and the publishing organization are told. Any other report on an announcement tells the team (N9). The
     * answer never says whether a name was masked.
     */
    @Transactional
    fun create(request: ReportRequest): Report {
        val now = clock.instant()
        val wellFormed = request.cemeteryKey?.let { KEY.matches(it) && it.length <= MAX_KEY_LENGTH } ?: true
        val single = request.targetCount() == 1
        val target = if (single && wellFormed) target(request, now) else null
        val type = request.knownType()
        val errors =
            request.formatErrors() +
                listOfNotNull(
                    INVALID_CEMETERY_KEY.takeUnless { wellFormed },
                    referenceError(request).takeIf { single && wellFormed && target == null },
                    typeError(request, type),
                )
        if (errors.isNotEmpty() || target == null || type == null) throw InvalidParameterException(errors.distinct())
        rateLimiter.acquireForTarget(target.limitKey)
        val report = repository.insert(target, type, request.normalizedComment(), now, target.expiresAt(now))
        if (target is ReportTarget.Announcement) reported(target.announcement, type, report.id, now)
        return report
    }

    /** The active entry the request names, or null when it does not exist; an announcement locked until the end. */
    private fun target(
        request: ReportRequest,
        now: Instant,
    ): ReportTarget? {
        val organizationId = request.organizationId
        val cemeteryKey = request.cemeteryKey
        val shortId = request.announcementShortId
        return when {
            organizationId != null -> ReportTarget.Organization(organizationId).takeIf { repository.isActiveOrganization(organizationId) }

            cemeteryKey != null -> ReportTarget.Cemetery(cemeteryKey).takeIf { repository.isActiveCemetery(cemeteryKey) }

            // A malformed short id is not looked up: the same answer as an unknown one (S10).
            shortId != null && SHORT_ID.matches(shortId) -> announcements.lockReportable(shortId, now)?.let(ReportTarget::Announcement)

            else -> null
        }
    }

    /** Masks a name shown on NAME_WITHOUT_CONSENT, or tells the team of the report (M2-19 spec, sections 8.3 and 10.2). */
    private fun reported(
        announcement: ReportableAnnouncement,
        type: ReportType,
        reportId: UUID,
        now: Instant,
    ) {
        val masked =
            type == ReportType.NAME_WITHOUT_CONSENT &&
                announcement.named &&
                transitions.anonymise(announcement.id, AuditActor.PublicReport(reportId)).changed
        if (masked) {
            val audiences = listOf(NotificationAudience.Team, NotificationAudience.Organization(announcement.organizationId))
            notifications.record(InternalNotificationKind.NAME_MASKED, announcement.id, reportId, audiences, now)
        } else {
            val team = listOf(NotificationAudience.Team)
            notifications.record(InternalNotificationKind.ANNOUNCEMENT_REPORTED, announcement.id, reportId, team, now)
        }
    }

    /**
     * The error of a target named alone that is unknown or withdrawn. An announcement that is unknown, expired, withdrawn
     * or unpublished, or a malformed short id, gets the same answer (S10; ADR 0003, amendment of 2026-10-29).
     */
    private fun referenceError(request: ReportRequest): ParameterError =
        when {
            request.organizationId != null -> UNKNOWN_ORGANIZATION
            request.cemeteryKey != null -> UNKNOWN_CEMETERY
            else -> UNKNOWN_ANNOUNCEMENT
        }

    /** A known type of the other kind of target: a directory entry and an announcement have their own types (V6). */
    private fun typeError(
        request: ReportRequest,
        type: ReportType?,
    ): ParameterError? {
        if (request.targetCount() != 1 || type == null) return null
        val allowed = if (request.announcementShortId != null) ANNOUNCEMENT_TYPES else DIRECTORY_TYPES
        return if (type in allowed) null else ParameterError("type", "not a report type for this target")
    }

    companion object {
        val UNKNOWN_ORGANIZATION = ParameterError("organizationId", "unknown organization")
        val UNKNOWN_CEMETERY = ParameterError("cemeteryKey", "unknown cemetery")
        val UNKNOWN_ANNOUNCEMENT = ParameterError("announcementShortId", "unknown announcement")
        private val INVALID_CEMETERY_KEY = ParameterError("cemeteryKey", "invalid value")

        val DIRECTORY_TYPES = setOf(ReportType.WRONG_INFO, ReportType.CLOSED, ReportType.WRONG_CONTACT, ReportType.OTHER)
        val ANNOUNCEMENT_TYPES =
            setOf(ReportType.WITHDRAWAL_REQUEST, ReportType.NAME_WITHOUT_CONSENT, ReportType.FALSE_ANNOUNCEMENT, ReportType.WRONG_INFO)

        /** ADR 0003, point 7: the comment of a report on a directory entry is purged 90 days after its creation (M2-20). */
        val DIRECTORY_RETENTION: Duration = Duration.ofDays(90)

        private val KEY = Regex("^[a-z0-9]+(-[a-z0-9]+)*$")
        private const val MAX_KEY_LENGTH = 60
        private val SHORT_ID = Regex("^[0-9A-Za-z]{10}$")
    }
}
