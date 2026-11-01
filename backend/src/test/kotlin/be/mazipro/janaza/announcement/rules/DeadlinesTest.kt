package be.mazipro.janaza.announcement.rules

import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The dates of an announcement in Brussels (C5; ADR 0003, points 5 and 6). The parity with the database: AnnouncementTableTests. */
class DeadlinesTest {
    @Test
    fun `C5 today is the date in Brussels, already the next day at 23 30 UTC in winter and in summer`() {
        assertEquals(LocalDate.of(2026, 12, 1), Deadlines.today(Instant.parse("2026-11-30T23:30:00Z")))
        assertEquals(LocalDate.of(2026, 11, 30), Deadlines.today(Instant.parse("2026-11-30T22:59:59Z")))
        assertEquals(LocalDate.of(2027, 7, 1), Deadlines.today(Instant.parse("2027-06-30T23:30:00Z")))
        assertEquals(LocalDate.of(2027, 7, 1), Deadlines.today(Instant.parse("2027-06-30T22:00:00Z")))
        assertEquals(LocalDate.of(2027, 6, 30), Deadlines.today(Instant.parse("2027-06-30T21:59:59Z")))
    }

    @Test
    fun `C5 a prayer today or within the next 10 days, not the day before nor 11 days later`() {
        val today = LocalDate.of(2026, 11, 2)

        assertTrue(Deadlines.isWithinWindow(today, today))
        assertTrue(Deadlines.isWithinWindow(today.plusDays(10), today))
        assertFalse(Deadlines.isWithinWindow(today.minusDays(1), today))
        assertFalse(Deadlines.isWithinWindow(today.plusDays(11), today))
    }

    @Test
    fun `N5 C5 the name ends at the end of the day after the prayer, the announcement at the start of the 7th day, in Brussels`() {
        val prayer = LocalDate.of(2026, 12, 3)

        assertEquals(Instant.parse("2026-12-04T23:00:00Z"), Deadlines.nameExpiresAt(prayer))
        assertEquals(Instant.parse("2026-12-09T23:00:00Z"), Deadlines.expiresAt(prayer))
        // Summer time on both sides of the change of the 2027-03-28 night.
        assertEquals(Instant.parse("2027-03-27T23:00:00Z"), Deadlines.nameExpiresAt(LocalDate.of(2027, 3, 26)))
        assertEquals(Instant.parse("2027-04-01T22:00:00Z"), Deadlines.expiresAt(LocalDate.of(2027, 3, 26)))
    }
}
