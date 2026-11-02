package be.mazipro.janaza.publisher

import be.mazipro.janaza.MutableClock
import be.mazipro.janaza.TEST_NOW
import be.mazipro.janaza.api.TooManyRequestsException
import org.junit.jupiter.api.Test
import java.time.Duration
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** The rate limits of the invitation codes (M2-15 spec, section 2.1): 5 per account in 15 minutes, 30 per minute in total. */
class InvitationRateLimiterTest {
    private val clock = MutableClock(TEST_NOW)
    private val limiter = InvitationRateLimiter(clock)

    @Test
    fun `D2 lets an account try 5 codes in 15 minutes, then one every 3 minutes`() {
        val uid = UUID.randomUUID()
        repeat(InvitationRateLimiter.ACCOUNT_LIMIT) { limiter.acquire(uid) }

        assertEquals(180, assertFailsWith<TooManyRequestsException> { limiter.acquire(uid) }.retryAfterSeconds)
        clock.now = TEST_NOW.plus(Duration.ofMinutes(3))
        limiter.acquire(uid)
        assertFailsWith<TooManyRequestsException> { limiter.acquire(uid) }
    }

    @Test
    fun `D2 lets 30 attempts in total per minute, whatever the accounts, then asks to wait`() {
        repeat(InvitationRateLimiter.GLOBAL_LIMIT) { limiter.acquire(UUID.randomUUID()) }

        val refused = assertFailsWith<TooManyRequestsException> { limiter.acquire(UUID.randomUUID()) }
        assertEquals(2, refused.retryAfterSeconds)
        assertEquals("Too many invitation codes tried, retry later", refused.message)
        clock.now = TEST_NOW.plusSeconds(2)
        limiter.acquire(UUID.randomUUID())
    }

    @Test
    fun `D2 an account past its limit no longer drains the global bucket`() {
        val uid = UUID.randomUUID()
        repeat(InvitationRateLimiter.ACCOUNT_LIMIT) { limiter.acquire(uid) }
        repeat(InvitationRateLimiter.GLOBAL_LIMIT) { assertFailsWith<TooManyRequestsException> { limiter.acquire(uid) } }

        repeat(InvitationRateLimiter.GLOBAL_LIMIT - InvitationRateLimiter.ACCOUNT_LIMIT) { limiter.acquire(UUID.randomUUID()) }
    }

    @Test
    fun `D2 a new account gets its bucket only once the global bucket lets it through, so the table grows at its rate`() {
        repeat(InvitationRateLimiter.GLOBAL_LIMIT) { limiter.acquire(UUID.randomUUID()) }

        // An attack with as many accounts as it likes: every attempt refused, no bucket created.
        repeat(1_000) { assertFailsWith<TooManyRequestsException> { limiter.acquire(UUID.randomUUID()) } }

        assertEquals(InvitationRateLimiter.GLOBAL_LIMIT, limiter.trackedAccounts())
        clock.now = TEST_NOW.plusSeconds(2)
        limiter.acquire(UUID.randomUUID())
        assertEquals(InvitationRateLimiter.GLOBAL_LIMIT + 1, limiter.trackedAccounts())
    }

    @Test
    fun `D2 keeps the table of the accounts bounded, forgetting the buckets that have refilled, after 10 001 accounts`() {
        // One new account every 2 seconds, the rate of the global bucket: each one gets its bucket.
        repeat(InvitationRateLimiter.MAX_TRACKED_ACCOUNTS) { attempt ->
            clock.now = TEST_NOW.plusSeconds(2L * attempt)
            limiter.acquire(UUID.randomUUID())
        }
        assertEquals(InvitationRateLimiter.MAX_TRACKED_ACCOUNTS, limiter.trackedAccounts())

        // One token back every 3 minutes: every bucket is full again.
        clock.now = clock.now.plus(Duration.ofMinutes(3))
        limiter.acquire(UUID.randomUUID())

        assertEquals(1, limiter.trackedAccounts())
    }
}
