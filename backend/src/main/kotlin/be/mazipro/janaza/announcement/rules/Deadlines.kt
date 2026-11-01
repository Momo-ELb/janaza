package be.mazipro.janaza.announcement.rules

import be.mazipro.janaza.BRUSSELS
import java.time.Instant
import java.time.LocalDate

/**
 * The dates of an announcement, in Brussels (ADR 0003, points 5 and 6). The database computes the two deadlines itself
 * (generated columns name_expires_at and expires_at); this computes the same instants for the preview of the test mode,
 * which writes nothing (parity test against the generated columns, daylight saving time changes included).
 */
object Deadlines {
    /** A prayer is announced for today or for one of the next [MAX_DAYS_AHEAD] days, in Brussels. */
    const val MAX_DAYS_AHEAD = 10L

    private const val NAME_DAYS = 2L
    private const val ANNOUNCEMENT_DAYS = 7L

    /** The date in Brussels at [now]. */
    fun today(now: Instant): LocalDate = now.atZone(BRUSSELS).toLocalDate()

    /** True when [prayerDate] is today or within the next [MAX_DAYS_AHEAD] days of [today]. */
    fun isWithinWindow(
        prayerDate: LocalDate,
        today: LocalDate,
    ): Boolean = !prayerDate.isBefore(today) && !prayerDate.isAfter(today.plusDays(MAX_DAYS_AHEAD))

    /** End of the name: midnight in Brussels at the end of the day after the prayer. */
    fun nameExpiresAt(prayerDate: LocalDate): Instant = prayerDate.plusDays(NAME_DAYS).atStartOfDay(BRUSSELS).toInstant()

    /** End of the announcement: midnight in Brussels at the start of the 7th day after the prayer (C5). */
    fun expiresAt(prayerDate: LocalDate): Instant = prayerDate.plusDays(ANNOUNCEMENT_DAYS).atStartOfDay(BRUSSELS).toInstant()
}
