package be.mazipro.janaza.announcement.lifecycle

import be.mazipro.janaza.announcement.AnnouncementDraft
import be.mazipro.janaza.announcement.AnnouncementRecord
import be.mazipro.janaza.announcement.AnnouncementStatus
import be.mazipro.janaza.announcement.WithdrawnBy
import be.mazipro.janaza.announcement.rules.AnnouncementCorrections
import be.mazipro.janaza.announcement.rules.AnnouncementPatch
import be.mazipro.janaza.announcement.rules.PatchReferences
import be.mazipro.janaza.announcement.rules.PublicationRules
import be.mazipro.janaza.announcement.rules.PublisherRefusal
import be.mazipro.janaza.api.ConflictException
import be.mazipro.janaza.api.ForbiddenException
import be.mazipro.janaza.api.InvalidParameterException
import be.mazipro.janaza.api.NotFoundException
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

/** The detail of the 404 of an unknown announcement, or of one out of the scope of the publisher (P6). */
const val ANNOUNCEMENT_NOT_FOUND = "No announcement has this id"

/** The detail of the 409 of an announcement withdrawn, expired or past its end (M2-18 spec, section 3). */
const val ANNOUNCEMENT_NOT_PUBLISHED = "the announcement is no longer published"

/** The column the team's review writes (E1; M2-21 spec, section 6). */
private val REVIEWED_FIELDS = setOf(AnnouncementField.REVIEWED_AT)

/** The columns an anonymisation writes (ADR 0003, point 4). */
private val ANONYMISED_FIELDS = setOf(AnnouncementField.DECEASED_DISPLAY, AnnouncementField.CONSENT_NAME)

/** The columns a withdrawal writes: the status, its timestamps and the columns of announcement_purged_row. */
private val WITHDRAWN_FIELDS =
    setOf(
        AnnouncementField.STATUS,
        AnnouncementField.WITHDRAWN_AT,
        AnnouncementField.WITHDRAWN_BY,
        AnnouncementField.PURGED_AT,
        AnnouncementField.DECEASED_DISPLAY,
        AnnouncementField.GENDER,
        AnnouncementField.WITHDRAWAL_TOKEN_HASH,
        AnnouncementField.BURIAL_CEMETERY_KEY,
        AnnouncementField.REPATRIATION_COUNTRY,
        AnnouncementField.CEREMONY_LANGUAGE,
        AnnouncementField.ESTIMATED_TIME,
    )

/** A new announcement: its id, its short id and the secret of its withdrawal link, to show once ([toString] hides it). */
class Publication(
    val id: UUID,
    val shortId: String,
    val withdrawalToken: WithdrawalToken,
) {
    override fun toString(): String = "Publication(id=$id)"
}

/** The announcement after a transition, and whether the transition wrote anything (an idempotent one may not). */
class TransitionResult(
    val record: AnnouncementRecord,
    val changed: Boolean,
)

/**
 * The only service that writes to the announcement table (ADR 0003, point 5: "the transitions go through a single
 * service"; M2-17 spec, section 4). M2-17 publishes; M2-18 and M2-19 add the corrections, the anonymisation and the
 * withdrawals; the hourly job of M2-20 calls the expiry and the purge. Each transition runs in one transaction with its
 * audit row, and publishes its [AnnouncementEvent] in it: nothing listens yet, nothing is broadcast (ADR 0004, point 1).
 */
