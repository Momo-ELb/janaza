package be.mazipro.janaza.announcement.lifecycle

import be.mazipro.janaza.announcement.AnnouncementDraft
import be.mazipro.janaza.announcement.rules.PublicationRules
import be.mazipro.janaza.announcement.rules.PublisherRefusal
import be.mazipro.janaza.api.ForbiddenException
import be.mazipro.janaza.api.PublisherNotConfirmedException
import be.mazipro.janaza.audit.AnnouncementField
import be.mazipro.janaza.audit.AuditAction
import be.mazipro.janaza.audit.AuditActor
import be.mazipro.janaza.audit.AuditLog
import be.mazipro.janaza.audit.AuditTarget
import be.mazipro.janaza.audit.AuditTargetKind
import be.mazipro.janaza.publisher.PublisherRepository
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** A new announcement: its id, its short id and the secret of its withdrawal link, to show once ([toString] hides it). */
class Publication(
    val id: UUID,
    val shortId: String,
    val withdrawalToken: WithdrawalToken,
) {
    override fun toString(): String = "Publication(id=$id)"
}

/**
 * The only service that writes to the announcement table (ADR 0003, point 5: "the transitions go through a single
 * service"; M2-17 spec, section 4). M2-17 publishes; M2-18 and M2-19 add the corrections, the anonymisation and the
 * withdrawals; the hourly job of M2-20 calls the expiry and the purge. Each transition runs in one transaction with its
 * audit row, and publishes its [AnnouncementEvent] in it: nothing listens yet, nothing is broadcast (ADR 0004, point 1).
 */
