package be.mazipro.janaza.api

import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Dates and instants that PostgreSQL can store and compare: years 1970 to 9999. */
class SupportedTimeTest {
    @Test
    fun `accepts instants from 1970 to the end of 9999`() {
        assertTrue(SupportedTime.contains(Instant.parse("1970-01-01T00:00:00Z")))
        assertTrue(SupportedTime.contains(Instant.parse("2026-11-02T08:00:00Z")))
        assertTrue(SupportedTime.contains(Instant.parse("9999-12-31T23:59:59.999999999Z")))
        assertFalse(SupportedTime.contains(Instant.parse("1969-12-31T23:59:59Z")))
        assertFalse(SupportedTime.contains(Instant.parse("+10000-01-01T00:00:00Z")))
        assertFalse(SupportedTime.contains(Instant.parse("+300000-01-01T00:00:00Z")))
    }

    @Test
    fun `accepts dates from 1970 to 9999`() {
        assertTrue(SupportedTime.contains(LocalDate.of(1970, 1, 1)))
        assertTrue(SupportedTime.contains(LocalDate.of(9999, 12, 31)))
        assertFalse(SupportedTime.contains(LocalDate.of(1969, 12, 31)))
        assertFalse(SupportedTime.contains(LocalDate.of(10000, 1, 1)))
    }

    @Test
    fun `names the range for error messages`() {
        assertEquals("years 1970 to 9999", SupportedTime.RANGE)
    }
}
