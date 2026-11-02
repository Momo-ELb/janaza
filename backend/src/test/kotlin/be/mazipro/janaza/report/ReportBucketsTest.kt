package be.mazipro.janaza.report

import be.mazipro.janaza.TEST_NOW
import be.mazipro.janaza.announcement.lifecycle.AnnouncementRepository
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.dao.DataAccessResourceFailureException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.datasource.SimpleDriverDataSource
import tools.jackson.module.kotlin.jacksonMapperBuilder
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The choice of the global bucket of a report request (S4, P9; privacy review of M2-23, M1 and M4), with the state of the
 * announcements stubbed: the masking bucket for a valid NAME_WITHOUT_CONSENT on a name still shown only, and a failure of
 * the database classified as the other bucket, logged without its message.
 */
@ExtendWith(OutputCaptureExtension::class)
class ReportBucketsTest {
    @Test
    fun `M1 the masking bucket takes a valid NAME_WITHOUT_CONSENT on a live announcement whose name is shown, and nothing else`() {
        val named = buckets { true }
        val anonymous = buckets { false }
        val gone = buckets { null }

        assertEquals(ReportBucket.MASKING, named.of(MASKING).bucket)
        assertNull(named.of(MASKING).announcementShortId, "the masking bucket counts no short id")
        listOf(
            """{"announcementShortId": "$SHORT_ID", "type": "NAME_WITHOUT_CONSENT", "comment": "x"}""",
            """{"announcementShortId": "$SHORT_ID", "type": "NAME_WITHOUT_CONSENT", "organizationId": null, "x": 1}""",
            """{"announcementShortId": "$SHORT_ID", "type": "NAME_WITHOUT_CONSENT", "cemeteryKey": "cimetiere-fictif"}""",
            """{"announcementShortId": "$SHORT_ID", "type": ["NAME_WITHOUT_CONSENT"]}""",
            """{"announcementShortId": "$SHORT_ID", "type": "WITHDRAWAL_REQUEST"}""",
        ).forEach { body ->
            val classification = named.of(body)
            assertEquals(ReportBucket.ANNOUNCEMENT, classification.bucket, body)
            assertEquals(SHORT_ID, classification.announcementShortId, body)
        }
        assertEquals(ReportBucket.ANNOUNCEMENT, anonymous.of(MASKING).bucket)
        assertEquals(ReportBucket.OTHER, gone.of(MASKING).bucket)
        assertNull(gone.of(MASKING).announcementShortId)
    }

    @Test
    fun `P9 a body that is not a JSON object with a well-formed short id is in the other bucket, never looked up`() {
        val lookups = mutableListOf<String>()
        val buckets =
            buckets {
                lookups += it
                true
            }

        listOf(
            "application/json" to "[]",
            "application/json" to "{",
            "application/json" to """{"announcementShortId": 1, "type": "NAME_WITHOUT_CONSENT"}""",
            "application/json" to """{"announcementShortId": "Fictif", "type": "NAME_WITHOUT_CONSENT"}""",
            "text/plain" to MASKING,
            "not a media type" to MASKING,
            null to MASKING,
        ).forEach { (contentType, body) ->
            assertEquals(ReportBucket.OTHER, buckets.classify(contentType, body.toByteArray()).bucket, "$contentType $body")
        }
        assertEquals(emptyList(), lookups)
        assertEquals(ReportBucket.MASKING, buckets.classify("application/merge-patch+json", MASKING.toByteArray()).bucket)
    }

    @Test
    fun `M4 a failure of the database classifies the request in the other bucket, logged without its message`(output: CapturedOutput) {
        val failing = buckets { throw DataAccessResourceFailureException("$SECRET relation announcement unavailable") }

        val classification = failing.of(MASKING)

        assertEquals(ReportBucket.OTHER, classification.bucket)
        assertNull(classification.announcementShortId)
        val logged = output.out.lines().filter { "report.classify failed" in it }
        assertEquals(1, logged.size, output.out)
        assertTrue(DataAccessResourceFailureException::class.java.name in logged.single(), logged.single())
        assertFalse(SECRET in output.toString())
        assertFalse(SHORT_ID in output.toString())
    }

    private fun ReportBuckets.of(body: String): ReportClassification = classify("application/json", body.toByteArray())

    /** The buckets over announcements whose state [nameShownIfLive] gives (null: not live), at [NOW]. */
    private fun buckets(nameShownIfLive: (String) -> Boolean?): ReportBuckets {
        val announcements =
            object : AnnouncementRepository(JdbcClient.create(SimpleDriverDataSource())) {
                override fun nameShownIfLive(
                    shortId: String,
                    now: Instant,
                ): Boolean? {
                    assertEquals(NOW, now)
                    return nameShownIfLive(shortId)
                }
            }
        return ReportBuckets(jacksonMapperBuilder().build(), announcements, Clock.fixed(NOW, ZoneOffset.UTC))
    }

    private companion object {
        const val SHORT_ID = "Fictif0Sid"
        const val SECRET = "Fictif-Message-Secret"
        const val MASKING = """{"announcementShortId": "$SHORT_ID", "type": "NAME_WITHOUT_CONSENT"}"""
        val NOW: Instant = TEST_NOW
    }
}
