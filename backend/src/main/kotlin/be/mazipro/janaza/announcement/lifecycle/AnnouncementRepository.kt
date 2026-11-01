package be.mazipro.janaza.announcement.lifecycle

import be.mazipro.janaza.NonProductionNameGuard
import be.mazipro.janaza.announcement.AnnouncementDraft
import be.mazipro.janaza.announcement.AnnouncementMosqueRecord
import be.mazipro.janaza.announcement.AnnouncementRecord
import be.mazipro.janaza.announcement.AnnouncementStatus
import be.mazipro.janaza.announcement.BurialKind
import be.mazipro.janaza.announcement.CemeteryReference
import be.mazipro.janaza.announcement.Gender
import be.mazipro.janaza.announcement.MosqueReference
import be.mazipro.janaza.announcement.Prayer
import be.mazipro.janaza.announcement.WithdrawnBy
import be.mazipro.janaza.announcement.rules.DeceasedNames
import be.mazipro.janaza.api.InvalidParameterException
import be.mazipro.janaza.api.ParameterError
import be.mazipro.janaza.api.violatedConstraint
import be.mazipro.janaza.content.Location
import be.mazipro.janaza.publisher.PublisherOrganization
import be.mazipro.janaza.publisher.PublisherOrganizationType
import org.slf4j.LoggerFactory
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

/** The columns of a new published announcement, beyond its checked [draft] (M2-17 spec, section 5.2). */
data class NewAnnouncement(
    val shortId: String,
    val organization: PublisherOrganization,
    val draft: AnnouncementDraft,
    val withdrawalTokenHash: String,
    val publishedAt: Instant,
) {
    override fun toString(): String = "NewAnnouncement(organization=${organization.id}, draft=$draft)"
}

/**
 * The only access to the announcement table (V10), used by [AnnouncementTransitions] only, and to the directory rows an
 * announcement refers to. Every instant comes from the injected clock: no query uses the database's now().
 */
