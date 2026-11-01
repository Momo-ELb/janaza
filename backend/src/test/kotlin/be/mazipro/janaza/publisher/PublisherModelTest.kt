package be.mazipro.janaza.publisher

import be.mazipro.janaza.TEST_NOW
import be.mazipro.janaza.account.Account
import be.mazipro.janaza.account.AccountLanguage
import be.mazipro.janaza.account.InvitationRequest
import be.mazipro.janaza.api.CursorPagination
import be.mazipro.janaza.api.ParameterError
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.node.JsonNodeFactory
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The publisher rows, their status and their bodies (M2-15 spec, section 5.3; privacy review of the sprint 3 specs, P2, P3). */
class PublisherModelTest {
    private val nodes = JsonNodeFactory.instance

    private val mapper = JsonMapper.builder().build()

    @Test
    fun `D2 E1 computes the status from the columns`() {
        val invited = record()
        val linked = invited.copy(accountId = UUID.randomUUID(), invitationExpiresAt = null)

        mapOf(
            invited to PublisherStatus.INVITED,
            invited.copy(invitationExpiresAt = TEST_NOW) to PublisherStatus.INVITATION_EXPIRED,
            linked to PublisherStatus.ACTIVE,
            linked.copy(trustedAt = TEST_NOW) to PublisherStatus.TRUSTED,
            linked.copy(revokedAt = TEST_NOW, purgedAt = TEST_NOW) to PublisherStatus.REVOKED,
            invited.copy(purgedAt = TEST_NOW) to PublisherStatus.PURGED,
            linked.copy(expiresAt = TEST_NOW) to PublisherStatus.VERIFICATION_EXPIRED,
            linked.copy(accountId = null) to PublisherStatus.UNLINKED,
        ).forEach { (row, status) -> assertEquals(status, row.status(TEST_NOW), "$row") }
    }

    @Test
    fun `D2 E1 a publisher is active when linked, neither revoked nor purged, within its verification, for an organization listed`() {
        val linked = record().copy(accountId = UUID.randomUUID(), invitationExpiresAt = null)

        assertTrue(linked.isActive(TEST_NOW))
        listOf(
            linked.copy(accountId = null),
            linked.copy(revokedAt = TEST_NOW),
            linked.copy(purgedAt = TEST_NOW),
            linked.copy(expiresAt = TEST_NOW),
            linked.copy(organizationWithdrawn = true),
        ).forEach { assertFalse(it.isActive(TEST_NOW), "$it") }
    }

    @Test
    fun `P3 strips dots, spaces and a leading BE from the number, then wants 10 digits`() {
        mapOf(
            "0123456789" to null,
            "0123.456.789" to null,
            "0123 456 789" to null,
            "BE 0123.456.789" to null,
            "be0123456789" to null,
            "012345678" to INVALID,
            "01234567890" to INVALID,
            "FR0123456789" to INVALID,
            "0123-456-789" to INVALID,
            "Fictif Nom" to INVALID,
        ).forEach { (sent, error) ->
            val errors =
                CreatePublisherRequest(verificationNumber = nodes.stringNode(sent)).formatErrors().filter {
                    it.parameter ==
                        "verificationNumber"
                }
            assertEquals(listOfNotNull(error?.let { ParameterError("verificationNumber", it) }), errors, sent)
        }
    }

    @Test
    fun `D2 counts the name in characters, not in UTF-16 units, and refuses unpaired surrogates`() {
        fun nameErrors(name: String) =
            CreatePublisherRequest(referenceName = nodes.stringNode(name)).formatErrors().filter { it.parameter == "referenceName" }

        assertEquals(emptyList(), nameErrors("Fictif " + "😀".repeat(93)))
        assertEquals(listOf(ParameterError("referenceName", "must be 2 to 100 characters")), nameErrors("Fictif " + "😀".repeat(94)))
        assertEquals(
            listOf(ParameterError("referenceName", "must be valid Unicode text (unpaired surrogate)")),
            nameErrors("Fictif \uD83D Référent"),
        )
    }

    @Test
    fun `P2 no object that holds a reference person or an invitation code shows them in its toString`() {
        val organization = PublisherOrganization(UUID.randomUUID(), PublisherOrganizationType.MOSQUE, "Fictif Mosquée")
        val view = record().adminView(TEST_NOW)
        val accountPublisher = AccountPublisher(UUID.randomUUID(), organization, NAME, PHONE, null, null, TEST_NOW)
        val objects =
            listOf(
                record(),
                view,
                AdminPublisherPage(listOf(view), CursorPagination(null, false)),
                accountPublisher,
                Account(UUID.randomUUID(), AccountLanguage.FR, false, listOf(accountPublisher), TEST_NOW, LocalDate.of(2026, 11, 2)),
                PublisherCreated(view, CODE, TEST_NOW),
                InvitationCodeView(CODE, TEST_NOW),
                NewPublisher(
                    organization,
                    NAME,
                    PHONE,
                    VerificationMethod.PHONE_CALL,
                    VerificationKind.BCE,
                    NUMBER,
                    UUID.randomUUID(),
                    "0".repeat(64),
                    TEST_NOW,
                    TEST_NOW,
                    TEST_NOW,
                ),
                CreatePublisherRequest(
                    referenceName = nodes.stringNode(NAME),
                    referencePhone = nodes.stringNode(PHONE),
                    verificationKind = nodes.stringNode("BCE"),
                    verificationNumber = nodes.stringNode(NUMBER),
                ),
                InvitationRequest(mapper.readTree("\"$CODE\"")),
            )

        objects.forEach { value ->
            val text = value.toString()
            listOf(NAME, PHONE, NUMBER, CODE).forEach { assertFalse(it in text, "${value.javaClass.simpleName}: $text") }
        }
    }

    private fun record() =
        PublisherRecord(
            id = UUID.randomUUID(),
            organization = PublisherOrganization(UUID.randomUUID(), PublisherOrganizationType.MOSQUE, "Fictif Mosquée"),
            organizationWithdrawn = false,
            accountId = null,
            referenceName = NAME,
            referencePhone = PHONE,
            verificationMethod = VerificationMethod.PHONE_CALL,
            verificationKind = VerificationKind.BCE,
            verificationNumber = NUMBER,
            verifiedAt = TEST_NOW.minus(Duration.ofDays(1)),
            verifiedBy = UUID.randomUUID(),
            invitationExpiresAt = TEST_NOW.plusSeconds(1),
            testAnnouncementAt = null,
            trustedAt = null,
            expiresAt = TEST_NOW.plus(Duration.ofDays(364)),
            revokedAt = null,
            purgedAt = null,
            createdAt = Instant.parse("2026-11-01T08:00:00Z"),
        )

    private companion object {
        const val NAME = "Fictif Référent-Secret"
        const val PHONE = "+32000000003"
        const val NUMBER = "0000000003"
        const val CODE = "K7QM-3XPD-9RTW"
        const val INVALID = "must be a 10-digit BCE number or Moniteur belge numac"
    }
}
