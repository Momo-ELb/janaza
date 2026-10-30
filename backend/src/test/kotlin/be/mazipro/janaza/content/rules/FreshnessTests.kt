package be.mazipro.janaza.content.rules

import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** S5 of M2-12, used by validateContent (M2-11): the thresholds are exclusive, "more than" 90 and 180 days. */
class FreshnessTests {
    private val today = LocalDate.of(2026, 11, 2)

    @Test
    fun `S5 N10 a rule verified 180 days ago is not stale, 181 days ago it is`() {
        assertFalse(isStale(today.minusDays(180), today))
        assertTrue(isStale(today.minusDays(181), today))
        assertFalse(isStale(today, today))
    }

    @Test
    fun `S5 E2 an entry verified 90 days ago is not due, 91 days ago it is`() {
        assertFalse(needsReverification(today.minusDays(90), today))
        assertTrue(needsReverification(today.minusDays(91), today))
        assertFalse(needsReverification(today, today))
    }

    @ParameterizedTest(name = "{0} is {1} in Brussels")
    @CsvSource(
        // Late in the evening in UTC, already the next day in Brussels (summer time, UTC+2).
        "2027-04-26T22:30:00Z, 2027-04-27",
        // The night of the change to winter time (31 October 2027 at 03:00 local time).
        "2027-10-30T23:30:00Z, 2027-10-31",
        "2027-10-31T22:59:00Z, 2027-10-31",
        "2027-10-31T23:00:00Z, 2027-11-01",
        // Winter time, UTC+1.
        "2026-11-01T22:59:00Z, 2026-11-01",
        "2026-11-01T23:30:00Z, 2026-11-02",
    )
    fun `S5 today is the date in Brussels of the injected clock`(
        instant: String,
        expected: String,
    ) {
        assertEquals(LocalDate.parse(expected), brusselsToday(Clock.fixed(Instant.parse(instant), ZoneOffset.UTC)))
    }
}
