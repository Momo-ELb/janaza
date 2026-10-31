package be.mazipro.janaza.content.export

import java.time.LocalDate
import java.time.ZonedDateTime

/** What a review page shows beside its checklist (sprint 3 spec, part D.3). */
class ReviewContext(
    /** The path of the file in content/: `checklists/bxl-inhumation.yaml`. */
    val path: String,
    /** The SHA-256 of the file's bytes, in hexadecimal: the version the partner reviews. */
    val sha256: String,
    /** When the page was generated, in Brussels. */
    val generatedAt: ZonedDateTime,
    /** The commit of the content, when given. */
    val commit: String?,
    /** The official French name of each directory entry, by key, for the calls and the rules to verify. */
    val directoryNames: Map<String, String>,
) {
    /** The date of the 180-day warning (N10). */
    val today: LocalDate get() = generatedAt.toLocalDate()
}
