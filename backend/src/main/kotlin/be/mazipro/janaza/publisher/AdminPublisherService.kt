package be.mazipro.janaza.publisher

import be.mazipro.janaza.BRUSSELS
import be.mazipro.janaza.account.AccountRepository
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
import be.mazipro.janaza.audit.PublisherField
import be.mazipro.janaza.security.FirebaseUid
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.util.UUID

/**
 * The publishers as the team manages them (D2, E1, N7; M2-15 spec, section 5.3). The routes are open to the accounts with
 * `is_admin` only, checked in the database before the controller runs (SecurityConfiguration). Every change is audited,
 * the admin as the actor, in the transaction of the change.
 */
@Service
class AdminPublisherService(
    private val accounts: AccountRepository,
    private val publishers: PublisherRepository,
    private val audit: AuditLog,
    private val clock: Clock,
) {
    /** Creates a publisher after the manual verification (D2), with an invitation code shown once. */
    @Transactional
    fun create(
        uid: FirebaseUid,
        request: CreatePublisherRequest,
    ): PublisherCreated {
        val now = clock.instant()
        val admin = admin(uid, now)
        val organizationId = request.organization()
        val organization = organizationId?.let { publishers.publishingOrganization(it) }
        val errors =
            request.formatErrors() + listOfNotNull(UNKNOWN_ORGANIZATION.takeIf { organizationId != null && organization == null })
        if (errors.isNotEmpty()) throw InvalidParameterException(errors)
        val code = InvitationCode.issue()
        val invitationExpiresAt = now.plus(InvitationCode.VALIDITY)
        // Without error, every field is there.
        val id =
            publishers.insert(
                NewPublisher(
                    organization = checkNotNull(organization),
                    referenceName = checkNotNull(request.name()),
                    referencePhone = checkNotNull(request.phone()),
                    verificationMethod = checkNotNull(request.method()),
                    verificationKind = checkNotNull(request.kind()),
                    verificationNumber = checkNotNull(request.number()),
                    verifiedBy = admin,
                    invitationCodeHash = code.hash,
                    invitationExpiresAt = invitationExpiresAt,
                    expiresAt = verificationEnd(now),
                    createdAt = now,
                ),
            )
        audit.record(AuditActor.Account(admin), AuditAction.PUBLISHER_CREATED, AuditTarget.publisher(id), CREATED_FIELDS, now)
        return PublisherCreated(view(id, now), code.display, invitationExpiresAt)
    }

    @Transactional
    fun list(
        uid: FirebaseUid,
        organizationId: UUID?,
        limit: Int,
        cursor: String?,
    ): AdminPublisherPage {
        val now = clock.instant()
        admin(uid, now)
        if (limit !in 1..MAX_LIMIT) throw InvalidParameterException("limit", "must be between 1 and $MAX_LIMIT")
        val after =
            cursor?.let {
                val (createdAt, id) = OpaqueCursor.decode(it, 2)
                OpaqueCursor.parse { Instant.parse(createdAt) to UUID.fromString(id) }
            }
        val rows = publishers.page(organizationId, after?.first, after?.second, limit + 1)
        val page = rows.take(limit)
        val next = if (rows.size > limit) page.last().let { OpaqueCursor.encode(it.createdAt, it.id) } else null
        return AdminPublisherPage(page.map { it.adminView(now) }, CursorPagination(next, next != null))
    }

    @Transactional
    fun get(
        uid: FirebaseUid,
        id: UUID,
    ): AdminPublisherView {
        val now = clock.instant()
        admin(uid, now)
        return view(id, now)
    }

    /**
     * A new invitation code for a row never linked to an account (M2-15 spec, section 2.1): the previous code no longer
     * works. Refused once the row is linked, even if its account was deleted since (the team then creates a new publisher:
     * a row is linked once), and once it is revoked, past its verification or purged.
     */
    @Transactional
    fun renewInvitation(
        uid: FirebaseUid,
        id: UUID,
    ): InvitationCodeView {
        val now = clock.instant()
        val admin = admin(uid, now)
        val row = publishers.lock(id) ?: throw notFound()
        val conflict =
            when {
                row.revokedAt != null -> "the publisher is revoked"

                row.purgedAt != null -> "the publisher is purged"

                !now.isBefore(row.expiresAt) -> "the verification of the publisher has expired"

                row.accountId != null -> "the publisher is already linked to an account"

                // Linked, then its account deleted: the code was cleared when it was used.
                row.invitationExpiresAt == null -> "the publisher was linked to an account that no longer exists"

                else -> null
            }
        conflict?.let { throw ConflictException(it) }
        val code = InvitationCode.issue()
        val expiresAt = now.plus(InvitationCode.VALIDITY)
        publishers.renewInvitation(id, code.hash, expiresAt)
        audit.record(
            AuditActor.Account(admin),
            AuditAction.PUBLISHER_INVITATION_RENEWED,
            AuditTarget.publisher(id),
            INVITATION_FIELDS,
            now,
        )
        return InvitationCodeView(code.display, expiresAt)
    }

    /**
     * Confirms an active publisher after its test announcement (E1), made by the account that redeemed the code: after
     * the latest PUBLISHER_LINKED of the row in audit_log (privacy review of the sprint 3 specs, decision 5.2, point 3).
     * Idempotent: a confirmed publisher stays as it is.
     */
    @Transactional
    fun trust(
        uid: FirebaseUid,
        id: UUID,
    ): AdminPublisherView {
        val now = clock.instant()
        val admin = admin(uid, now)
        val row = publishers.lock(id) ?: throw notFound()
        val conflict =
            when {
                !row.isActive(now) -> "the publisher is not active"
                row.trustedAt != null -> null
                !testedByLinkedAccount(row) -> "the test announcement has not been made by the linked account"
                else -> null
            }
        conflict?.let { throw ConflictException(it) }
        if (row.trustedAt == null) {
            publishers.trust(id, now)
            val fields = setOf(PublisherField.TRUSTED_AT)
            audit.record(AuditActor.Account(admin), AuditAction.PUBLISHER_TRUSTED, AuditTarget.publisher(id), fields, now)
        }
        return view(id, now)
    }

    /**
     * Revokes a publisher and purges its reference person and its invitation code at once (ADR 0003, point 7). Idempotent.
     * Its announcements stay published: the team withdraws them one by one if need be (M2-18).
     */
    @Transactional
    fun revoke(
        uid: FirebaseUid,
        id: UUID,
    ): AdminPublisherView {
        val now = clock.instant()
        val admin = admin(uid, now)
        val row = publishers.lock(id) ?: throw notFound()
        if (row.revokedAt == null) {
            publishers.revoke(id, now)
            val actor = AuditActor.Account(admin)
            audit.record(actor, AuditAction.PUBLISHER_REVOKED, AuditTarget.publisher(id), setOf(PublisherField.REVOKED_AT), now)
            if (row.purgedAt == null) audit.record(actor, AuditAction.PUBLISHER_PURGED, AuditTarget.publisher(id), PURGED_FIELDS, now)
        }
        return view(id, now)
    }

    /** True when the test announcement of [row] came after the latest link of an account to it. */
    private fun testedByLinkedAccount(row: PublisherRecord): Boolean {
        val testedAt = row.testAnnouncementAt
        val linkedAt = audit.lastRecorded(AuditAction.PUBLISHER_LINKED, AuditTarget.publisher(row.id))
        return testedAt != null && linkedAt != null && testedAt.isAfter(linkedAt)
    }

    /**
     * The id of the admin's account, marked active today. The role was checked before the controller; an account deleted
     * in between has no role any more.
     */
    private fun admin(
        uid: FirebaseUid,
        now: Instant,
    ): UUID = accounts.lock(uid, now) ?: throw ForbiddenException()

    private fun view(
        id: UUID,
        now: Instant,
    ): AdminPublisherView = (publishers.find(id) ?: throw notFound()).adminView(now)

    private fun notFound() = NotFoundException("No publisher has this id")

    /** The end of a verification: 12 months later, in Brussels time. */
    private fun verificationEnd(verifiedAt: Instant): Instant = verifiedAt.atZone(BRUSSELS).plusMonths(VERIFICATION_MONTHS).toInstant()

    companion object {
        const val DEFAULT_LIMIT = 50
        const val MAX_LIMIT = 100
        private const val VERIFICATION_MONTHS = 12L

        val UNKNOWN_ORGANIZATION = ParameterError("organizationId", "unknown organization")

        private val CREATED_FIELDS =
            setOf(
                PublisherField.ORGANIZATION_ID,
                PublisherField.ORGANIZATION_TYPE,
                PublisherField.REFERENCE_NAME,
                PublisherField.REFERENCE_PHONE,
                PublisherField.VERIFICATION_METHOD,
                PublisherField.VERIFICATION_KIND,
                PublisherField.VERIFICATION_NUMBER,
                PublisherField.VERIFIED_AT,
                PublisherField.VERIFIED_BY,
                PublisherField.INVITATION_CODE_HASH,
                PublisherField.INVITATION_EXPIRES_AT,
                PublisherField.EXPIRES_AT,
                PublisherField.CREATED_AT,
            )
        private val INVITATION_FIELDS = setOf(PublisherField.INVITATION_CODE_HASH, PublisherField.INVITATION_EXPIRES_AT)
        private val PURGED_FIELDS =
            setOf(
                PublisherField.REFERENCE_NAME,
                PublisherField.REFERENCE_PHONE,
                PublisherField.INVITATION_CODE_HASH,
                PublisherField.INVITATION_EXPIRES_AT,
                PublisherField.PURGED_AT,
            )
    }
}
