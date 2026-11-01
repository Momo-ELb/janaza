package be.mazipro.janaza.retention

import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.TEST_NOW
import be.mazipro.janaza.announcement.rules.Deadlines
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.logging.LogLevel
import org.springframework.boot.logging.LoggingSystem
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Duration
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A night of incident: the root logger goes to TRACE (LOGGING_LEVEL_ROOT=TRACE). Neither a deceased name nor a report
 * comment reaches a log line during a pass that succeeds, nor during one where the database refuses a row with a message
 * that quotes the comment (M2-20 spec, sections 4 and 10; ADR 0003, point 1; N16).
 */
@ExtendWith(OutputCaptureExtension::class)
class RetentionLogsTests
    @Autowired
    constructor(
        private val jdbc: JdbcTemplate,
        private val loggingSystem: LoggingSystem,
        private val pass: RetentionPass,
    ) : PostgisIntegrationTest() {
        private val rows = RetentionRows(jdbc)
        private val rootLevel: LogLevel? = loggingSystem.getLoggerConfiguration(LoggingSystem.ROOT_LOGGER_NAME)?.configuredLevel

        @BeforeEach
        fun clean() = rows.clean()

        @AfterEach
        fun restore() {
            loggingSystem.setLogLevel(LoggingSystem.ROOT_LOGGER_NAME, rootLevel)
            rows.clean()
        }

        @Test
        fun `N16 at root TRACE, neither a name nor a comment reaches a log, on a pass that succeeds or fails`(output: CapturedOutput) {
            val prayerDate = LocalDate.of(2027, 3, 27)
            val named = rows.announcement(prayerDate, name = DECEASED_NAME)
            rows.announcementReport(named)
            val blocked = rows.announcement(prayerDate, name = DECEASED_NAME)
            rows.announcementReport(blocked)
            rows.directoryReport(TEST_NOW.minus(Duration.ofDays(91)))

            val from = output.out.length
            val (succeeded, failed) =
                rows.refusingPurgeOf(listOf(blocked)) {
                    loggingSystem.setLogLevel(LoggingSystem.ROOT_LOGGER_NAME, LogLevel.TRACE)
                    try {
                        val root = loggingSystem.getLoggerConfiguration(LoggingSystem.ROOT_LOGGER_NAME)?.effectiveLevel
                        assertEquals(LogLevel.TRACE, root, "the root level did not change")
                        pass.runPass(Deadlines.nameExpiresAt(prayerDate)) to pass.runPass(Deadlines.expiresAt(prayerDate))
                    } finally {
                        loggingSystem.setLogLevel(LoggingSystem.ROOT_LOGGER_NAME, rootLevel)
                    }
                }
            val logs = output.out.substring(from)

            assertEquals(2, succeeded.counts.getValue(RetentionCounter.NAMES_ENDED))
            assertEquals(3, succeeded.counts.getValue(RetentionCounter.REPORT_COMMENTS_PURGED))
            assertEquals(1, failed.counts.getValue(RetentionCounter.EXPIRED))
            assertEquals(1, failed.skipped)
            // The test means something only if lines below INFO were written meanwhile (the transactions of each batch).
            assertTrue(logs.lines().any { " TRACE " in it || " DEBUG " in it }, "no line below INFO: the root level did not change")
            assertTrue(logs.lines().any { "retention.step expiry skipped row $blocked" in it })
            val leaks = logs.lines().filter { line -> listOf("Fictif", COMMENT_MARKER, "Rétention").any { it in line } }
            assertEquals(emptyList(), leaks)
        }
    }
