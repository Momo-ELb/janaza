package be.mazipro.janaza.publisher

import be.mazipro.janaza.api.TokenBucket
import be.mazipro.janaza.api.TooManyRequestsException
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.util.UUID
import kotlin.math.ceil

/**
 * Limits the attempts to redeem an invitation code (M2-15 spec, section 2.1): [ACCOUNT_LIMIT] per account and per
 * [ACCOUNT_PERIOD], and [GLOBAL_LIMIT] per minute in total. With 60 bits of code, these leave an exhaustive search no
 * chance. Every attempt counts, a malformed code included. The buckets live in memory, per instance: a restart resets them.
 *
 * An account is counted by its id, which stays in memory only and is never logged. Above [MAX_TRACKED_ACCOUNTS] accounts,
 * the buckets that have refilled are forgotten, as in ReportRateLimiter.
 */
@Component
class InvitationRateLimiter(
    private val clock: Clock,
) {
    private var global = TokenBucket(GLOBAL_LIMIT, GLOBAL_PERIOD, clock.instant())
    private val perAccount = HashMap<UUID, TokenBucket>()

    /**
     * Takes a token for an attempt of [accountId], from its own bucket first: an account past its limit no longer drains
     * the global one.
     */
    @Synchronized
    fun acquire(accountId: UUID) {
        val now = clock.instant()
        if (perAccount.size >= MAX_TRACKED_ACCOUNTS) perAccount.values.removeIf { it.isFull(now) }
        perAccount.getOrPut(accountId) { TokenBucket(ACCOUNT_LIMIT, ACCOUNT_PERIOD, now) }.tryTake(now)?.let { throw tooMany(it) }
        global.tryTake(now)?.let { throw tooMany(it) }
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
