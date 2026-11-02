package be.mazipro.janaza.report

import be.mazipro.janaza.api.ParameterError
import org.junit.jupiter.api.Test
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The body of a report as a log could print it (M2-14 amendment of 2026-10-29, point 3; privacy review S2). */
class ReportRequestTest {
    @Test
    fun `M2-14 S2 toString never holds the comment nor the short id of an announcement`() {
        val organization = UUID.fromString("0192f0c4-7d1e-7c3a-9b2e-5a1f3c4d5e6f")
        val request =
            ReportRequest(
                organizationId = json("\"$organization\""),
                announcementShortId = json("\"$SHORT_ID\""),
                type = json("\"WRONG_INFO\""),
                comment = json("\"$SECRET Fictif Testeur\""),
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
    fun `D-S3-2 S2 toString prints a target only when it is a UUID or a cemetery key, never another value`() {
        listOf("\"$SECRET\"", "{\"$SECRET\": 1}", "[\"$SECRET\"]", "42", "true").forEach { value ->
            val printed = ReportRequest(organizationId = json(value), cemeteryKey = json(value), comment = json(value)).toString()

            assertFalse(SECRET in printed, printed)
            assertEquals(
                "ReportRequest(organizationId=<redacted>, cemeteryKey=<redacted>, announcementShortId=null, type=null, " +
                    "comment=<redacted>)",
                printed,
            )
        }
        assertTrue("cemeteryKey=cimetiere-fictif-1," in ReportRequest(cemeteryKey = json("\"cimetiere-fictif-1\"")).toString())
        assertTrue("cemeteryKey=null," in ReportRequest(cemeteryKey = json("null")).toString())
    }

    @Test
    fun `D-S3-2 reports each target and the comment of another JSON type with the other errors, never quoting them`() {
        val errors =
            ReportRequest(
                organizationId = json("42"),
                cemeteryKey = json("[\"$SECRET\"]"),
                announcementShortId = json("{}"),
                type = json("\"SPAM\""),
                comment = json("true"),
            ).formatErrors()

        assertEquals(
            listOf(
                ParameterError("target", "exactly one of organizationId, cemeteryKey and announcementShortId is required"),
                ParameterError("organizationId", "invalid value"),
                ParameterError("cemeteryKey", "invalid value"),
                ParameterError("announcementShortId", "invalid value"),
                ParameterError("type", "must be one of ${ReportType.entries.joinToString()}"),
                ParameterError("comment", "invalid value"),
            ),
            errors,
        )
        // A JSON null is no value: no target, no comment.
        assertEquals(
            listOf(ParameterError("target", "exactly one of organizationId, cemeteryKey and announcementShortId is required")),
            ReportRequest(organizationId = json("null"), type = json("\"OTHER\""), comment = json("null")).formatErrors(),
        )
        assertEquals(
            emptyList(),
            ReportRequest(organizationId = json("\"0192f0c4-7d1e-7c3a-9b2e-5a1f3c4d5e6f\""), type = json("\"OTHER\"")).formatErrors(),
        )
        assertEquals(
            listOf(ParameterError("organizationId", "invalid value")),
            ReportRequest(organizationId = json("\"1-1-1-1-1\""), type = json("\"OTHER\"")).formatErrors(),
            "a UUID in its canonical form only",
        )
    }

    @Test
    fun `M2-14 D4 never prints a type that is not a known name, whatever its JSON type`() {
        listOf("\"$SECRET\"", "{\"$SECRET\": \"$SECRET\"}", "[\"$SECRET\"]", "42", "true").forEach { type ->
            val printed = ReportRequest(type = json(type)).toString()

            assertFalse(SECRET in printed, printed)
            assertTrue("type=<redacted>" in printed, printed)
        }
        assertTrue("type=null" in ReportRequest(type = json("null")).toString())
    }

    @Test
    fun `M2-14 D4 reads the type as any JSON value, a known name only, case included`() {
        assertEquals(ReportType.CLOSED, ReportRequest(type = json("\"CLOSED\"")).knownType())
        listOf("\"closed\"", "42", "true", "{}", "[\"CLOSED\"]", "null").forEach {
            assertNull(ReportRequest(type = json(it)).knownType(), it)
        }
        assertNull(ReportRequest().knownType())
    }

    @Test
    fun `M2-14 D4 reports a type of another JSON type as invalid, with the other errors, and a JSON null as missing`() {
        listOf("42", "true", "{}", "[\"OTHER\"]").forEach { type ->
            assertEquals(
                listOf(
                    ParameterError("target", "exactly one of organizationId, cemeteryKey and announcementShortId is required"),
                    ParameterError("type", "invalid value"),
                ),
                ReportRequest(type = json(type)).formatErrors(),
                type,
            )
        }
        assertEquals(ParameterError("type", "is required"), ReportRequest(type = json("null")).formatErrors().last())
    }

    private companion object {
        const val SECRET = "Fictif-Commentaire-Secret"
        const val SHORT_ID = "Fictif0Sid"

        private val mapper = JsonMapper.builder().build()

        fun json(value: String): JsonNode = mapper.readTree(value)
    }
}
