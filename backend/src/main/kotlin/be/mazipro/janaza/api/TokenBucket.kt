package be.mazipro.janaza.api

import java.time.Duration
import java.time.Instant
import kotlin.math.ceil
import kotlin.math.min

/**
 * Token bucket: allows bursts of up to [capacity] requests and refills continuously at [capacity] tokens per [period].
 * Not thread-safe: callers synchronize.
 */
class TokenBucket(
    private val capacity: Int,
    private val period: Duration,
    now: Instant,
) {
    private var tokens = capacity.toDouble()
    private var updatedAt = now

    init {
        require(capacity > 0 && !period.isNegative && !period.isZero) { "capacity and period must be positive" }
    }

    /** Takes a token and returns null, or returns how long to wait until a token is available. */
    fun tryTake(now: Instant): Duration? {
        refill(now)
        if (tokens >= 1) {
            tokens -= 1
            return null
        }
        return Duration.ofNanos(ceil((1 - tokens) * nanosPerToken()).toLong())
    }

    /** True when the bucket has refilled completely, so forgetting it changes nothing. */
    fun isFull(now: Instant): Boolean {
        refill(now)
        return tokens >= capacity
    }

    private fun refill(now: Instant) {
        // A clock that goes back (an NTP step, the e2e resetting its driven clock) does not refill, but the bucket counts
        // from that earlier time on: kept in the future, it would not refill until the clock caught up (tech-lead review of
        // M2-23). A step back of d gives at most d worth of tokens once, never above the capacity.
        if (now.isBefore(updatedAt)) {
            updatedAt = now
            return
        }
        tokens = min(capacity.toDouble(), tokens + Duration.between(updatedAt, now).toNanos() / nanosPerToken())
        updatedAt = now
    }

    private fun nanosPerToken(): Double = period.toNanos().toDouble() / capacity
}
