package be.mazipro.janaza.retention

import java.time.Instant

/**
 * A step of the hourly pass (M2-20 spec, sections 1 and 2): every bean of this type runs once per pass, by increasing
 * [order]. The broadcast adds one (M2-32, order 25: between the expiry and the private log; spec section 6).
 */
interface RetentionStep {
    /** Its name in the logs: a word, never a value. */
    val name: String

    /** Its place in the pass. */
    val order: Int

    /** Processes what is due at [now]. A failure is logged by the pass and does not stop the next steps. */
    fun run(now: Instant): StepResult
}

/** What a step did: its [counts], and the rows [skipped] after the row-by-row retry of a failed batch. */
data class StepResult(
    val counts: Map<RetentionCounter, Int>,
    val skipped: Int,
)

/** The counters of the line `retention.pass` (M2-20 spec, section 4), in its order: numbers only. */
enum class RetentionCounter(
    val label: String,
) {
    NAMES_ENDED("namesEnded"),
    EXPIRED("expired"),
    PRIVATE_LOG_DELETED("privateLogDeleted"),
    REPORT_COMMENTS_PURGED("reportCommentsPurged"),
    REPORTS_DELETED("reportsDeleted"),
    PUBLISHERS_PURGED("publishersPurged"),
    PUBLISHERS_DELETED("publishersDeleted"),
    AUDIT_DELETED("auditDeleted"),
    NOTIFICATIONS_DELETED("notificationsDeleted"),
}
