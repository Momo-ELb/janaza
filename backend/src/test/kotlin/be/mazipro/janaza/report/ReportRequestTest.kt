package be.mazipro.janaza.report

import org.junit.jupiter.api.Test
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/** The body of a report as a log could print it (M2-14 amendment of 2026-10-29, point 3; privacy review S2). */
class ReportRequestTest {
    @Test
    fun `M2-14 S2 toString never holds the comment nor the short id of an announcement`() {
        val organization = UUID.fromString("0192f0c4-7d1e-7c3a-9b2e-5a1f3c4d5e6f")
        val request =
            ReportRequest(
                organizationId = organization,
                announcementShortId = SHORT_ID,
                type = "WRONG_INFO",
                comment = "$SECRET Fictif Testeur",
            )

        val printed = request.toString()

        assertFalse(SECRET in printed, printed)
        assertFalse(SHORT_ID in printed, printed)
        assertEquals(
            "ReportRequest(organizationId=$organization, cemeteryKey=null, announcementShortId=<redacted>, type=WRONG_INFO, " +
                "comment=<redacted>)",
            printed,
        )
        assertEquals(
            "ReportRequest(organizationId=null, cemeteryKey=null, announcementShortId=null, type=null, comment=null)",
            ReportRequest().toString(),
        )
    }

    @Test
    fun `M2-14 reads the type as text, a known name only, case included`() {
        assertEquals(ReportType.CLOSED, ReportRequest(type = "CLOSED").knownType())
        assertNull(ReportRequest(type = "closed").knownType())
        assertNull(ReportRequest().knownType())
    }

    private companion object {
        const val SECRET = "Fictif-Commentaire-Secret"
        const val SHORT_ID = "Fictif0Sid"
    }
}
