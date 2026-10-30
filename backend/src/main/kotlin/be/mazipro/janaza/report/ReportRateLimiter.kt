package be.mazipro.janaza.report

import be.mazipro.janaza.api.TokenBucket
import be.mazipro.janaza.api.TooManyRequestsException
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import kotlin.math.ceil

/**
 * App-side safety net for the anonymous report endpoint (M2-14 spec, section 4), ported from StageKamp. Nothing about the
 * sender is kept (no IP address): one bucket for all reports, and one per reported entry. The limit per IP address is
 * the reverse proxy's (ADR 0005, point 1; M2-37).
 * - Global: [GLOBAL_LIMIT] requests per minute, counted by [ReportGlobalLimitFilter] on every request of the endpoint,
 *   even an unreadable, too large or invalid one. Real traffic is a few reports a day; a flood stops here before it fills
 *   the moderation queue.
 * - Per target: [TARGET_LIMIT] reports per hour on the same entry, counted on valid requests only.
 *
 * The buckets live in memory, per instance: a restart resets them, which is fine for a safety net.
 */
@Component
class ReportRateLimiter(
    private val clock: Clock,
) {
    private var global = TokenBucket(GLOBAL_LIMIT, GLOBAL_PERIOD, clock.instant())
    private val perTarget = HashMap<String, TokenBucket>()

    /** Takes a token from the global bucket, for every request received ([ReportGlobalLimitFilter]). */
    @Synchronized
    fun acquireGlobal() {
        global.tryTake(clock.instant())?.let { throw tooMany(it, "Too many reports received, retry later") }
    }

    /**
     * Takes a token from the bucket of [target] (`organization:<id>`, `cemetery:<key>`, later the announcement). Call it
     * for existing entries only, so that the map stays bounded.
     */
    @Synchronized
    fun acquireForTarget(target: String) {
        val now = clock.instant()
        if (perTarget.size >= MAX_TRACKED_TARGETS) perTarget.values.removeIf { it.isFull(now) }
        perTarget
            .getOrPut(target) { TokenBucket(TARGET_LIMIT, TARGET_PERIOD, now) }
            .tryTake(now)
            ?.let { throw tooMany(it, "Too many reports on this entry, retry later") }
    }

    /** Empties the per-target buckets and refills the global one. For tests, whose clock does not move. */
    @Synchronized
    internal fun reset() {
        global = TokenBucket(GLOBAL_LIMIT, GLOBAL_PERIOD, clock.instant())
        perTarget.clear()
    }

    private fun tooMany(
        wait: Duration,
        message: String,
    ) = TooManyRequestsException(retryAfterSeconds = maxOf(1, ceil(wait.toMillis() / MILLIS_PER_SECOND).toLong()), message = message)

    companion object {
        const val GLOBAL_LIMIT = 60
        val GLOBAL_PERIOD: Duration = Duration.ofMinutes(1)
        const val TARGET_LIMIT = 20
        val TARGET_PERIOD: Duration = Duration.ofHours(1)

        /** Above this many entries in memory, the buckets that have refilled are forgotten. */
        private const val MAX_TRACKED_TARGETS = 10_000
        private const val MILLIS_PER_SECOND = 1000.0
    }
}
