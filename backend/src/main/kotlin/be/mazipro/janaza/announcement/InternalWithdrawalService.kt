package be.mazipro.janaza.announcement

import be.mazipro.janaza.announcement.lifecycle.AnnouncementRepository
import be.mazipro.janaza.announcement.lifecycle.AnnouncementTransitions
import be.mazipro.janaza.announcement.lifecycle.WithdrawalToken
import be.mazipro.janaza.announcement.rules.AnnouncementViews
import be.mazipro.janaza.announcement.view.WithdrawalPreview
import be.mazipro.janaza.api.ApiExceptionHandler
import be.mazipro.janaza.api.NotFoundException
import be.mazipro.janaza.audit.AuditActor
import be.mazipro.janaza.notification.InternalNotificationKind
import be.mazipro.janaza.notification.InternalNotifications
import be.mazipro.janaza.notification.NotificationAudience
import io.swagger.v3.oas.annotations.media.Schema
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import java.time.Clock

/**
 * Body of the internal withdrawal routes (M2-19 spec, section 7): the token of the withdrawal link, in the body, never in
 * a URL of the API, so that no trace of a URL keeps it. Read as any JSON value: whatever it holds, a token that is not a
 * known one gets the same 404. [toString] never shows it (privacy review of the sprint 3 specs, P2).
 */
@Schema(description = "The token of the family's withdrawal link, read in the path of the page /retrait/{token}")
data class WithdrawalTokenRequest(
    @Schema(
        description = "The 22 base64url characters of the token",
        implementation = String::class,
        pattern = "^[A-Za-z0-9_-]{22}$",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val token: JsonNode? = null,
) {
    override fun toString(): String = "WithdrawalTokenRequest(token=<redacted>)"
}

/**
 * The family's withdrawal link (C6, N9; ADR 0005, point 3; M2-19 spec, section 7), read by the public pages (Astro) on
 * the internal routes: the preview, which changes nothing, and the withdrawal. A malformed or unknown token, or one of an
 * announcement withdrawn, expired or not published, gets the same 404 as an unknown route. Neither the token nor its hash
 * is ever logged.
 */
@Service
class InternalWithdrawalService(
    private val announcements: AnnouncementRepository,
    private val transitions: AnnouncementTransitions,
    private val notifications: InternalNotifications,
    private val clock: Clock,
) {
    /** What the page shows before the relative confirms: no name, no gender, no id. Nothing is written, nor audited. */
    @Transactional(readOnly = true)
    fun preview(request: WithdrawalTokenRequest): WithdrawalPreview {
        val record = hashOf(request)?.let { announcements.liveByWithdrawalToken(it, clock.instant()) } ?: throw notFound()
        return AnnouncementViews.withdrawalPreview(record)
    }

    /**
     * Withdraws the announcement of the token, purged at once with the token itself (a second call answers 404), audited
     * RELATIVE_LINK without any id; the team and the publishing organization are told (section 8.3).
     */
    @Transactional
    fun withdraw(request: WithdrawalTokenRequest) {
        val now = clock.instant()
        val id = hashOf(request)?.let { announcements.lockLiveByWithdrawalToken(it, now) } ?: throw notFound()
        val record = transitions.withdraw(id, WithdrawnBy.RELATIVE, AuditActor.RelativeLink)
        notifications.record(
            InternalNotificationKind.ANNOUNCEMENT_WITHDRAWN,
            id,
            null,
            listOf(NotificationAudience.Team, NotificationAudience.Organization(record.organization.id)),
            now,
        )
    }

    /** The hash of a well-formed token, or null. */
    private fun hashOf(request: WithdrawalTokenRequest): String? =
        request.token
            ?.takeIf { it.isString }
            ?.asString()
            ?.takeIf(TOKEN::matches)
            ?.let(WithdrawalToken::hash)

    /** The 404 of an unknown route: nothing tells a malformed token from an unknown, withdrawn or expired one. */
    private fun notFound() = NotFoundException(ApiExceptionHandler.UNKNOWN_ROUTE_DETAIL)

    private companion object {
        val TOKEN = Regex("^[A-Za-z0-9_-]{22}$")
    }
}
