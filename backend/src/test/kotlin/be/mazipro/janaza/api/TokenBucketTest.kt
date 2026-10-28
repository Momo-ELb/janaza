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

        assertNotNull(bucket.tryTake(start.minus(Duration.ofHours(1))))
        assertFalse(bucket.isFull(start))
    }
}
