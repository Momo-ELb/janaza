package be.mazipro.janaza.announcement.lifecycle

import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.announcement.rules.Deadlines
import be.mazipro.janaza.retention.DECEASED_NAME
import be.mazipro.janaza.retention.RetentionRows
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDate
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * The writes of the hourly job in the single writer of the announcement table (M2-20 spec, sections 2 and 3.1 to 3.3; ADR
 * 0003, point 5): each runs in the transaction of its batch, and writes only the rows still due, whatever ids it is given.
 * The steps of retention/ cover the rest (AnnouncementStepsTests). Committed rows, removed after each test.
 */
class AnnouncementDeadlineTransitionsTests
    @Autowired
    constructor(
        private val jdbc: JdbcTemplate,
        private val transitions: AnnouncementTransitions,
        transactionManager: PlatformTransactionManager,
    ) : PostgisIntegrationTest() {
        private val rows = RetentionRows(jdbc)
        private val transactions = TransactionTemplate(transactionManager)

        @BeforeEach
        @AfterEach
        fun clean() = rows.clean()

        @Test
        fun `ADR 0003 the job writes only in the transaction of its batch, which holds its lock`() {
            val id = rows.announcement(PRAYER_DATE, name = DECEASED_NAME)
            val now = Deadlines.expiresAt(PRAYER_DATE)

            listOf<() -> Any>(
                { transitions.endNamesDue(now, listOf(id)) },
                { transitions.expireDue(now, listOf(id)) },
                { transitions.deletePrivateLogDue(now, PRAYER_DATE, listOf(id)) },
            ).forEach { write ->
                val refused = assertFailsWith<IllegalStateException> { write() }
                assertEquals("the hourly job writes in the transaction of its batch", refused.message)
            }
            assertEquals(DECEASED_NAME, rows.column("announcement", "deceased_display", id, String::class.java))
        }

        @Test
        fun `C5 N5 writes nothing, and audits nothing, for rows that are not due or unknown`() {
            val live = rows.announcement(PRAYER_DATE, name = DECEASED_NAME)
            val unknown = UUID.randomUUID()
            val before = Deadlines.nameExpiresAt(PRAYER_DATE).minusSeconds(1)

            val written =
                transactions.execute {
                    listOf(
                        transitions.endNamesDue(before, listOf(live, unknown)),
                        transitions.expireDue(before, listOf(live, unknown)),
                    ) to transitions.deletePrivateLogDue(before, PRAYER_DATE.plusYears(2), listOf(live, unknown))
                }

            assertEquals(listOf(DeadlineOutcome(emptyList(), 0), DeadlineOutcome(emptyList(), 0)) to emptyList(), written)
            assertEquals(DECEASED_NAME, rows.column("announcement", "deceased_display", live, String::class.java))
            assertTrue(rows.exists("announcement", live), "a row that is not purged is never deleted")
            assertEquals(emptyList(), rows.audit(live, unknown))
        }

        private companion object {
            val PRAYER_DATE: LocalDate = LocalDate.of(2027, 3, 27)
        }
    }
