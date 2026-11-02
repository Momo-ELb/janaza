package be.mazipro.janaza.publisher

import be.mazipro.janaza.api.TokenBucket
import be.mazipro.janaza.api.TooManyRequestsException
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID
import kotlin.math.ceil

/**
 * Limits the attempts to redeem an invitation code (M2-15 spec, section 2.1): [ACCOUNT_LIMIT] per account and per
 * [ACCOUNT_PERIOD], and [GLOBAL_LIMIT] per minute in total. With 60 bits of code, these leave an exhaustive search no
 * chance. Every attempt counts, a malformed code included. The buckets live in memory, per instance: a restart resets them.
 *
 * An account is counted by its id, which stays in memory only and is never logged. A bucket is created only for an
 * attempt that the global bucket let through, and above [MAX_TRACKED_ACCOUNTS] accounts the buckets that have refilled are
 * forgotten, as in ReportRateLimiter.
 */
@Component
class InvitationRateLimiter(
    private val clock: Clock,
) {
    private var global = TokenBucket(GLOBAL_LIMIT, GLOBAL_PERIOD, clock.instant())
    private val perAccount = HashMap<UUID, TokenBucket>()

    /**
     * Takes a token for an attempt of [accountId]. An account with a bucket takes from its own first: past its limit, it no
     * longer drains the global one. An account without a bucket takes the global token first and gets its bucket only then:
     * the table grows no faster than [GLOBAL_LIMIT] accounts per [GLOBAL_PERIOD], whatever the number of accounts tried
     * (tech-lead review of M2-23).
     */
    @Synchronized
    fun acquire(accountId: UUID) {
        val now = clock.instant()
        val wait =
            when (val own = perAccount[accountId]) {
                null -> global.tryTake(now).also { if (it == null) track(accountId, now) }
                else -> own.tryTake(now) ?: global.tryTake(now)
            }
        wait?.let { throw tooMany(it) }
    }

    /** Gives [accountId] its bucket, with the token of its first attempt taken: a new bucket is full, so it never fails. */
    private fun track(
        accountId: UUID,
        now: Instant,
    ) {
        if (perAccount.size >= MAX_TRACKED_ACCOUNTS) perAccount.values.removeIf { it.isFull(now) }
        perAccount[accountId] = TokenBucket(ACCOUNT_LIMIT, ACCOUNT_PERIOD, now).also { it.tryTake(now) }
    }

    /** How many accounts have a bucket in memory. For tests. */
    @Synchronized
    internal fun trackedAccounts(): Int = perAccount.size

    /** Empties the buckets of the accounts and refills the global one. For tests, whose clock does not move. */
    @Synchronized
    internal fun reset() {
        global = TokenBucket(GLOBAL_LIMIT, GLOBAL_PERIOD, clock.instant())
        perAccount.clear()
    }

    private fun tooMany(wait: Duration) =
        TooManyRequestsException(
            retryAfterSeconds = maxOf(1, ceil(wait.toMillis() / MILLIS_PER_SECOND).toLong()),
            message = "Too many invitation codes tried, retry later",
        )

    companion object {
        const val ACCOUNT_LIMIT = 5
        val ACCOUNT_PERIOD: Duration = Duration.ofMinutes(15)
        const val GLOBAL_LIMIT = 30
        val GLOBAL_PERIOD: Duration = Duration.ofMinutes(1)

        /** Above this many accounts in memory, the buckets that have refilled are forgotten. */
        const val MAX_TRACKED_ACCOUNTS = 10_000
        private const val MILLIS_PER_SECOND = 1000.0
    }
}
