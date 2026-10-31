package be.mazipro.janaza.account

import be.mazipro.janaza.api.ConflictException
import be.mazipro.janaza.api.InvalidParameterException
import be.mazipro.janaza.api.ParameterError
import be.mazipro.janaza.audit.AuditAction
import be.mazipro.janaza.audit.AuditActor
import be.mazipro.janaza.audit.AuditLog
import be.mazipro.janaza.audit.AuditTarget
import be.mazipro.janaza.audit.PublisherField
import be.mazipro.janaza.publisher.InvitationCode
import be.mazipro.janaza.publisher.InvitationRateLimiter
import be.mazipro.janaza.publisher.PublisherRepository
import be.mazipro.janaza.security.FirebaseUid
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionOperations
import java.time.Clock
import java.time.Instant
import java.util.UUID

/**
 * The account of the signed-in user (ADR 0003, point 2), ported from StageKamp (ADR 0001). Every operation works on the
 * account of a Firebase UID, which comes from the verified token only: no operation takes an account id. The account is
 * created on the first authenticated request.
 */
@Service
class AccountService(
    private val accounts: AccountRepository,
    private val publishers: PublisherRepository,
    private val rateLimiter: InvitationRateLimiter,
    private val audit: AuditLog,
    private val transactions: TransactionOperations,
    private val clock: Clock,
) {
    @Transactional
    fun get(uid: FirebaseUid): Account {
        val now = clock.instant()
        return load(accounts.lockOrCreate(uid, now), now)
    }

    /**
     * Links the account to the publisher row of an invitation code (M2-15 spec, section 5.2), and erases the code, which
     * is used once. Every attempt counts against the rate limits, and every code that cannot be used gets the same answer,
     * whatever the reason: missing, malformed, unknown, expired, already used, or of a revoked or expired publisher.
     *
     * The account is created first, in a transaction of its own: a refused code does not roll it back (it is created on
     * the first authenticated request, whatever that request), and its id, which keys the rate limit of the account,
     * stays the same from one attempt to the next.
     */
    fun redeemInvitation(
        uid: FirebaseUid,
        request: InvitationRequest,
    ): Account {
        rateLimiter.acquire(checkNotNull(transactions.execute { accounts.lockOrCreate(uid, clock.instant()) }))
        return checkNotNull(transactions.execute { redeem(uid, request) })
    }

    private fun redeem(
        uid: FirebaseUid,
        request: InvitationRequest,
    ): Account {
        val now = clock.instant()
        // Locked again: the attempts of one account run one after the other.
        val accountId = accounts.lockOrCreate(uid, now)
        val publisher = request.typedCode()?.let(InvitationCode::normalize)?.let { publishers.lockRedeemable(InvitationCode.hash(it), now) }
        val errors = request.propertyErrors() + listOfNotNull(INVALID_CODE.takeIf { publisher == null })
        if (errors.isNotEmpty() || publisher == null) throw InvalidParameterException(errors)
        if (publishers.isLinked(publisher.organizationId, accountId)) {
            throw ConflictException("this account already publishes for this organization")
        }
        publishers.link(publisher.id, accountId)
        audit.record(
            AuditActor.Account(accountId),
            AuditAction.PUBLISHER_LINKED,
            AuditTarget.publisher(publisher.id),
            setOf(PublisherField.ACCOUNT_ID),
            now,
        )
        return load(accountId, now)
    }

    private fun load(
        id: UUID,
        now: Instant,
    ): Account {
        val account = accounts.find(id)
        return Account(
            id = account.id,
            language = account.language,
            isAdmin = account.isAdmin,
            publishers = publishers.activeOf(id, now),
            createdAt = account.createdAt,
            lastActiveOn = account.lastActiveOn,
        )
    }

    companion object {
        /** The answer to every code that cannot be used: it never says why. */
        val INVALID_CODE = ParameterError("code", "invalid or expired invitation code")
    }
}
