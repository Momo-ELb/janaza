package be.mazipro.janaza.announcement.rules

import be.mazipro.janaza.publisher.PublisherOrganization
import be.mazipro.janaza.publisher.PublisherOrganizationType
import be.mazipro.janaza.publisher.PublisherRecord
import be.mazipro.janaza.publisher.VerificationKind
import be.mazipro.janaza.publisher.VerificationMethod
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** What a publisher row allows (E1; ADR 0003, point 5), on the row locked by the transaction. */
class PublicationRulesTest {
    private val account = UUID.fromString("0192f0c4-0000-7000-8000-00000000000a")
    private val now = Instant.parse("2026-11-02T08:00:00Z")

    @Test
    fun `E1 a confirmed active publisher of the account publishes`() {
        assertNull(PublicationRules.publicationRefusal(publisher(trustedAt = now), account, now))
    }

    @Test
    fun `E1 an active publisher without trusted_at makes the test announcement first`() {
        assertEquals(PublisherRefusal.NOT_CONFIRMED, PublicationRules.publicationRefusal(publisher(), account, now))
        assertNull(PublicationRules.testRefusal(publisher(), account, now))
    }

    @Test
    fun `E1 N7 a row of another account, revoked or past its verification allows nothing`() {
        listOf(
            publisher(trustedAt = now, accountId = UUID.randomUUID()),
            publisher(trustedAt = now, revokedAt = now),
            publisher(trustedAt = now, expiresAt = now),
        ).forEach {
            assertEquals(PublisherRefusal.NOT_ACTIVE, PublicationRules.publicationRefusal(it, account, now))
            assertEquals(PublisherRefusal.NOT_ACTIVE, PublicationRules.testRefusal(it, account, now))
        }
    }

    private fun publisher(
        trustedAt: Instant? = null,
        accountId: UUID? = account,
        revokedAt: Instant? = null,
        expiresAt: Instant = now.plusSeconds(1),
    ) = PublisherRecord(
        id = UUID.randomUUID(),
        organization = PublisherOrganization(UUID.randomUUID(), PublisherOrganizationType.MOSQUE, "Fictif Mosquée"),
        organizationWithdrawn = false,
        accountId = accountId,
        referenceName = "Fictif Référent",
        referencePhone = "+32000000001",
        verificationMethod = VerificationMethod.PHONE_CALL,
        verificationKind = VerificationKind.BCE,
        verificationNumber = "0000000000",
        verifiedAt = now.minusSeconds(60),
        verifiedBy = null,
        invitationExpiresAt = null,
        testAnnouncementAt = trustedAt,
        trustedAt = trustedAt,
        expiresAt = expiresAt,
        revokedAt = revokedAt,
        purgedAt = null,
        createdAt = now.minusSeconds(60),
    )
}
