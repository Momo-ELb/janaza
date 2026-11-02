package be.mazipro.janaza.report

import be.mazipro.janaza.MutableClock
import be.mazipro.janaza.api.TooManyRequestsException
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** The safety net of the anonymous reports (M2-14 spec, section 4; S4), ported from StageKamp. */
class ReportRateLimiterTest {
    private val clock = MutableClock(Instant.parse("2026-11-02T08:00:00Z"))
    private val limiter = ReportRateLimiter(clock, TeamContact.check("equipe@janaza.invalid"))

    @Test
    fun `accepts 60 reports a minute in each bucket, then asks to retry after a second`() {
        repeat(60) { limiter.acquireGlobal(ReportBucket.OTHER) }

        val error = assertFailsWith<TooManyRequestsException> { limiter.acquireGlobal(ReportBucket.OTHER) }
        assertEquals(1, error.retryAfterSeconds)

        clock.now = clock.now.plusSeconds(1)
        limiter.acquireGlobal(ReportBucket.OTHER)
    }

    @Test
    fun `S4 a flood in one bucket does not limit the other`() {
        repeat(60) { limiter.acquireGlobal(ReportBucket.OTHER) }
        assertFailsWith<TooManyRequestsException> { limiter.acquireGlobal(ReportBucket.OTHER) }

        repeat(60) { limiter.acquireGlobal(ReportBucket.ANNOUNCEMENT) }
        assertFailsWith<TooManyRequestsException> { limiter.acquireGlobal(ReportBucket.ANNOUNCEMENT) }
    }

    @Test
    fun `S4 M1 a flood in the masking bucket limits neither of the others, nor they it`() {
        repeat(60) { limiter.acquireGlobal(ReportBucket.ANNOUNCEMENT, "ShortId%03d".format(it)) }
        repeat(60) { limiter.acquireGlobal(ReportBucket.OTHER) }

        repeat(60) { limiter.acquireGlobal(ReportBucket.MASKING) }
        assertFailsWith<TooManyRequestsException> { limiter.acquireGlobal(ReportBucket.MASKING) }
    }

    @Test
    fun `M1 P9 one short id counts 20 times an hour in the announcement bucket, then in the other one`() {
        repeat(20) { limiter.acquireGlobal(ReportBucket.ANNOUNCEMENT, SHORT_ID) }
        repeat(60) { limiter.acquireGlobal(ReportBucket.OTHER) }

        assertFailsWith<TooManyRequestsException> { limiter.acquireGlobal(ReportBucket.ANNOUNCEMENT, SHORT_ID) }
        // The announcement bucket still has 40 tokens for the other short ids.
        repeat(40) { limiter.acquireGlobal(ReportBucket.ANNOUNCEMENT, "ShortId%03d".format(it)) }
        assertFailsWith<TooManyRequestsException> { limiter.acquireGlobal(ReportBucket.ANNOUNCEMENT, "ShortId999") }

        // A token back for the short id every 3 minutes; the global buckets are full again by then.
        clock.now = clock.now.plus(Duration.ofMinutes(3))
        repeat(60) { limiter.acquireGlobal(ReportBucket.OTHER) }
        limiter.acquireGlobal(ReportBucket.ANNOUNCEMENT, SHORT_ID)
    }

    @Test
    fun `S4 every 429 gives the address of the team`() {
        repeat(60) { limiter.acquireGlobal(ReportBucket.ANNOUNCEMENT) }
        repeat(60) { limiter.acquireGlobal(ReportBucket.MASKING) }
        repeat(20) { limiter.acquireForTarget("announcement:0192f0c4-7d1e-7c3a-9b2e-5a1f3c4d5e6f") }

        listOf(
            assertFailsWith<TooManyRequestsException> { limiter.acquireGlobal(ReportBucket.ANNOUNCEMENT) },
            assertFailsWith<TooManyRequestsException> { limiter.acquireGlobal(ReportBucket.MASKING) },
            assertFailsWith<TooManyRequestsException> { limiter.acquireForTarget("announcement:0192f0c4-7d1e-7c3a-9b2e-5a1f3c4d5e6f") },
        ).forEach { assertEquals(mapOf("teamContact" to mapOf("email" to "equipe@janaza.invalid")), it.properties) }
    }

    @Test
    fun `accepts 20 reports an hour on the same entry, then asks to retry after 3 minutes`() {
        repeat(20) { limiter.acquireForTarget("cemetery:cimetiere-fictif-test") }

        val error = assertFailsWith<TooManyRequestsException> { limiter.acquireForTarget("cemetery:cimetiere-fictif-test") }
        assertEquals(180, error.retryAfterSeconds)

        clock.now = clock.now.plus(Duration.ofMinutes(3))
        limiter.acquireForTarget("cemetery:cimetiere-fictif-test")
    }

    @Test
    fun `limits each entry on its own`() {
        repeat(20) { limiter.acquireForTarget("organization:0192f0c4-7d1e-7c3a-9b2e-5a1f3c4d5e6f") }

        limiter.acquireForTarget("cemetery:cimetiere-fictif-test")
        assertFailsWith<TooManyRequestsException> { limiter.acquireForTarget("organization:0192f0c4-7d1e-7c3a-9b2e-5a1f3c4d5e6f") }
    }

    private companion object {
        const val SHORT_ID = "ShortIdOne"
    }
}
