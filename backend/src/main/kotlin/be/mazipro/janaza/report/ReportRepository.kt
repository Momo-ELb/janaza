package be.mazipro.janaza.report

import be.mazipro.janaza.api.InvalidParameterException
import org.postgresql.util.PSQLException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

/** The only access to the report table (V6). Nothing about the sender is stored: no IP address, user agent or account. */
@Repository
class ReportRepository(
    private val jdbc: JdbcClient,
) {
    fun isActiveOrganization(id: UUID): Boolean =
        jdbc
            .sql("SELECT EXISTS (SELECT 1 FROM organization WHERE id = :id AND withdrawn_at IS NULL)")
            .param("id", id)
            .query { rs, _ -> rs.getBoolean(1) }
            .single()

    fun isActiveCemetery(key: String): Boolean =
        jdbc
            .sql("SELECT EXISTS (SELECT 1 FROM cemetery WHERE key = :key AND withdrawn_at IS NULL)")
            .param("key", key)
            .query { rs, _ -> rs.getBoolean(1) }
            .single()

    /**
     * Stores a pending report on an organization or a cemetery, created at [createdAt] and due for the purge of its comment
     * at [expiresAt]. The entry may be deleted between the service's checks and this insert: its foreign key then refuses
     * the row, which is reported like the checks do instead of as a server error. Any other refusal is unexpected: its
     * exception carries no value of the row (logServerErrorDetail=false), and the API answers 500 without detail.
     */
    fun insert(
        target: ReportTarget,
        type: ReportType,
        comment: String?,
        createdAt: Instant,
        expiresAt: Instant,
    ): Report =
        try {
            jdbc
                .sql(
                    """
                    INSERT INTO report (organization_id, cemetery_key, type, comment, created_at, expires_at)
                    VALUES (:organizationId, :cemeteryKey, :type, :comment, :createdAt, :expiresAt)
                    RETURNING id, status, created_at
                    """,
                ).param("organizationId", (target as? ReportTarget.Organization)?.id)
                .param("cemeteryKey", (target as? ReportTarget.Cemetery)?.key)
                .param("type", type.name)
                .param("comment", comment)
                .param("createdAt", createdAt.atOffset(ZoneOffset.UTC))
                .param("expiresAt", expiresAt.atOffset(ZoneOffset.UTC))
                .query { rs, _ ->
                    Report(
                        id = rs.getObject("id", UUID::class.java),
                        status = ReportStatus.valueOf(rs.getString("status")),
                        createdAt = rs.getObject("created_at", OffsetDateTime::class.java).toInstant(),
                    )
                }.single()
        } catch (exception: DataIntegrityViolationException) {
            val constraint = (exception.mostSpecificCause as? PSQLException)?.serverErrorMessage?.constraint
            throw when (constraint) {
                ORGANIZATION_CONSTRAINT -> InvalidParameterException(listOf(ReportService.UNKNOWN_ORGANIZATION))
                CEMETERY_CONSTRAINT -> InvalidParameterException(listOf(ReportService.UNKNOWN_CEMETERY))
                else -> exception
            }
        }

    private companion object {
        // Foreign keys of report (V6).
        const val ORGANIZATION_CONSTRAINT = "report_organization_id_fkey"
        const val CEMETERY_CONSTRAINT = "report_cemetery_key_fkey"
    }
}

/** The directory entry a report is about; the announcements come with M2-16. */
sealed interface ReportTarget {
    /** The key of the rate limit of this entry. */
    val limitKey: String

    data class Organization(
        val id: UUID,
    ) : ReportTarget {
        override val limitKey: String get() = "organization:$id"
    }

    data class Cemetery(
        val key: String,
    ) : ReportTarget {
        override val limitKey: String get() = "cemetery:$key"
    }
}
