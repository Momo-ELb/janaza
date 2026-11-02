package be.mazipro.janaza.retention

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import org.junit.jupiter.api.Test
import org.postgresql.util.PSQLException
import org.postgresql.util.PSQLState
import org.postgresql.util.ServerErrorMessage
import org.slf4j.LoggerFactory
import org.springframework.dao.DataIntegrityViolationException
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The pass and its logs, without a database (M2-20 spec, sections 2 and 4): the order of the steps, a failed step, numbers only. */
class RetentionPassTest {
    @Test
    fun `runs the steps by order, sums their counters, and a failed step does not stop the next ones`() {
        val ran = mutableListOf<String>()
        val first = mapOf(RetentionCounter.REPORT_COMMENTS_PURGED to 1, RetentionCounter.NAMES_ENDED to 3)
        val steps =
            listOf(
                Step("late", 60, ran) { StepResult(mapOf(RetentionCounter.AUDIT_DELETED to 2), 1) },
                Step("failing", 20, ran) { throw IllegalStateException("$COMMENT_MARKER quoted by a bug") },
                Step("first", 10, ran) { StepResult(first, 0) },
                Step("second", 40, ran) { StepResult(mapOf(RetentionCounter.REPORT_COMMENTS_PURGED to 2), 2) },
            )

        val (result, events) = logged { RetentionPass(steps).runPass(NOW) }

        assertEquals(listOf("first", "failing", "second", "late"), ran)
        assertEquals(
            RetentionCounter.entries.associateWith { 0 } +
                mapOf(RetentionCounter.NAMES_ENDED to 3, RetentionCounter.REPORT_COMMENTS_PURGED to 3, RetentionCounter.AUDIT_DELETED to 2),
            result.counts,
        )
        assertEquals(3, result.skipped)
        assertEquals(1, result.failedSteps)
        val failed = events.single { it.level == Level.ERROR }
        assertTrue(
            failed.formattedMessage.startsWith("retention.step failing failed: java.lang.IllegalStateException, at be.mazipro.janaza."),
            failed.formattedMessage,
        )
        assertNull(failed.throwableProxy, "the message of the exception could quote a row")
        val pass = events.single { it.level == Level.INFO }.formattedMessage
        assertTrue(
            pass.startsWith(
                "retention.pass namesEnded=3 expired=0 privateLogDeleted=0 reportCommentsPurged=3 reportsDeleted=0 publishersPurged=0 " +
                    "publishersDeleted=0 auditDeleted=2 notificationsDeleted=0 skipped=3 failedSteps=1 durationMs=",
            ),
            pass,
        )
        events.forEach { assertFalse(COMMENT_MARKER in it.formattedMessage, it.formattedMessage) }
    }

    @Test
    fun `a pass without any step logs zeros`() {
        val (result, events) = logged { RetentionPass(emptyList()).runPass(NOW) }

        assertEquals(PassResult(RetentionCounter.entries.associateWith { 0 }, 0, 0), result)
        assertTrue(events.single().formattedMessage.startsWith("retention.pass namesEnded=0 "))
    }

    @Test
    fun `M2-20 diagnoses a database error by its types, SQLState, constraint, table and our first frame, never its message`() {
        val server =
            ServerErrorMessage(
                listOf(
                    "SERROR",
                    "C23514",
                    "Mnew row violates check constraint \"announcement_purged_row\": $COMMENT_MARKER",
                    "DFailing row contains ($COMMENT_MARKER).",
                    "spublic",
                    "tannouncement",
                    "nannouncement_purged_row",
                ).joinToString("\u0000", postfix = "\u0000"),
            )
        val failure = DataIntegrityViolationException("PreparedStatementCallback; $COMMENT_MARKER", PSQLException(server))

        val described = diagnosis(failure)

        assertTrue(
            described.startsWith(
                "${DataIntegrityViolationException::class.java.name} caused by ${PSQLException::class.java.name}, SQLState 23514, " +
                    "constraint announcement_purged_row",
            ),
            described,
        )
        assertTrue(described.endsWith(", table announcement"), described)
        assertFalse(COMMENT_MARKER in described, described)
    }

    @Test
    fun `M2-20 diagnoses an error without a server message, or outside the database, without a table`() {
        val noServer = diagnosis(PSQLException("$COMMENT_MARKER: connection lost", PSQLState.CONNECTION_FAILURE))
        val outside = diagnosis(IllegalStateException(COMMENT_MARKER))

        assertTrue(noServer.startsWith("${PSQLException::class.java.name}, SQLState 08006, at be.mazipro.janaza."), noServer)
        assertTrue(outside.startsWith("${IllegalStateException::class.java.name}, at be.mazipro.janaza."), outside)
        listOf(noServer, outside).forEach {
            assertFalse(", table " in it, it)
            assertFalse(COMMENT_MARKER in it, it)
        }
    }

    /** A step that records its name in [ran], then answers [result]. */
    private class Step(
        override val name: String,
        override val order: Int,
        private val ran: MutableList<String>,
        private val result: () -> StepResult,
    ) : RetentionStep {
        override fun run(now: Instant): StepResult {
            ran += name
            return result()
        }
    }

    private fun <T> logged(work: () -> T): Pair<T, List<ILoggingEvent>> {
        val events = ListAppender<ILoggingEvent>().apply { start() }
        val logger = LoggerFactory.getLogger(RetentionPass::class.java) as Logger
        logger.addAppender(events)
        try {
            return work() to events.list.toList()
        } finally {
            logger.detachAppender(events)
        }
    }

    private companion object {
        val NOW: Instant = Instant.parse("2027-04-02T22:00:00Z")
    }
}
