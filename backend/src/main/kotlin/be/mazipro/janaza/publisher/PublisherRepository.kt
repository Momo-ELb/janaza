package be.mazipro.janaza.publisher

import be.mazipro.janaza.security.FirebaseUid
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

/** The columns of a new publisher row, written by the team after the verification (D2). */
data class NewPublisher(
    val organization: PublisherOrganization,
    val referenceName: String,
    val referencePhone: String,
    val verificationMethod: VerificationMethod,
    val verificationKind: VerificationKind,
    val verificationNumber: String,
    val verifiedBy: UUID,
    val invitationCodeHash: String,
    val invitationExpiresAt: Instant,
    val expiresAt: Instant,
    val createdAt: Instant,
) {
    override fun toString(): String = "NewPublisher(organization=${organization.id}, reference=<redacted>)"
}

/** A publisher row that an invitation code can link to an account. */
data class RedeemablePublisher(
    val id: UUID,
    val organizationId: UUID,
)

/**
 * The only access to the publisher table (V9). Every instant comes from the injected clock (`:now`): no query uses the
 * database's now(), so that tests and the e2e stack drive time (M2-15 spec, section 4.2).
 */
@Repository
@Suppress("TooManyFunctions") // The single access layer of the table: one function per query.
class PublisherRepository(
    private val jdbc: JdbcClient,
) {
    /** True when the account of [uid] has at least one active publisher row at [now]: the role of the publisher routes. */
    fun hasActive(
        uid: FirebaseUid,
        now: Instant,
    ): Boolean =
        jdbc
            .sql(
                """
                SELECT EXISTS (
                    SELECT 1 FROM publisher p
                    JOIN account a ON a.id = p.account_id
                    JOIN organization o ON o.id = p.organization_id AND o.withdrawn_at IS NULL
                    WHERE a.firebase_uid = :uid
                      AND p.revoked_at IS NULL AND p.purged_at IS NULL AND :now < p.expires_at)
                """,
            ).param("uid", uid.value)
            .param("now", now.atOffset(ZoneOffset.UTC))
            .query { rs, _ -> rs.getBoolean(1) }
            .single()

    /** The active publisher rows of [accountId] at [now], by organization name. */
    fun activeOf(
        accountId: UUID,
        now: Instant,
    ): List<AccountPublisher> =
        jdbc
            .sql(
                """
                SELECT p.id, p.organization_id, p.organization_type, o.name, p.reference_name, p.reference_phone,
                       p.test_announcement_at, p.trusted_at, p.expires_at
                FROM publisher p
                JOIN organization o ON o.id = p.organization_id AND o.withdrawn_at IS NULL
                WHERE p.account_id = :accountId
                  AND p.revoked_at IS NULL AND p.purged_at IS NULL AND :now < p.expires_at
                ORDER BY o.name, p.id
                """,
            ).param("accountId", accountId)
            .param("now", now.atOffset(ZoneOffset.UTC))
            .query { rs, _ ->
                AccountPublisher(
                    id = rs.getObject("id", UUID::class.java),
                    organization = organization(rs),
                    // Not null before the purge (publisher_reference_until_purge).
                    referenceName = rs.getString("reference_name"),
                    referencePhone = rs.getString("reference_phone"),
                    testAnnouncementAt = rs.instant("test_announcement_at"),
                    trustedAt = rs.instant("trusted_at"),
                    expiresAt = checkNotNull(rs.instant("expires_at")),
                )
            }.list()

    /**
     * The row whose pending invitation code has the hash [codeHash] at [now], locked until the transaction ends: not
     * linked yet, neither revoked nor purged, within its verification, for an organization still in the directory.
     */
    fun lockRedeemable(
        codeHash: String,
        now: Instant,
    ): RedeemablePublisher? =
        jdbc
            .sql(
                """
                SELECT p.id, p.organization_id FROM publisher p
                JOIN organization o ON o.id = p.organization_id AND o.withdrawn_at IS NULL
                WHERE p.invitation_code_hash = :codeHash AND :now < p.invitation_expires_at AND p.account_id IS NULL
                  AND p.revoked_at IS NULL AND p.purged_at IS NULL AND :now < p.expires_at
                FOR UPDATE OF p
                """,
            ).param("codeHash", codeHash)
            .param("now", now.atOffset(ZoneOffset.UTC))
            .query { rs, _ -> RedeemablePublisher(rs.getObject("id", UUID::class.java), rs.getObject("organization_id", UUID::class.java)) }
            .optional()
            .orElse(null)

    /**
     * True when [accountId] is on a row of [organizationId] that is not revoked, whatever its other state: an account
     * appears once per organization among those rows (publisher_account_once_per_organization). After a revocation, the
     * same person can be verified again with the same account, on a new row.
     */
    fun isLinked(
        organizationId: UUID,
        accountId: UUID,
    ): Boolean =
        jdbc
            .sql(
                """
                SELECT EXISTS (
                    SELECT 1 FROM publisher WHERE organization_id = :organizationId AND account_id = :accountId AND revoked_at IS NULL)
                """,
            ).param("organizationId", organizationId)
            .param("accountId", accountId)
            .query { rs, _ -> rs.getBoolean(1) }
            .single()

    /** Links the row [id] to [accountId] and clears its invitation code, which is used once. */
    fun link(
        id: UUID,
        accountId: UUID,
    ) {
        jdbc
            .sql("UPDATE publisher SET account_id = :accountId, invitation_code_hash = NULL, invitation_expires_at = NULL WHERE id = :id")
            .param("id", id)
            .param("accountId", accountId)
            .update()
    }

    /** The organization [id] if a publisher may publish for it: a mosque or a funeral home still in the directory. */
    fun publishingOrganization(id: UUID): PublisherOrganization? =
        jdbc
            .sql(
                """
                SELECT id AS organization_id, type AS organization_type, name FROM organization
                WHERE id = :id AND type IN ('MOSQUE', 'FUNERAL_HOME') AND withdrawn_at IS NULL
                """,
            ).param("id", id)
            .query { rs, _ -> organization(rs) }
            .optional()
            .orElse(null)

    fun insert(publisher: NewPublisher): UUID =
        jdbc
            .sql(
                """
                INSERT INTO publisher (organization_id, organization_type, reference_name, reference_phone, verification_method,
                                       verification_kind, verification_number, verified_at, verified_by, invitation_code_hash,
                                       invitation_expires_at, expires_at, created_at)
                VALUES (:organizationId, :organizationType, :referenceName, :referencePhone, :verificationMethod,
                        :verificationKind, :verificationNumber, :createdAt, :verifiedBy, :invitationCodeHash,
                        :invitationExpiresAt, :expiresAt, :createdAt)
                RETURNING id
                """,
            ).param("organizationId", publisher.organization.id)
            .param("organizationType", publisher.organization.type.name)
            .param("referenceName", publisher.referenceName)
            .param("referencePhone", publisher.referencePhone)
            .param("verificationMethod", publisher.verificationMethod.name)
            .param("verificationKind", publisher.verificationKind.name)
            .param("verificationNumber", publisher.verificationNumber)
            .param("verifiedBy", publisher.verifiedBy)
            .param("invitationCodeHash", publisher.invitationCodeHash)
            .param("invitationExpiresAt", publisher.invitationExpiresAt.atOffset(ZoneOffset.UTC))
            .param("expiresAt", publisher.expiresAt.atOffset(ZoneOffset.UTC))
            .param("createdAt", publisher.createdAt.atOffset(ZoneOffset.UTC))
            .query(UUID::class.java)
            .single()

    fun find(id: UUID): PublisherRecord? = select("WHERE p.id = :id", "", id)

    /** Like [find], with the row locked until the transaction ends: the admin actions on one row run one after the other. */
    fun lock(id: UUID): PublisherRecord? = select("WHERE p.id = :id", "FOR UPDATE OF p", id)

    /**
     * Like [find], with the row share-locked until the transaction ends (M2-17 spec, section 5.2): announcements of one
     * publisher are published side by side, but a revocation waits for them, and they wait for a revocation in progress.
     */
    fun lockShared(id: UUID): PublisherRecord? = select("WHERE p.id = :id", "FOR SHARE OF p", id)

    /** Records the test announcement of the row [id] at [now] (E1): the latest test counts. */
    fun recordTestAnnouncement(
        id: UUID,
        now: Instant,
    ) {
        jdbc
            .sql("UPDATE publisher SET test_announcement_at = :now WHERE id = :id")
            .param("id", id)
            .param("now", now.atOffset(ZoneOffset.UTC))
            .update()
    }

    /**
     * A page of [limit] rows, the most recently created first, then by id, after the row ([afterCreatedAt], [afterId]) of
     * the previous page if any; of [organizationId] only, if given.
     */
    fun page(
        organizationId: UUID?,
        afterCreatedAt: Instant?,
        afterId: UUID?,
        limit: Int,
    ): List<PublisherRecord> =
        jdbc
            .sql(
                """
                SELECT $COLUMNS FROM publisher p JOIN organization o ON o.id = p.organization_id
                WHERE (CAST(:organizationId AS uuid) IS NULL OR p.organization_id = CAST(:organizationId AS uuid))
                  AND (CAST(:afterCreatedAt AS timestamptz) IS NULL
                       OR (p.created_at, p.id) < (CAST(:afterCreatedAt AS timestamptz), CAST(:afterId AS uuid)))
                ORDER BY p.created_at DESC, p.id DESC
                LIMIT :limit
                """,
            ).param("organizationId", organizationId)
            .param("afterCreatedAt", afterCreatedAt?.atOffset(ZoneOffset.UTC))
            .param("afterId", afterId)
            .param("limit", limit)
            .query { rs, _ -> record(rs) }
            .list()

    /** Replaces the invitation code of the row [id]: the previous one no longer works. */
    fun renewInvitation(
        id: UUID,
        codeHash: String,
        expiresAt: Instant,
    ) {
        jdbc
            .sql("UPDATE publisher SET invitation_code_hash = :codeHash, invitation_expires_at = :expiresAt WHERE id = :id")
            .param("id", id)
            .param("codeHash", codeHash)
            .param("expiresAt", expiresAt.atOffset(ZoneOffset.UTC))
            .update()
    }

    fun trust(
        id: UUID,
        now: Instant,
    ) {
        jdbc
            .sql("UPDATE publisher SET trusted_at = :now WHERE id = :id")
            .param("id", id)
            .param("now", now.atOffset(ZoneOffset.UTC))
            .update()
    }

    /**
     * Revokes the row [id] at [now], and purges at once its reference person and its invitation code (ADR 0003, point 7).
     * A row already purged keeps the time of its purge.
     */
    fun revoke(
        id: UUID,
        now: Instant,
    ) {
        jdbc
            .sql(
                """
                UPDATE publisher
                SET revoked_at = :now, reference_name = NULL, reference_phone = NULL, invitation_code_hash = NULL,
                    invitation_expires_at = NULL, purged_at = coalesce(purged_at, :now)
                WHERE id = :id
                """,
            ).param("id", id)
            .param("now", now.atOffset(ZoneOffset.UTC))
            .update()
    }

    private fun select(
        where: String,
        lock: String,
        id: UUID,
    ): PublisherRecord? =
        jdbc
            .sql("SELECT $COLUMNS FROM publisher p JOIN organization o ON o.id = p.organization_id $where $lock")
            .param("id", id)
            .query { rs, _ -> record(rs) }
            .optional()
            .orElse(null)

    private fun record(rs: ResultSet): PublisherRecord =
        PublisherRecord(
            id = rs.getObject("id", UUID::class.java),
            organization = organization(rs),
            organizationWithdrawn = rs.getBoolean("organization_withdrawn"),
            accountId = rs.getObject("account_id", UUID::class.java),
            referenceName = rs.getString("reference_name"),
            referencePhone = rs.getString("reference_phone"),
            verificationMethod = VerificationMethod.valueOf(rs.getString("verification_method")),
            verificationKind = VerificationKind.valueOf(rs.getString("verification_kind")),
            verificationNumber = rs.getString("verification_number"),
            verifiedAt = checkNotNull(rs.instant("verified_at")),
            verifiedBy = rs.getObject("verified_by", UUID::class.java),
            invitationExpiresAt = rs.instant("invitation_expires_at"),
            testAnnouncementAt = rs.instant("test_announcement_at"),
            trustedAt = rs.instant("trusted_at"),
            expiresAt = checkNotNull(rs.instant("expires_at")),
            revokedAt = rs.instant("revoked_at"),
            purgedAt = rs.instant("purged_at"),
            createdAt = checkNotNull(rs.instant("created_at")),
        )

    private fun organization(rs: ResultSet): PublisherOrganization =
        PublisherOrganization(
            id = rs.getObject("organization_id", UUID::class.java),
            type = PublisherOrganizationType.valueOf(rs.getString("organization_type")),
            name = rs.getString("name"),
        )

    private fun ResultSet.instant(column: String): Instant? = getObject(column, OffsetDateTime::class.java)?.toInstant()

    private companion object {
        // Every column but the hash of the invitation code, which is never read.
        const val COLUMNS =
            "p.id, p.organization_id, p.organization_type, o.name, o.withdrawn_at IS NOT NULL AS organization_withdrawn, " +
                "p.account_id, p.reference_name, p.reference_phone, p.verification_method, p.verification_kind, " +
                "p.verification_number, " +
                "p.verified_at, p.verified_by, p.invitation_expires_at, p.test_announcement_at, p.trusted_at, p.expires_at, " +
                "p.revoked_at, p.purged_at, p.created_at"
    }
}