@Service
class AnnouncementTransitions(
    private val repository: AnnouncementRepository,
    private val publishers: PublisherRepository,
    private val shortIds: ShortIdGenerator,
    private val audit: AuditLog,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    /**
     * Publishes [draft] for the account [accountId] (C1, C2, E1; M2-17 spec, section 5.2): the publisher row is locked
     * (FOR SHARE) and must be active and confirmed now; a new short id is drawn on a collision, [SHORT_ID_ATTEMPTS] times
     * at most; only the hash of the withdrawal token is stored. The audit names the columns written, deceased_display
     * included when there is a name, which records who gave the consent and when (R18), never the name.
     */
    @Transactional
    fun publish(
        accountId: UUID,
        draft: AnnouncementDraft,
    ): Publication {
        val now = clock.instant()
        val publisher = publishers.lockShared(draft.publisherId) ?: throw ForbiddenException()
        requireAllowed(PublicationRules.publicationRefusal(publisher, accountId, now))
        val token = WithdrawalToken.issue()
        val (id, shortId) =
            (1..SHORT_ID_ATTEMPTS).firstNotNullOfOrNull {
                insert(
                    NewAnnouncement(shortIds.next(), publisher.organization, draft, token.hash, now),
                )
            }
                // The message carries no value; the API answers 500 without detail.
                ?: throw IllegalStateException("no free short id after $SHORT_ID_ATTEMPTS attempts")
        audit.record(
            AuditActor.Publisher(publisher.id),
            AuditAction.ANNOUNCEMENT_PUBLISHED,
            AuditTarget.announcement(id),
            written(draft),
            now,
        )
        events.publishEvent(AnnouncementEvent.Published(id))
        return Publication(id, shortId, token)
    }

    /** Refuses a publication that [refusal] forbids: 403, or 403 publisher-not-confirmed (E1). */
    private fun requireAllowed(refusal: PublisherRefusal?) {
        if (refusal == PublisherRefusal.NOT_ACTIVE) throw ForbiddenException()
        if (refusal == PublisherRefusal.NOT_CONFIRMED) throw PublisherNotConfirmedException()
    }

    /** The id and the short id of [announcement] once inserted, or null when its short id is already taken. */
    private fun insert(announcement: NewAnnouncement): Pair<UUID, String>? =
        repository.insert(announcement)?.let { id -> id to announcement.shortId }

    /** The columns a publication writes, those of the optional fields only when they have a value. */
    private fun written(draft: AnnouncementDraft): Set<AnnouncementField> {
        val optional =
            mapOf(
                AnnouncementField.ESTIMATED_TIME to draft.estimatedTime,
                AnnouncementField.BURIAL_CEMETERY_KEY to draft.burial.cemetery,
                AnnouncementField.REPATRIATION_COUNTRY to draft.burial.country,
                AnnouncementField.CEREMONY_LANGUAGE to draft.ceremonyLanguage,
                AnnouncementField.CONSENT_NAME to draft.consentName.takeIf { it },
                AnnouncementField.CONSENT_TEXT_VERSION to draft.consentTextVersion,
                AnnouncementField.DECEASED_DISPLAY to draft.deceasedName,
            )
        return PUBLISHED_FIELDS + optional.filterValues { it != null }.keys
    }

    // ---------------------------------------------------------------------------------------------------------------------
    // The hourly job (M2-20 spec, sections 2 and 3.1 to 3.3): the steps of retention/ find a batch of rows due, locked, and
    // call these in the same transaction, which holds the advisory lock of the job. Each writes only those of the rows still
    // due, with one audit row each, by SYSTEM. No event: the app applies the same deadlines itself (ADR 0004, point 11).

    /**
     * Ends the names of those of [ids] past their name_expires_at at [now] (ADR 0003, points 4 and 6), and purges the
     * comments of their reports (S1). Audited ANNOUNCEMENT_ANONYMISED on deceased_display, never with its value.
     */
    fun endNamesDue(
        now: Instant,
        ids: List<UUID>,
    ): DeadlineOutcome {
        requireBatchTransaction()
        val outcome = repository.endNames(ids, now)
        audit.recordBatch(
            AuditActor.System,
            AuditAction.ANNOUNCEMENT_ANONYMISED,
            AuditTargetKind.Announcement,
            outcome.ids,
            NAME_END_FIELDS,
            now,
        )
        return outcome
    }

    /**
     * Expires and purges those of [ids] past their expires_at at [now] (C5; ADR 0003, point 6; R21), and purges the comments
     * of their reports (S1). A withdrawn row, already purged, is never touched again. Audited ANNOUNCEMENT_EXPIRED.
     */
    fun expireDue(
        now: Instant,
        ids: List<UUID>,
    ): DeadlineOutcome {
        requireBatchTransaction()
        val outcome = repository.expire(ids, now)
        audit.recordBatch(
            AuditActor.System,
            AuditAction.ANNOUNCEMENT_EXPIRED,
            AuditTargetKind.Announcement,
            outcome.ids,
            EXPIRY_FIELDS,
            now,
        )
        return outcome
    }

    /**
     * Deletes those of [ids] that are purged and were prayed on or before [lastPrayerDate], the end of the private log
     * computed by the caller in Brussels (C5; ADR 0003, points 6 and 7: 12 months after the prayer date). Their reports go
     * in cascade. Audited ANNOUNCEMENT_DELETED at [now]; returns the ids deleted.
     */
    fun deletePrivateLogDue(
        now: Instant,
        lastPrayerDate: LocalDate,
        ids: List<UUID>,
    ): List<UUID> {
        requireBatchTransaction()
        val deleted = repository.deletePurged(ids, lastPrayerDate)
        audit.recordBatch(AuditActor.System, AuditAction.ANNOUNCEMENT_DELETED, AuditTargetKind.Announcement, deleted, emptySet(), now)
        return deleted
    }

    /** The job writes a batch and its audit rows together, in the transaction that holds its lock, or not at all. */
    private fun requireBatchTransaction() {
        check(TransactionSynchronizationManager.isActualTransactionActive()) { "the hourly job writes in the transaction of its batch" }
    }

    companion object {
        const val SHORT_ID_ATTEMPTS = 3

        /** The columns every publication writes. */
        private val PUBLISHED_FIELDS =
            setOf(
                AnnouncementField.SHORT_ID,
                AnnouncementField.ORGANIZATION_ID,
                AnnouncementField.ORGANIZATION_TYPE,
                AnnouncementField.PUBLISHER_ID,
                AnnouncementField.MOSQUE_ID,
                AnnouncementField.CREATED_AT,
                AnnouncementField.PRAYER_DATE,
                AnnouncementField.PRAYER,
                AnnouncementField.BURIAL_KIND,
                AnnouncementField.GENDER,
                AnnouncementField.STATUS,
                AnnouncementField.PUBLISHED_AT,
                AnnouncementField.WITHDRAWAL_TOKEN_HASH,
            )
    }
}

/** What the end of a name writes (M2-20 spec, section 3.1). */
private val NAME_END_FIELDS = setOf(AnnouncementField.DECEASED_DISPLAY)

/** What the expiry writes: the status, the columns of announcement_purged_row and purged_at (M2-20 spec, section 3.2). */
private val EXPIRY_FIELDS =
    setOf(
        AnnouncementField.STATUS,
        AnnouncementField.DECEASED_DISPLAY,
        AnnouncementField.GENDER,
        AnnouncementField.WITHDRAWAL_TOKEN_HASH,
        AnnouncementField.BURIAL_CEMETERY_KEY,
        AnnouncementField.REPATRIATION_COUNTRY,
        AnnouncementField.CEREMONY_LANGUAGE,
        AnnouncementField.ESTIMATED_TIME,
        AnnouncementField.PURGED_AT,
    )
