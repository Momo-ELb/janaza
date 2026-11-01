package be.mazipro.janaza.announcement

import be.mazipro.janaza.Deployment
import be.mazipro.janaza.account.AccountRepository
import be.mazipro.janaza.announcement.lifecycle.AnnouncementRepository
import be.mazipro.janaza.announcement.lifecycle.AnnouncementTransitions
import be.mazipro.janaza.announcement.rules.AnnouncementValidation
import be.mazipro.janaza.announcement.rules.AnnouncementViews
import be.mazipro.janaza.announcement.rules.Deadlines
import be.mazipro.janaza.announcement.rules.FormMode
import be.mazipro.janaza.announcement.rules.PublicationRules
import be.mazipro.janaza.announcement.rules.PublisherReference
import be.mazipro.janaza.announcement.rules.References
import be.mazipro.janaza.announcement.rules.Validation
import be.mazipro.janaza.announcement.view.PublishedAnnouncement
import be.mazipro.janaza.announcement.view.TestAnnouncement
import be.mazipro.janaza.api.ForbiddenException
import be.mazipro.janaza.api.InvalidParameterException
import be.mazipro.janaza.api.PublisherNotConfirmedException
import be.mazipro.janaza.api.uuidOrNull
import be.mazipro.janaza.audit.AuditAction
import be.mazipro.janaza.audit.AuditActor
import be.mazipro.janaza.audit.AuditLog
import be.mazipro.janaza.audit.AuditTarget
import be.mazipro.janaza.audit.PublisherField
import be.mazipro.janaza.publisher.AccountPublisher
import be.mazipro.janaza.publisher.PublisherRepository
import be.mazipro.janaza.security.FirebaseUid
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.util.UUID

/**
 * The announcements of the publisher portal (C1, C2, E1; M2-17 spec, sections 5 and 6). The routes are open to the accounts
 * with an active publisher row only, checked in the database before the controller runs (SecurityConfiguration); the
 * request names the organization it publishes for, which must be one of them.
 */
@Service
class PublisherAnnouncementService(
    private val accounts: AccountRepository,
    private val publishers: PublisherRepository,
    private val announcements: AnnouncementRepository,
    private val transitions: AnnouncementTransitions,
    private val audit: AuditLog,
    private val deployment: Deployment,
    private val clock: Clock,
) {
    /**
     * Publishes a real announcement, anonymous unless the consent box is ticked and a name given (C1, C2), for a publisher
     * confirmed by the team after its test announcement (E1). Nothing is broadcast yet (ADR 0004, point 1). The answer
     * holds the family's withdrawal link, shown once.
     */
    @Transactional
    fun publish(
        uid: FirebaseUid,
        request: AnnouncementRequest,
    ): PublishedAnnouncement {
        val now = clock.instant()
        val accountId = account(uid, now)
        val publisher = publisherOf(accountId, request.organizationId.uuidOrNull(), now)
        // A publisher without the team's confirmation makes the test announcement first, whatever its body holds.
        if (publisher != null && publisher.trustedAt == null) throw PublisherNotConfirmedException()
        val publication = transitions.publish(accountId, draft(request, publisher, FormMode.PUBLICATION, now))
        val record = checkNotNull(announcements.find(publication.id)) { "the announcement just published" }
        return AnnouncementViews.published(
            record,
            now,
            deployment.announcementUrl(publication.shortId),
            deployment.withdrawalUrl(publication.withdrawalToken.token),
        )
    }

    /**
     * The test announcement made with the team during the verification (E1; ADR 0003, point 5): the same checks as a real
     * one, a fictitious name only, in every environment. It writes no announcement and publishes no event: it only sets
     * publisher.test_announcement_at, audited, and returns the preview of the page and of the notification. The name is
     * neither stored nor logged.
     */
    @Transactional
    fun test(
        uid: FirebaseUid,
        request: AnnouncementRequest,
    ): TestAnnouncement {
        val now = clock.instant()
        val accountId = account(uid, now)
        val draft = draft(request, publisherOf(accountId, request.organizationId.uuidOrNull(), now), FormMode.TEST, now)
        val publisher = publishers.lock(draft.publisherId) ?: throw ForbiddenException()
        if (PublicationRules.testRefusal(publisher, accountId, now) != null) throw ForbiddenException()
        publishers.recordTestAnnouncement(publisher.id, now)
        audit.record(
            AuditActor.Publisher(publisher.id),
            AuditAction.PUBLISHER_TEST_ANNOUNCEMENT,
            AuditTarget.publisher(publisher.id),
            setOf(PublisherField.TEST_ANNOUNCEMENT_AT),
            now,
        )
        return AnnouncementViews.testPreview(draft, now)
    }

    /** The request checked with its references, or the 400 of every error at once. */
    private fun draft(
        request: AnnouncementRequest,
        publisher: AccountPublisher?,
        mode: FormMode,
        now: Instant,
    ): AnnouncementDraft {
        val references =
            References(
                publisher = publisher?.let { PublisherReference(it.id, it.organization.id) },
                mosque = request.mosqueId.uuidOrNull()?.let(announcements::activeMosque),
                cemetery = AnnouncementValidation.cemeteryKey(request)?.let(announcements::existingCemetery),
            )
        return when (val validation = AnnouncementValidation.validate(request, Deadlines.today(now), mode, references)) {
            is Validation.Valid -> validation.draft
            is Validation.Invalid -> throw InvalidParameterException(validation.errors)
        }
    }

    /** The active publisher row of [accountId] for [organizationId], if any. */
    private fun publisherOf(
        accountId: UUID,
        organizationId: UUID?,
        now: Instant,
    ): AccountPublisher? = organizationId?.let { id -> publishers.activeOf(accountId, now).firstOrNull { it.organization.id == id } }

    /** The account of the request: the role was checked before the controller, so an account exists unless just deleted. */
    private fun account(
        uid: FirebaseUid,
        now: Instant,
    ): UUID = accounts.lock(uid, now) ?: throw ForbiddenException()
}
