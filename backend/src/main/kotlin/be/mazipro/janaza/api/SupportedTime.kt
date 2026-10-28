package be.mazipro.janaza.api

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * Dates and instants accepted from clients: years 1970 to 9999. ISO-8601 allows years such as +300000,
 * which PostgreSQL cannot store or compare (timestamptz ends in 294276): they are refused as invalid parameters.
 */
object SupportedTime {
    const val FIRST_YEAR = 1970
    const val LAST_YEAR = 9999

    /** For error messages. */
    const val RANGE = "years $FIRST_YEAR to $LAST_YEAR"

    private val FIRST_INSTANT: Instant = LocalDate.of(FIRST_YEAR, 1, 1).atStartOfDay().toInstant(ZoneOffset.UTC)
    private val END_INSTANT: Instant = LocalDate.of(LAST_YEAR + 1, 1, 1).atStartOfDay().toInstant(ZoneOffset.UTC)

    fun contains(instant: Instant): Boolean = !instant.isBefore(FIRST_INSTANT) && instant.isBefore(END_INSTANT)

    fun contains(date: LocalDate): Boolean = date.year in FIRST_YEAR..LAST_YEAR
}
