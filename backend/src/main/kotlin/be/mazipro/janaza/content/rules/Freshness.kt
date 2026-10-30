package be.mazipro.janaza.content.rules

import be.mazipro.janaza.BRUSSELS
import java.time.Clock
import java.time.LocalDate

// Freshness of a sourced rule or entry (N10, E2; ADR 0006, point 8; rule S5 of M2-12): the only definition of the two
// thresholds in the backend. validateContent warns with them, the API (M2-12, M2-13) computes `stale` with them and the
// admin dashboard (M2-36) lists the entries to re-verify.

/** Beyond this many days since its verification, a rule is shown to families with a warning (N10). */
const val STALE_AFTER_DAYS = 180L

/** Beyond this many days, an entry is due for its internal re-verification (E2). */
const val REVERIFY_AFTER_DAYS = 90L

/** Today in Brussels, the date every date rule uses (CLAUDE.md, Europe/Brussels). */
fun brusselsToday(clock: Clock): LocalDate = clock.instant().atZone(BRUSSELS).toLocalDate()

/** More than [STALE_AFTER_DAYS] days old on [today]: 180 days is not stale yet, 181 is. */
fun isStale(
    verifiedAt: LocalDate,
    today: LocalDate,
): Boolean = today > verifiedAt.plusDays(STALE_AFTER_DAYS)

/** More than [REVERIFY_AFTER_DAYS] days old on [today]: 90 days is fine, 91 is due. */
fun needsReverification(
    verifiedAt: LocalDate,
    today: LocalDate,
): Boolean = today > verifiedAt.plusDays(REVERIFY_AFTER_DAYS)
