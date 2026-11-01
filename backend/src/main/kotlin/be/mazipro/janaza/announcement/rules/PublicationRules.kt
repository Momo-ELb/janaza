package be.mazipro.janaza.announcement.rules

import be.mazipro.janaza.publisher.PublisherRecord
import java.time.Instant
import java.util.UUID

/** Why a publisher row cannot do what it asks. */
enum class PublisherRefusal {
    /** Not linked to this account, revoked, purged, past its verification or of a withdrawn organization: 403. */
    NOT_ACTIVE,

    /** Active, without the team's confirmation after the test announcement (E1): 403 publisher-not-confirmed. */
    NOT_CONFIRMED,
}

/** The transitions a publisher row allows (E1; ADR 0003, point 5), read on the row locked by the transaction. */
object PublicationRules {
    /** Why [publisher], locked for the account [accountId], cannot publish a real announcement at [now]; null when it can. */
    fun publicationRefusal(
        publisher: PublisherRecord,
        accountId: UUID,
        now: Instant,
    ): PublisherRefusal? =
        when {
            testRefusal(publisher, accountId, now) != null -> PublisherRefusal.NOT_ACTIVE
            publisher.trustedAt == null -> PublisherRefusal.NOT_CONFIRMED
            else -> null
        }

    /** Why [publisher] cannot make a test announcement at [now]: any active row of the account may, confirmed or not. */
    fun testRefusal(
        publisher: PublisherRecord,
        accountId: UUID,
        now: Instant,
    ): PublisherRefusal? = if (publisher.accountId == accountId && publisher.isActive(now)) null else PublisherRefusal.NOT_ACTIVE
}