@Service
@Suppress("TooManyFunctions") // The single writer of the table: one function per transition (ADR 0003, point 5).
class AnnouncementTransitions(
    private val repository: AnnouncementRepository,
    private val publishers: PublisherRepository,
    private val shortIds: ShortIdGenerator,
    private val audit: AuditLog,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    // M2-18 and M2-19: corrections, postponement, anonymisation, withdrawals and the withdrawal link. Each runs in one
    // transaction, on the row locked FOR UPDATE, which must be PUBLISHED and live (404 if unknown, 409 otherwise), with
    // its audit and its event. The internal notifications are written by the callers, in the same transaction (section 8).

    /**
     * Corrects or postpones the announcement [id] (C5; M2-18 spec, section 3): only the columns whose value changes, and
     * corrected_at; a new spelling of the name re-opens the review (reviewed_at NULL). Audit ANNOUNCEMENT_POSTPONED for
     * the date, ANNOUNCEMENT_CORRECTED for the other columns, and one event per kind of change. An empty correction
     * writes nothing. Every error of [patch] at once, without any value.
     */
    @Transactional
    fun correct(
        id: UUID,
        patch: AnnouncementPatch,
        actor: AuditActor,
    ): AnnouncementRecord {
        val now = clock.instant()
        val record = live(id, now)
        val references =
            PatchReferences(
                mosque = patch.mosqueId.value?.let(repository::activeMosque),
                cemetery = patch.cemeteryKey()?.let(repository::existingCemetery),
            )
        val correction = AnnouncementCorrections.check(patch, record, now, references)
        if (correction.errors.isNotEmpty()) throw InvalidParameterException(correction.errors)
        val changes = correction.changes
        if (changes.columns.isEmpty()) return record
        repository.correct(id, changes.columns, now)
        val target = AuditTarget.announcement(id)
        if (changes.postponed) audit.record(actor, AuditAction.ANNOUNCEMENT_POSTPONED, target, setOf(AnnouncementField.PRAYER_DATE), now)
        if (changes.corrected.isNotEmpty()) audit.record(actor, AuditAction.ANNOUNCEMENT_CORRECTED, target, changes.corrected, now)
        listOfNotNull(
            UpdateKind.POSTPONEMENT.takeIf { changes.postponed },
            UpdateKind.CORRECTION.takeIf { changes.correctsDetails },
            UpdateKind.NAME_SPELLING.takeIf { changes.spellsName },
        ).forEach { events.publishEvent(AnnouncementEvent.Updated(id, it)) }
        return repository.get(id)
    }

    /**
     * Makes the announcement [id] anonymous (ADR 0003, point 4; M2-18 spec, section 4): the name and the consent erased,
     * the comments of its reports purged (S1), audited with [actor] (PUBLISHER, ACCOUNT or PUBLIC_REPORT). Already
     * anonymous: nothing is written.
     */
    @Transactional
    fun anonymise(
        id: UUID,
        actor: AuditActor,
    ): TransitionResult {
        val now = clock.instant()
        val record = live(id, now)
        if (record.deceasedDisplay == null) return TransitionResult(record, changed = false)
        repository.anonymise(id)
        purgeReportComments(id, now)
        audit.record(actor, AuditAction.ANNOUNCEMENT_ANONYMISED, AuditTarget.announcement(id), ANONYMISED_FIELDS, now)
        events.publishEvent(AnnouncementEvent.Anonymised(id))
        return TransitionResult(repository.get(id), changed = true)
    }

    /**
     * Withdraws the announcement [id] (C6; ADR 0003, points 5 and 6; M2-18 spec, section 5): purged at once, the comments
     * of its reports too (S1), audited with [actor]. [by] says who: its publisher, the team, or a relative.
     */
    @Transactional
    fun withdraw(
        id: UUID,
        by: WithdrawnBy,
        actor: AuditActor,
    ): AnnouncementRecord {
        val now = clock.instant()
        live(id, now)
        repository.withdraw(id, by, now)
        purgeReportComments(id, now)
        audit.record(actor, AuditAction.ANNOUNCEMENT_WITHDRAWN, AuditTarget.announcement(id), WITHDRAWN_FIELDS, now)
        events.publishEvent(AnnouncementEvent.Withdrawn(id))
        return repository.get(id)
    }

    /**
     * A new withdrawal link for the announcement [id] (C6; ADR 0003, R7; M2-19 spec, section 6): only the hash of the new
     * token is stored, and the previous one no longer works. No event: nothing changes for the readers.
     */
    @Transactional
    fun regenerateWithdrawalLink(
        id: UUID,
        actor: AuditActor,
    ): WithdrawalToken {
        val now = clock.instant()
        live(id, now)
        val token = WithdrawalToken.issue()
        repository.replaceWithdrawalToken(id, token.hash)
        audit.record(
            actor,
            AuditAction.WITHDRAWAL_LINK_REGENERATED,
            AuditTarget.announcement(id),
            setOf(AnnouncementField.WITHDRAWAL_TOKEN_HASH),
            now,
        )
        return token
    }

    /**
     * Erases the comments of the reports on the announcement [announcementId] (S1; M2-18 and M2-19 spec, section 9), in the
     * transaction of the caller: each withdrawal, each anonymisation and the purge of the announcement (M2-20).
     */
    fun purgeReportComments(
        announcementId: UUID,
        now: Instant,
    ): Int = repository.purgeReportComments(announcementId, now)

    // M2-21: the review of the team.

    /**
     * Records the team's review of the announcement [id] after its publication (E1; ADR 0003, point 5; M2-21 spec, section
     * 6): reviewed_at at now, audited ANNOUNCEMENT_REVIEWED by [actor]; 404 if unknown, 409 unless published and live.
     * Already reviewed: nothing is written. No event: nothing changes for the readers. A new spelling of the name re-opens
     * the review ([correct]).
     */
    @Transactional
    fun review(
        id: UUID,
        actor: AuditActor,
    ): TransitionResult {
        val now = clock.instant()
        val record = live(id, now)
        if (record.reviewedAt != null) return TransitionResult(record, changed = false)
        repository.review(id, now)
        audit.record(actor, AuditAction.ANNOUNCEMENT_REVIEWED, AuditTarget.announcement(id), REVIEWED_FIELDS, now)
        return TransitionResult(repository.get(id), changed = true)
    }

    /** The announcement [id], locked: 404 if unknown, 409 unless published and live at [now]. */
    private fun live(
        id: UUID,
        now: Instant,
    ): AnnouncementRecord {
        val record = repository.lock(id) ?: throw NotFoundException(ANNOUNCEMENT_NOT_FOUND)
        val published = record.status == AnnouncementStatus.PUBLISHED && now.isBefore(record.expiresAt)
        if (!published) throw ConflictException(ANNOUNCEMENT_NOT_PUBLISHED)
        return record
    }

    // M2-17.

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
