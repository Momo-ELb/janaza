package be.mazipro.janaza.announcement

import be.mazipro.janaza.Deployment
import be.mazipro.janaza.MutableClock
import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.TEST_NOW
import be.mazipro.janaza.account.AccountRepository
import be.mazipro.janaza.announcement.lifecycle.AnnouncementRepository
import be.mazipro.janaza.announcement.lifecycle.AnnouncementTransitions
import be.mazipro.janaza.announcement.lifecycle.ShortIdGenerator
import be.mazipro.janaza.api.InvalidParameterException
import be.mazipro.janaza.api.ParameterError
import be.mazipro.janaza.audit.AuditLog
import be.mazipro.janaza.insertAccount
import be.mazipro.janaza.insertOrganization
import be.mazipro.janaza.insertPublisher
import be.mazipro.janaza.publisher.PublisherRepository
import be.mazipro.janaza.security.FirebaseUid
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.ApplicationEventPublisher
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * The prayer date of a publication (C5; ADR 0003, point 5; M2-17 spec, section 9): today and today + 10 accepted, the day
 * before and today + 11 refused, today being the date in Brussels. At 23:30 UTC it is already the next day there, in
 * winter (UTC+1) as in summer (UTC+2). The service runs on its own clock; rolled back.
 */
@Transactional
class PrayerDateWindowTests
    @Autowired
    constructor(
        private val jdbc: JdbcTemplate,
        private val accounts: AccountRepository,
        private val publishers: PublisherRepository,
        private val announcements: AnnouncementRepository,
        private val shortIds: ShortIdGenerator,
        private val audit: AuditLog,
        private val events: ApplicationEventPublisher,
        private val deployment: Deployment,
    ) : PostgisIntegrationTest() {
        private lateinit var mosque: UUID

        @BeforeEach
        fun givenAConfirmedPublisher() {
            mosque = jdbc.insertOrganization("Fictif Mosquée de minuit")
            jdbc.insertPublisher(mosque, accountId = jdbc.insertAccount(UID), testAnnouncementAt = TEST_NOW, trustedAt = TEST_NOW)
        }

        @ParameterizedTest(name = "at {0}, today in Brussels is {1}")
        @CsvSource("2026-11-30T23:30:00Z, 2026-12-01", "2027-06-30T23:30:00Z, 2027-07-01")
        fun `C5 accepts today and today plus 10 in Brussels, refuses the day before and today plus 11`(
            now: Instant,
            today: LocalDate,
        ) {
            val service = service(MutableClock(now))

            listOf(today, today.plusDays(10)).forEach { date ->
                assertEquals(date, service.publish(FirebaseUid(UID), request(date)).announcement.prayerDate)
            }
            listOf(today.minusDays(1), today.plusDays(11)).forEach { date ->
                val refused = assertFailsWith<InvalidParameterException> { service.publish(FirebaseUid(UID), request(date)) }
                assertEquals(listOf(ParameterError("prayerDate", "must be within the next 10 days")), refused.errors, "$date")
            }
        }

        private fun service(clock: MutableClock) =
            PublisherAnnouncementService(
                accounts,
                publishers,
                announcements,
                AnnouncementTransitions(announcements, publishers, shortIds, audit, events, clock),
                audit,
                deployment,
                clock,
            )

        private fun request(prayerDate: LocalDate): AnnouncementRequest =
            AnnouncementRequest(
                organizationId = TEXT.stringNode(mosque.toString()),
                mosqueId = TEXT.stringNode(mosque.toString()),
                prayerDate = TEXT.stringNode(prayerDate.toString()),
                prayer = TEXT.stringNode("MAGHRIB"),
                gender = TEXT.stringNode("FEMALE"),
                burial = TEXT.objectNode().put("kind", "UNKNOWN"),
            )

        private companion object {
            const val UID = "test-uid-midnight"
            val TEXT: tools.jackson.databind.node.JsonNodeFactory = tools.jackson.databind.node.JsonNodeFactory.instance
        }
    }