@Repository
class AnnouncementRepository(
    private val jdbc: JdbcClient,
) {
    /** The mosque [id]: an organization of type MOSQUE of the directory, not withdrawn. */
    fun activeMosque(id: UUID): MosqueReference? =
        jdbc
            .sql(
                """
                SELECT id, name, address, ST_Y(location::geometry) AS lat, ST_X(location::geometry) AS lon FROM organization
                WHERE id = :id AND type = 'MOSQUE' AND withdrawn_at IS NULL
                """,
            ).param("id", id)
            .query { rs, _ ->
                MosqueReference(
                    id = rs.getObject("id", UUID::class.java),
                    name = rs.getString("name"),
                    address = rs.getString("address"),
                    location = Location(rs.getDouble("lat"), rs.getDouble("lon")),
                )
            }.optional()
            .orElse(null)

    /** The cemetery [key]: one that exists (not PLANNED) and is not withdrawn. */
    fun existingCemetery(key: String): CemeteryReference? =
        jdbc
            .sql("SELECT key, name FROM cemetery WHERE key = :key AND status = 'EXISTING' AND withdrawn_at IS NULL")
            .param("key", key)
            .query { rs, _ -> CemeteryReference(rs.getString("key"), rs.getString("name")) }
            .optional()
            .orElse(null)

    /**
     * Inserts a published announcement and returns its id, or null when its short id is already taken: the caller draws
     * another. A row that a rule of the database refuses is reported on the field of the request it comes from, without
     * any value (ADR 0003, point 1); any other refusal is unexpected, and its exception carries no value of the row
     * (logServerErrorDetail=false): the API answers 500 without detail.
     */
    fun insert(announcement: NewAnnouncement): UUID? {
        val draft = announcement.draft
        return try {
            jdbc
                .sql(
                    """
                    INSERT INTO announcement (short_id, organization_id, organization_type, publisher_id, mosque_id, created_at,
                                              prayer_date, prayer, estimated_time, burial_kind, burial_cemetery_key,
                                              repatriation_country, ceremony_language, gender, consent_name, consent_text_version,
                                              deceased_display, status, published_at, withdrawal_token_hash)
                    VALUES (:shortId, :organizationId, :organizationType, :publisherId, :mosqueId, :now, :prayerDate, :prayer,
                            :estimatedTime, :burialKind, :cemeteryKey, :country, :ceremonyLanguage, :gender, :consentName,
                            :consentTextVersion, :deceasedDisplay, 'PUBLISHED', :now, :tokenHash)
                    ON CONFLICT ON CONSTRAINT announcement_short_id_key DO NOTHING
                    RETURNING id
                    """,
                ).param("shortId", announcement.shortId)
                .param("organizationId", announcement.organization.id)
                .param("organizationType", announcement.organization.type.name)
                .param("publisherId", draft.publisherId)
                .param("mosqueId", draft.mosque.id)
                .param("now", announcement.publishedAt.atOffset(ZoneOffset.UTC))
                .param("prayerDate", draft.prayerDate)
                .param("prayer", draft.prayer.name)
                .param("estimatedTime", draft.estimatedTime)
                .param("burialKind", draft.burial.kind.name)
                .param("cemeteryKey", draft.burial.cemetery?.key)
                .param("country", draft.burial.country)
                .param("ceremonyLanguage", draft.ceremonyLanguage)
                .param("gender", draft.gender.name)
                .param("consentName", draft.consentName)
                .param("consentTextVersion", draft.consentTextVersion)
                .param("deceasedDisplay", draft.deceasedName)
                .param("tokenHash", announcement.withdrawalTokenHash)
                .query(UUID::class.java)
                .optional()
                .orElse(null)
        } catch (exception: DataIntegrityViolationException) {
            val constraint = violatedConstraint(exception)
            // A name refused by the guard of the non-production environments in an environment labelled as one of them:
            // either a real name typed in a test environment, or a production labelled wrong (M2-16 spec, section 3.2).
            if (constraint == NonProductionNameGuard.CONSTRAINT) {
                log.error("Non-production name guard refused a name: check JANAZA_ENVIRONMENT")
            }
            throw CONSTRAINT_ERRORS[constraint]?.let { InvalidParameterException(listOf(it)) } ?: exception
        }
    }

    /** The announcement [id], with the names of its organization, its mosque and its cemetery. */
    fun find(id: UUID): AnnouncementRecord? =
        jdbc
            .sql(
                """
                SELECT a.id, a.short_id, a.status, a.organization_id, a.organization_type, o.name AS organization_name,
                       a.publisher_id, a.mosque_id, m.name AS mosque_name, m.address AS mosque_address, a.prayer_date, a.prayer,
                       a.estimated_time, a.gender, a.burial_kind, a.burial_cemetery_key, c.name AS cemetery_name,
                       a.repatriation_country, a.ceremony_language, a.consent_name, a.consent_text_version, a.deceased_display,
                       a.created_at, a.published_at, a.corrected_at, a.reviewed_at, a.withdrawn_at, a.withdrawn_by,
                       a.name_expires_at, a.expires_at, a.purged_at
                FROM announcement a
                JOIN organization o ON o.id = a.organization_id
                JOIN organization m ON m.id = a.mosque_id
                LEFT JOIN cemetery c ON c.key = a.burial_cemetery_key
                WHERE a.id = :id
                """,
            ).param("id", id)
            .query { rs, _ -> record(rs) }
            .optional()
            .orElse(null)

    private fun record(rs: ResultSet): AnnouncementRecord =
        AnnouncementRecord(
            id = rs.getObject("id", UUID::class.java),
            shortId = rs.getString("short_id"),
            status = AnnouncementStatus.valueOf(rs.getString("status")),
            organization =
                PublisherOrganization(
                    id = rs.getObject("organization_id", UUID::class.java),
                    type = PublisherOrganizationType.valueOf(rs.getString("organization_type")),
                    name = rs.getString("organization_name"),
                ),
            publisherId = rs.getObject("publisher_id", UUID::class.java),
            mosque =
                AnnouncementMosqueRecord(
                    id = rs.getObject("mosque_id", UUID::class.java),
                    name = rs.getString("mosque_name"),
                    address = rs.getString("mosque_address"),
                ),
            prayerDate = rs.getObject("prayer_date", LocalDate::class.java),
            prayer = Prayer.valueOf(rs.getString("prayer")),
            estimatedTime = rs.getObject("estimated_time", LocalTime::class.java),
            // NULL once purged (announcement_purged_row).
            gender = rs.getString("gender")?.let(Gender::valueOf),
            burialKind = BurialKind.valueOf(rs.getString("burial_kind")),
            cemetery = rs.getString("burial_cemetery_key")?.let { CemeteryReference(it, rs.getString("cemetery_name")) },
            repatriationCountry = rs.getString("repatriation_country"),
            ceremonyLanguage = rs.getString("ceremony_language"),
            consentName = rs.getBoolean("consent_name"),
            consentTextVersion = rs.getString("consent_text_version"),
            deceasedDisplay = rs.getString("deceased_display"),
            createdAt = rs.instant("created_at"),
            publishedAt = rs.nullableInstant("published_at"),
            correctedAt = rs.nullableInstant("corrected_at"),
            reviewedAt = rs.nullableInstant("reviewed_at"),
            withdrawnAt = rs.nullableInstant("withdrawn_at"),
            withdrawnBy = rs.getString("withdrawn_by")?.let(WithdrawnBy::valueOf),
            nameExpiresAt = rs.instant("name_expires_at"),
            expiresAt = rs.instant("expires_at"),
            purgedAt = rs.nullableInstant("purged_at"),
        )

    private fun ResultSet.instant(column: String): Instant = getObject(column, OffsetDateTime::class.java).toInstant()

    private fun ResultSet.nullableInstant(column: String): Instant? = getObject(column, OffsetDateTime::class.java)?.toInstant()
}

private val log = LoggerFactory.getLogger(AnnouncementRepository::class.java)

/**
 * The rules of V10 (and of the guard of db/nonprod) that a valid request could still break, by the field of the request
 * they come from: a race with the directory, the clock at midnight, or a name the guard refuses. The other rules are
 * checked by the API first.
 */
private val CONSTRAINT_ERRORS: Map<String?, ParameterError> =
    mapOf(
        NonProductionNameGuard.CONSTRAINT to
            ParameterError("deceasedName", "outside production, a name must start with \"${DeceasedNames.FICTITIOUS_MARKER}\""),
        "announcement_name_format" to ParameterError("deceasedName", DeceasedNames.FORMAT_MESSAGE),
        "announcement_name_needs_consent" to ParameterError("deceasedName", "requires consentName"),
        "announcement_prayer_date_bound" to ParameterError("prayerDate", "must be within the next 10 days"),
        "announcement_jumua_on_friday" to ParameterError("prayer", "JUMUA is only on Fridays"),
        "announcement_mosque_fkey" to ParameterError("mosqueId", "unknown mosque"),
        "announcement_organization_fkey" to ParameterError("organizationId", "not a publisher of this organization"),
        "announcement_burial_cemetery_key_fkey" to ParameterError("burial.cemeteryKey", "unknown cemetery"),
    )
