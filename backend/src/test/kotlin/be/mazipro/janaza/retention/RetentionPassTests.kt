package be.mazipro.janaza.retention

import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.announcement.rules.Deadlines
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.jdbc.core.JdbcTemplate
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.sql.DataSource
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The pass as a whole (M2-20 spec, sections 2 and 10; ADR 0003, pre-mortem 3): a row that cannot be purged never blocks the
 * others, two passes at once write each row once, a second pass changes nothing, and another instance holding the lock
 * makes the steps wait for the next pass. Committed rows, removed after each test; fictitious names only.
 */
@ExtendWith(OutputCaptureExtension::class)
class RetentionPassTests
    @Autowired
    constructor(
        private val jdbc: JdbcTemplate,
        private val dataSource: DataSource,
        private val pass: RetentionPass,
        private val batches: RetentionBatches,
    ) : PostgisIntegrationTest() {
        private val rows = RetentionRows(jdbc)

        @BeforeEach
        @AfterEach
        fun clean() = rows.clean()

        @Test
        fun `pre-mortem 3 a row that cannot be purged does not stop the 600 others, and is logged by its id only`(output: CapturedOutput) {
            val ids = rows.announcements(BATCH_SIZE + 101, PRAYER_DATE)
            val blocked = ids[ids.size / 3]

            val result = rows.refusingPurgeOf(listOf(blocked)) { pass.runPass(EXPIRY) }

            assertEquals(BATCH_SIZE + 100, result.counts.getValue(RetentionCounter.EXPIRED))
            assertEquals(1, result.skipped)
            assertEquals(0, result.failedSteps)
            assertEquals(BATCH_SIZE + 100, count("SELECT count(*) FROM announcement WHERE status = 'EXPIRED' AND purged_at IS NOT NULL"))
            assertEquals("PUBLISHED", rows.column("announcement", "status", blocked, String::class.java))
            assertTrue(rows.exists("announcement", blocked), "a row that is not purged is never deleted")
            val skipped = output.out.lines().filter { "retention.step expiry skipped row $blocked: " in it }
            assertEquals(1, skipped.size, output.out)
            assertTrue(" ERROR " in skipped.single(), skipped.single())
            assertTrue("SQLState 23514" in skipped.single() && "table announcement" in skipped.single(), skipped.single())
            assertEquals(1, output.out.lines().count { "retention.step expiry batch failed, its rows retried one by one: " in it })
            assertTrue(output.out.lines().any { "retention.pass namesEnded=0 expired=600 " in it && " skipped=1 failedSteps=0 " in it })
            assertFalse(COMMENT_MARKER in output.toString(), "the message of the database error never reaches a log")

            // The next pass tries the row again, and purges it once the database accepts it.
            assertEquals(1, pass.runPass(EXPIRY).counts.getValue(RetentionCounter.EXPIRED))
        }

        @Test
        fun `two passes at once write each row once, without error`() {
            val ids = rows.announcements(2 * BATCH_SIZE + 200, PRAYER_DATE)
            val start = CountDownLatch(1)
            val executor = Executors.newFixedThreadPool(2)
            try {
                val passes =
                    List(2) {
                        executor.submit<PassResult> {
                            start.await()
                            pass.runPass(EXPIRY)
                        }
                    }
                start.countDown()
                val concurrent = passes.map { it.get(1, TimeUnit.MINUTES) }
                // Whatever another pass held the lock for is left to the next pass.
                val next = pass.runPass(EXPIRY)

                val all = concurrent + next
                assertEquals(ids.size, all.sumOf { it.counts.getValue(RetentionCounter.EXPIRED) })
                all.forEach {
                    assertEquals(0, it.skipped)
                    assertEquals(0, it.failedSteps)
                }
                assertEquals(
                    listOf(ids.size, ids.size),
                    jdbc.queryForList(
                        """
                        SELECT count(*) FROM audit_log WHERE action = 'ANNOUNCEMENT_EXPIRED' AND target_id = ANY (CAST(? AS uuid[]))
                        UNION ALL
                        SELECT count(DISTINCT target_id) FROM audit_log WHERE action = 'ANNOUNCEMENT_EXPIRED' AND target_id = ANY (CAST(? AS uuid[]))
                        """,
                        Int::class.java,
                        uuidArray(ids),
                        uuidArray(ids),
                    ),
                )
            } finally {
                executor.shutdownNow()
            }
        }

        @Test
        fun `a second pass at the same instant changes nothing and writes no audit row`() {
            val named = rows.announcement(PRAYER_DATE, name = DECEASED_NAME)
            rows.announcementReport(named)
            rows.announcements(3, PRAYER_DATE)
            val first = pass.runPass(EXPIRY)
            val audit = count("SELECT count(*) FROM audit_log")

            val second = pass.runPass(EXPIRY)

            assertEquals(4, first.counts.getValue(RetentionCounter.EXPIRED))
            assertEquals(1, first.counts.getValue(RetentionCounter.REPORT_COMMENTS_PURGED))
            assertEquals(RetentionCounter.entries.associateWith { 0 }, second.counts)
            assertEquals(audit, count("SELECT count(*) FROM audit_log"))
        }

        @Test
        fun `another instance holding the lock leaves every step to the next pass`() {
            val ids = rows.announcements(3, PRAYER_DATE)

            val locked = holdingTheLock { pass.runPass(EXPIRY) }

            assertEquals(RetentionCounter.entries.associateWith { 0 }, locked.counts)
            assertEquals(0, locked.failedSteps)
            ids.forEach { assertTrue(rows.isNull("announcement", "purged_at", it)) }
            assertEquals(3, pass.runPass(EXPIRY).counts.getValue(RetentionCounter.EXPIRED))
        }

        @Test
        fun `a failed batch whose rows pass one by one writes them all, and skips none`() {
            val ids = List(3) { UUID.randomUUID() }
            val step = FakeStep(batches, batchSize = 5, ids) { batch -> check(batch.size == 1) { "Fictif refused in a batch" } }

            val result = step.run(EXPIRY)

            assertEquals(StepResult(mapOf(RetentionCounter.EXPIRED to 3), 0), result)
            assertEquals(listOf(ids) + ids.map { listOf(it) }, step.calls)
        }

        @Test
        fun `a full batch that fails goes on with the next batch once its rows are retried`() {
            val ids = List(5) { UUID.randomUUID() }
            val step = FakeStep(batches, batchSize = 2, ids) { batch -> check(batch != ids.take(2)) { "Fictif refused in a batch" } }

            val result = step.run(EXPIRY)

            assertEquals(StepResult(mapOf(RetentionCounter.EXPIRED to 5), 0), result)
            assertEquals(listOf(ids.take(2), ids.take(1), ids.subList(1, 2), ids.subList(2, 4), ids.subList(4, 5)), step.calls)
        }

        /** Runs [work] while another connection holds the lock of the job, as another instance in its batch would. */
        private fun <T> holdingTheLock(work: () -> T): T =
            dataSource.connection.use { other ->
                other.autoCommit = false
                try {
                    other.prepareStatement("SELECT pg_advisory_xact_lock(?)").use {
                        it.setLong(1, RETENTION_LOCK)
                        it.execute()
                    }
                    work()
                } finally {
                    other.rollback()
                    other.autoCommit = true
                }
            }

        private fun count(sql: String): Int = jdbc.queryForObject(sql, Int::class.java) ?: 0

        /** A step over [rows] in memory, through the real batches: [check] may refuse a batch before it is written. */
        private class FakeStep(
            batches: RetentionBatches,
            batchSize: Int,
            private val rows: List<UUID>,
            private val check: (List<UUID>) -> Unit,
        ) : BatchedStep(batches, batchSize) {
            override val name = "fake"
            override val order = 0
            val calls = mutableListOf<List<UUID>>()
            private val written = mutableSetOf<UUID>()

            override fun due(
                now: java.time.Instant,
                excluded: Set<UUID>,
                limit: Int,
            ): List<UUID> = rows.filter { it !in excluded && it !in written }.take(limit)

            override fun process(
                now: java.time.Instant,
                ids: List<UUID>,
            ): Map<RetentionCounter, Int> {
                calls += ids
                check(ids)
                written += ids
                return mapOf(RetentionCounter.EXPIRED to ids.size)
            }
        }

        private companion object {
            val PRAYER_DATE: LocalDate = LocalDate.of(2027, 3, 27)
            val EXPIRY = Deadlines.expiresAt(PRAYER_DATE)
        }
    }
