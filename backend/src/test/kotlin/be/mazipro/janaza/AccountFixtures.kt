package be.mazipro.janaza

import be.mazipro.janaza.publisher.InvitationCode
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.simple.JdbcClient
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

// Accounts and publishers written in SQL by the tests (M2-15 spec, section 8), with obviously fictitious names. Every
// value is a bound parameter.

/** The reference person of the publishers of the fixtures; +3200... cannot be a Belgian number (privacy review P2). */
const val REFERENCE_NAME = "Fictif Référent"
const val REFERENCE_PHONE = "+32000000001"

/** An invitation code of the fixtures, in its canonical form: only its hash is stored. */
const val FIXTURE_CODE = "K7QM3XPD9RTW"

/** Inserts the account of [uid], created at TEST_NOW; returns its id. */
fun JdbcTemplate.insertAccount(
    uid: String,
    admin: Boolean = false,
    lastActiveOn: LocalDate = LocalDate.of(2026, 11, 2),
): UUID =
    JdbcClient
        .create(this)
        .sql(
            """
            INSERT INTO account (firebase_uid, is_admin, last_active_on, created_at, updated_at)
            VALUES (:uid, :admin, :lastActiveOn, :now, :now) RETURNING id
            """,
        ).param("uid", uid)
        .param("admin", admin)
        .param("lastActiveOn", lastActiveOn)
        .param("now", TEST_NOW.atOffset(ZoneOffset.UTC))
        .query(UUID::class.java)
        .single()

/**
 * Inserts a publisher of the organization [organizationId] (a mosque by default), verified at [verifiedAt] for 12 months
 * unless [expiresAt] says otherwise; returns its id. Linked to [accountId] if given, else waiting for the invitation [code]
 * until [invitationExpiresAt]. A [purgedAt] row has neither reference person nor code.
 */
@Suppress("LongParameterList") // One parameter per column a test may set; all have a default.
fun JdbcTemplate.insertPublisher(
    organizationId: UUID,
    organizationType: String = "MOSQUE",
    accountId: UUID? = null,
    code: String? = if (accountId == null) FIXTURE_CODE else null,
    invitationExpiresAt: Instant? = code?.let { TEST_NOW.plus(InvitationCode.VALIDITY) },
    verifiedAt: Instant = TEST_NOW.minus(Duration.ofDays(1)),
    expiresAt: Instant = verifiedAt.plus(Duration.ofDays(365)),
    testAnnouncementAt: Instant? = null,
    trustedAt: Instant? = null,
    revokedAt: Instant? = null,
    purgedAt: Instant? = null,
    createdAt: Instant = verifiedAt,
): UUID =
    JdbcClient
        .create(this)
        .sql(
            """
            INSERT INTO publisher (organization_id, organization_type, account_id, reference_name, reference_phone,
                                   verification_method, verification_kind, verification_number, verified_at,
                                   invitation_code_hash, invitation_expires_at, test_announcement_at, trusted_at, expires_at,
                                   revoked_at, purged_at, created_at)
            VALUES (:organizationId, :organizationType, :accountId, :referenceName, :referencePhone, 'PHONE_CALL', 'BCE',
                    '0000000000', :verifiedAt, :codeHash, :invitationExpiresAt, :testAnnouncementAt, :trustedAt,
                    :expiresAt, :revokedAt, :purgedAt, :createdAt)
            RETURNING id
            """,
        ).param("organizationId", organizationId)
        .param("organizationType", organizationType)
        .param("accountId", accountId)
        .param("referenceName", if (purgedAt == null) REFERENCE_NAME else null)
        .param("referencePhone", if (purgedAt == null) REFERENCE_PHONE else null)
        .param("verifiedAt", verifiedAt.atOffset(ZoneOffset.UTC))
        .param("codeHash", code?.takeIf { purgedAt == null }?.let(InvitationCode::hash))
        .param("invitationExpiresAt", invitationExpiresAt?.takeIf { purgedAt == null }?.atOffset(ZoneOffset.UTC))
        .param("testAnnouncementAt", testAnnouncementAt?.atOffset(ZoneOffset.UTC))
        .param("trustedAt", trustedAt?.atOffset(ZoneOffset.UTC))
        .param("expiresAt", expiresAt.atOffset(ZoneOffset.UTC))
        .param("revokedAt", revokedAt?.atOffset(ZoneOffset.UTC))
        .param("purgedAt", purgedAt?.atOffset(ZoneOffset.UTC))
        .param("createdAt", createdAt.atOffset(ZoneOffset.UTC))
        .query(UUID::class.java)
        .single()
