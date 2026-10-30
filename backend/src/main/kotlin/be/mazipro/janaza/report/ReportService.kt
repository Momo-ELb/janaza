package be.mazipro.janaza.report

import be.mazipro.janaza.api.InvalidParameterException
import be.mazipro.janaza.api.ParameterError
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration

@Service
class ReportService(
    private val repository: ReportRepository,
    private val rateLimiter: ReportRateLimiter,
    private val clock: Clock,
) {
    /**
     * Records an anonymous report on a directory entry (B6). Every format and reference error is reported together, and
     * none quotes a value received (ADR 0003, point 1). Every request has already counted against the global limit
     * ([ReportGlobalLimitFilter]); only valid reports count against their entry's limit.
     */
    @Transactional
    fun create(request: ReportRequest): Report {
        val wellFormed = request.cemeteryKey?.let { KEY.matches(it) && it.length <= MAX_KEY_LENGTH } ?: true
        val single = request.targetCount() == 1
        val target = if (single && wellFormed) target(request) else null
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
        val createdAt = clock.instant()
        return repository.insert(target, type, request.normalizedComment(), createdAt, createdAt.plus(DIRECTORY_RETENTION))
    }

    /** The active entry the request names, or null when it does not exist (or is an announcement, before M2-16). */
    private fun target(request: ReportRequest): ReportTarget? {
        val organizationId = request.organizationId
        val cemeteryKey = request.cemeteryKey
        return when {
            organizationId != null -> ReportTarget.Organization(organizationId).takeIf { repository.isActiveOrganization(organizationId) }
            cemeteryKey != null -> ReportTarget.Cemetery(cemeteryKey).takeIf { repository.isActiveCemetery(cemeteryKey) }
            else -> null
        }
    }

    /**
     * The error of a target named alone that is unknown or withdrawn. Until M2-16, an announcement is always unknown, whatever
     * its short id: the same answer as for an unknown, expired, withdrawn or unpublished one (ADR 0003, amendment of
     * 2026-10-29).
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
    }
}
