package be.mazipro.janaza.api

import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TokenBucketTest {
    private val start = Instant.parse("2026-11-02T08:00:00Z")

    @Test
    fun `allows a burst up to its capacity, then tells how long to wait for the next token`() {
        val bucket = TokenBucket(3, Duration.ofMinutes(1), start)

        repeat(3) { assertNull(bucket.tryTake(start)) }
        assertEquals(Duration.ofSeconds(20), bucket.tryTake(start))
    }

    @Test
    fun `refills continuously, never above its capacity`() {
        val bucket = TokenBucket(3, Duration.ofMinutes(1), start)
        repeat(3) { bucket.tryTake(start) }

        assertNull(bucket.tryTake(start.plusSeconds(20)))
        assertEquals(Duration.ofSeconds(20), bucket.tryTake(start.plusSeconds(20)))

        val anHourLater = start.plus(Duration.ofHours(1))
        assertTrue(bucket.isFull(anHourLater))
        repeat(3) { assertNull(bucket.tryTake(anHourLater)) }
        assertNotNull(bucket.tryTake(anHourLater))
    }

    @Test
    fun `does not refill when the clock goes back`() {
        val bucket = TokenBucket(1, Duration.ofMinutes(1), start)
        bucket.tryTake(start)
        val anHourEarlier = start.minus(Duration.ofHours(1))

        assertEquals(Duration.ofMinutes(1), bucket.tryTake(anHourEarlier))
        assertFalse(bucket.isFull(anHourEarlier.plusSeconds(59)))
    }

    @Test
    fun `refills one period after the clock went back, without waiting for the clock to catch up`() {
        val bucket = TokenBucket(3, Duration.ofMinutes(1), start)
        val anHourLater = start.plus(Duration.ofHours(1))
        repeat(3) { assertNull(bucket.tryTake(anHourLater)) }

        // Back to the start, as the e2e resets its driven clock: still empty.
        assertEquals(Duration.ofSeconds(20), bucket.tryTake(start))

        val aPeriodLater = start.plus(Duration.ofMinutes(1))
        assertTrue(bucket.isFull(aPeriodLater))
        repeat(3) { assertNull(bucket.tryTake(aPeriodLater)) }
    }
}
