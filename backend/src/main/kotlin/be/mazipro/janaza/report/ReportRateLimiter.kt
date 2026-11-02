package be.mazipro.janaza.report

import be.mazipro.janaza.api.TokenBucket
import be.mazipro.janaza.api.TooManyRequestsException
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.time.Instant
import kotlin.math.ceil

/**
 * The global buckets of the report route (S4; M2-18 and M2-19 spec, section 10.3), classified by
 * [ReportGlobalLimitFilter]: a flood of reports on directory entries no longer blocks the urgent request of a family.
 */
enum class ReportBucket {
    /**
     * A valid NAME_WITHOUT_CONSENT on a published, live announcement whose name is still shown (R2; privacy review of
     * M2-23, M1): each request that gets through masks a name, the safe state, after which the next ones on that
     * announcement fall into the other buckets. A script cannot use it to keep a family from masking a name.
     */
    MASKING,

    /**
     * Any other body whose announcementShortId names a published, live announcement (P9), at most [ReportRateLimiter.TARGET_LIMIT]
     * times per [ReportRateLimiter.TARGET_PERIOD] for one short id, then [OTHER] (M1).
     */
    ANNOUNCEMENT,

    /** Everything else: a directory entry, an unknown or invented short id, an unreadable, too large or other body. */
    OTHER,
}

/**
 * App-side safety net for the anonymous report endpoint (M2-14 spec, section 4), ported from StageKamp. Nothing about the
 * sender is kept (no IP address): one bucket per [ReportBucket], and one per reported entry. The limit per IP address is
 * the reverse proxy's (ADR 0005, point 1; M2-37).
 * - Global: [GLOBAL_LIMIT] requests per minute in each bucket, counted by [ReportGlobalLimitFilter] on every request of
 *   the endpoint, even an unreadable, too large or invalid one. Real traffic is a few reports a day; a flood stops here
 *   before it fills the moderation queue. One short id counts at most [TARGET_LIMIT] times per hour in the announcement
 *   bucket, then in the other one.
 * - Per target: [TARGET_LIMIT] reports per hour on the same entry, counted on valid requests only, but a
 *   NAME_WITHOUT_CONSENT that masks a name (ReportService).
 *
 * Every 429 carries the teamContact extension, the address of the team (S4). The buckets live in memory, per instance: a
 * restart resets them, which is fine for a safety net.
 */
@Component
class ReportRateLimiter(
    private val clock: Clock,
    private val teamContact: TeamContact,
) {
    private var global = buckets()
    private val perTarget = HashMap<String, TokenBucket>()
    private val perShortId = HashMap<String, TokenBucket>()

    /**
     * Takes a token from the global [bucket], for every request received ([ReportGlobalLimitFilter]). A request on the
     * live announcement [announcementShortId] counts in [ReportBucket.ANNOUNCEMENT] at most [TARGET_LIMIT] times per
     * [TARGET_PERIOD] for that short id, then in [ReportBucket.OTHER]: one shared link no longer empties the bucket of the
     * other families (privacy review of M2-23, M1). Give a short id that names a live announcement only, so that the map
     * stays bounded.
     */
    @Synchronized
    fun acquireGlobal(
        bucket: ReportBucket,
        announcementShortId: String? = null,
    ) {
        val now = clock.instant()
        val overItsShare =
            bucket == ReportBucket.ANNOUNCEMENT && announcementShortId != null && take(perShortId, announcementShortId, now) != null
        val counted = if (overItsShare) ReportBucket.OTHER else bucket
        global.getValue(counted).tryTake(now)?.let { throw tooMany(it, "Too many reports received, retry later") }
    }

    /**
     * Takes a token from the bucket of [target] (`organization:<id>`, `cemetery:<key>`, `announcement:<id>`). Call it for
     * existing entries only, so that the map stays bounded.
     */
    @Synchronized
    fun acquireForTarget(target: String) {
        take(perTarget, target, clock.instant())?.let { throw tooMany(it, "Too many reports on this entry, retry later") }
    }

    /** Empties the per-target and per-short-id buckets and refills the global ones. For tests, whose clock does not move. */
    @Synchronized
    internal fun reset() {
        global = buckets()
        perTarget.clear()
        perShortId.clear()
    }

    /** Takes a token from the bucket of [key] in [buckets], created full if need be; returns how long to wait, or null. */
    private fun take(
        buckets: MutableMap<String, TokenBucket>,
        key: String,
        now: Instant,
    ): Duration? {
        if (buckets.size >= MAX_TRACKED_TARGETS) buckets.values.removeIf { it.isFull(now) }
        return buckets.getOrPut(key) { TokenBucket(TARGET_LIMIT, TARGET_PERIOD, now) }.tryTake(now)
    }

    private fun buckets(): Map<ReportBucket, TokenBucket> =
        ReportBucket.entries.associateWith { TokenBucket(GLOBAL_LIMIT, GLOBAL_PERIOD, clock.instant()) }

    private fun tooMany(
        wait: Duration,
        message: String,
    ) = TooManyRequestsException(
        retryAfterSeconds = maxOf(1, ceil(wait.toMillis() / MILLIS_PER_SECOND).toLong()),
        message = message,
        properties = mapOf(TEAM_CONTACT to mapOf("email" to teamContact.email)),
    )

    companion object {
        const val GLOBAL_LIMIT = 60
        val GLOBAL_PERIOD: Duration = Duration.ofMinutes(1)
        const val TARGET_LIMIT = 20
        val TARGET_PERIOD: Duration = Duration.ofHours(1)

        /** The extension of a 429 that gives the address of the team (S4). */
        const val TEAM_CONTACT = "teamContact"

        /** Above this many entries in memory, the buckets that have refilled are forgotten. */
        private const val MAX_TRACKED_TARGETS = 10_000
        private const val MILLIS_PER_SECOND = 1000.0
    }
}
