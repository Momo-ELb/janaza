package be.mazipro.janaza.announcement.rules

/**
 * The consent box of the name (ADR 0003, point 4; R18): the API knows its version only, recorded on the announcement. The
 * text and its translations are written in L-01 and by human reviewers; a new text gets a new version, before the first
 * real announcement (privacy review of the sprint 3 specs, P13). "2026-10-28" is the provisional version.
 */
object ConsentText {
    const val CURRENT_VERSION = "2026-10-28"
}
