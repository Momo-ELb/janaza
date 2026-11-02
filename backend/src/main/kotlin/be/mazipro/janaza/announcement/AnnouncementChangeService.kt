package be.mazipro.janaza.announcement

import be.mazipro.janaza.Deployment
import be.mazipro.janaza.account.AccountRepository
import be.mazipro.janaza.announcement.lifecycle.ANNOUNCEMENT_NOT_FOUND
import be.mazipro.janaza.announcement.lifecycle.AnnouncementRepository
import be.mazipro.janaza.announcement.lifecycle.AnnouncementTransitions
import be.mazipro.janaza.announcement.rules.AnnouncementPatch
import be.mazipro.janaza.announcement.rules.AnnouncementViews
import be.mazipro.janaza.announcement.rules.PublicationRules
import be.mazipro.janaza.announcement.view.WithdrawalLink
import be.mazipro.janaza.api.ForbiddenException
import be.mazipro.janaza.api.NotFoundException
import be.mazipro.janaza.audit.AuditActor
import be.mazipro.janaza.notification.InternalNotificationKind
import be.mazipro.janaza.notification.InternalNotifications
import be.mazipro.janaza.notification.NotificationAudience
import be.mazipro.janaza.publisher.PublisherRepository
import be.mazipro.janaza.security.FirebaseUid
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.util.UUID

/** Who asks for a change of an announcement (M2-18 spec, sections 3 to 6): its publisher, or the team. */
sealed interface Requester {
    val uid: FirebaseUid

    /** An account with an active publisher row of the organization that published the announcement (P6). */
    data class Publisher(
        override val uid: FirebaseUid,
    ) : Requester

    /** An admin: `is_admin` was read in the database before the controller (ADR 0003, point 3). */
    data class Team(
        override val uid: FirebaseUid,
    ) : Requester
}

/**
 * The changes of a published announcement by its publisher or the team (C5, C6, E3, N5; M2-18 and M2-19 spec, sections 3
 * to 6), written by [AnnouncementTransitions] in the transaction of the request, with the internal notifications of
 * section 8.3. A publisher reaches the announcements of the organizations it is an active publisher of, chosen by
 * announcement.organization_id, never by its mosque (privacy review of the sprint 3 specs, P6): any other answers 404.
 */
@Service
class AnnouncementChangeService(
    private val accounts: AccountRepository,
    private val publishers: PublisherRepository,
    private val announcements: AnnouncementRepository,
    private val transitions: AnnouncementTransitions,
    private val notifications: InternalNotifications,
    private val deployment: Deployment,
    private val clock: Clock,
) {
    /**
     * Corrects or postpones the announcement [id] (C5): only what changes is written. The answer is built by [view], a
     * function of [AnnouncementViews]: the publisher's view, or the team's (M2-21).
     */
    @Transactional
    fun <V> correct(
        requester: Requester,
        id: UUID,
        patch: AnnouncementPatch,
        view: (AnnouncementRecord, Instant) -> V,
    ): V {
        val now = clock.instant()
        val record = transitions.correct(id, patch, actor(requester, id, now))
        return view(record, now)
    }

    /** Makes the announcement [id] anonymous; done by the team, its organization is told (section 8.3). */
    @Transactional
    fun <V> anonymise(
        requester: Requester,
        id: UUID,
        view: (AnnouncementRecord, Instant) -> V,
    ): V {
        val now = clock.instant()
        val result = transitions.anonymise(id, actor(requester, id, now))
        if (result.changed && requester is Requester.Team) {
            notifications.record(
                InternalNotificationKind.ANNOUNCEMENT_ANONYMISED,
                id,
                null,
                listOf(NotificationAudience.Organization(result.record.organization.id)),
                now,
            )
        }
        return view(result.record, now)
    }

    /** Withdraws the announcement [id], purged at once; done by the team, its organization is told (section 8.3). */
    @Transactional
    fun <V> withdraw(
        requester: Requester,
        id: UUID,
        view: (AnnouncementRecord, Instant) -> V,
    ): V {
        val now = clock.instant()
        val actor = actor(requester, id, now)
        val record =
            if (requester is Requester.Team) {
                transitions.withdraw(id, WithdrawnBy.TEAM, actor).also {
                    notifications.record(
                        InternalNotificationKind.ANNOUNCEMENT_WITHDRAWN,
                        id,
                        null,
                        listOf(NotificationAudience.Organization(it.organization.id)),
                        now,
                    )
                }
            } else {
                transitions.withdraw(id, WithdrawnBy.PUBLISHER, actor)
            }
        return view(record, now)
    }

    /** A new withdrawal link for the family (C6; R7), shown once: the previous one no longer works. */
    @Transactional
    fun regenerateWithdrawalLink(
        uid: FirebaseUid,
        id: UUID,
    ): WithdrawalLink {
        val now = clock.instant()
        val token = transitions.regenerateWithdrawalLink(id, actor(Requester.Publisher(uid), id, now))
        return WithdrawalLink(deployment.withdrawalUrl(token.token))
    }

    /** The audit actor of [requester] on the announcement [id]: its publisher row of the announcement's organization. */
    private fun actor(
        requester: Requester,
        id: UUID,
        now: Instant,
    ): AuditActor {
        // The role was checked before the controller: an account exists unless just deleted.
        val accountId = accounts.lock(requester.uid, now) ?: throw ForbiddenException()
        if (requester is Requester.Team) return AuditActor.Account(accountId)
        return publisherOf(accountId, id, now)?.let { AuditActor.Publisher(it) } ?: throw NotFoundException(ANNOUNCEMENT_NOT_FOUND)
    }

    /**
     * The active publisher row of [accountId] for the organization that published the announcement [id], share-locked
     * like at the publication (a revocation waits for the change, or the change for the revocation); null if none.
     */
    private fun publisherOf(
        accountId: UUID,
        id: UUID,
        now: Instant,
    ): UUID? {
        val organizationId = announcements.organizationOf(id)
        val row = publishers.activeOf(accountId, now).firstOrNull { it.organization.id == organizationId }
        val publisher = row?.let { publishers.lockShared(it.id) }
        return publisher?.takeIf { PublicationRules.testRefusal(it, accountId, now) == null }?.id
    }
}
