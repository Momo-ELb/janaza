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
import be.mazipro.janaza.audit.AnnouncementField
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
 * A published, live announcement that a report designates by its short id (M2-19 spec, section 10.1), locked: [named]
 * when its name is still shown.
 */
data class ReportableAnnouncement(
    val id: UUID,
    val organizationId: UUID,
    val expiresAt: Instant,
    val named: Boolean,
)

/**
 * The only writer of the announcement table (V10), used by [AnnouncementTransitions] only, and the reads of one row and of
 * the directory rows an announcement refers to. The lists and the pages of M2-21 read the table through
 * AnnouncementReadRepository and AnnouncementFeedRepository, with the columns of [RECORD_SELECT]. Every instant comes from
 * the injected clock: no query uses the database's now().
 */
@Repository
@Suppress("TooManyFunctions") // The single access layer of the table: one function per query.
class AnnouncementRepository(
    private val jdbc: JdbcClient,
) {
    // M2-21: the review of the team (E1).

    /** Records the team's review of the announcement [id] at [now] (E1; M2-21 spec, section 6). */
    fun review(
        id: UUID,
        now: Instant,
    ) {
        jdbc
            .sql("UPDATE announcement SET reviewed_at = :now WHERE id = :id")
            .param("id", id)
            .param("now", now.atOffset(ZoneOffset.UTC))
            .update()
    }

    // M2-18 and M2-19: the reads and the writes of the corrections, the anonymisation, the withdrawals, the withdrawal
    // link and the reports on an announcement. The rows are locked FOR UPDATE by the transition that writes them.

    /** Like [find], with the row locked until the transaction ends: the transitions on one announcement run one by one. */
    fun lock(id: UUID): AnnouncementRecord? =
        jdbc
            .sql("$RECORD_SELECT WHERE a.id = :id FOR UPDATE OF a")
            .param("id", id)
            .query { rs, _ -> announcementRecord(rs) }
            .optional()
            .orElse(null)

    /** The announcement [id], which the caller knows to exist (it holds its lock). */
    fun get(id: UUID): AnnouncementRecord =
        jdbc
            .sql("$RECORD_SELECT WHERE a.id = :id")
            .param("id", id)
            .query { rs, _ -> announcementRecord(rs) }
            .single()

    /** The organization that published the announcement [id] (immutable), if it exists: the scope of a publisher (P6). */
    fun organizationOf(id: UUID): UUID? =
        jdbc
            .sql("SELECT organization_id FROM announcement WHERE id = :id")
            .param("id", id)
            .query(UUID::class.java)
            .optional()
            .orElse(null)

    /** The published announcement whose withdrawal token has the hash [tokenHash], live at [now] (C6). */
    fun liveByWithdrawalToken(
        tokenHash: String,
        now: Instant,
    ): AnnouncementRecord? =
        jdbc
            .sql("$RECORD_SELECT WHERE a.withdrawal_token_hash = :tokenHash AND a.status = 'PUBLISHED' AND :now < a.expires_at")
            .param("tokenHash", tokenHash)
            .param("now", now.atOffset(ZoneOffset.UTC))
            .query { rs, _ -> announcementRecord(rs) }
            .optional()
            .orElse(null)

    /** Like [liveByWithdrawalToken], its id only, with the row locked until the transaction ends. */
    fun lockLiveByWithdrawalToken(
        tokenHash: String,
        now: Instant,
    ): UUID? =
        jdbc
            .sql(
                """
                SELECT id FROM announcement
                WHERE withdrawal_token_hash = :tokenHash AND status = 'PUBLISHED' AND :now < expires_at
                FOR UPDATE
                """,
            ).param("tokenHash", tokenHash)
            .param("now", now.atOffset(ZoneOffset.UTC))
            .query(UUID::class.java)
            .optional()
            .orElse(null)

    /** The published announcement of [shortId], live at [now], locked until the transaction ends (M2-19 spec, 10.1). */
    fun lockReportable(
        shortId: String,
        now: Instant,
    ): ReportableAnnouncement? =
        jdbc
            .sql(
                """
                SELECT id, organization_id, expires_at, (deceased_display IS NOT NULL AND :now < name_expires_at) AS named
                FROM announcement
                WHERE short_id = :shortId AND status = 'PUBLISHED' AND :now < expires_at
                FOR UPDATE
                """,
            ).param("shortId", shortId)
            .param("now", now.atOffset(ZoneOffset.UTC))
            .query { rs, _ ->
                ReportableAnnouncement(
                    id = rs.getObject("id", UUID::class.java),
                    organizationId = rs.getObject("organization_id", UUID::class.java),
                    expiresAt = rs.instant("expires_at"),
                    named = rs.getBoolean("named"),
                )
            }.optional()
            .orElse(null)

    /**
     * By the unique index of the short ids (P9; privacy review of M2-23, M1): null when [shortId] names no published
     * announcement live at [now]; otherwise whether its name is still shown, as [lockReportable] reads it. Without lock.
     */
    fun nameShownIfLive(
        shortId: String,
        now: Instant,
    ): Boolean? =
        jdbc
            .sql(
                """
                SELECT (deceased_display IS NOT NULL AND :now < name_expires_at) AS named FROM announcement
                WHERE short_id = :shortId AND status = 'PUBLISHED' AND :now < expires_at
                """,
            ).param("shortId", shortId)
            .param("now", now.atOffset(ZoneOffset.UTC))
            .query { rs, _ -> rs.getBoolean("named") }
            .optional()
            .orElse(null)

    /**
     * Writes the [columns] of a correction, and corrected_at at [now] (M2-18 spec, section 3). The column names come from
     * the allow-list of [AnnouncementField], every value is a bound parameter. A rule of the database is reported on the
     * field of the body it comes from, like at the publication; any other refusal goes on, its exception without value.
     */
    fun correct(
        id: UUID,
        columns: Map<AnnouncementField, Any?>,
        now: Instant,
    ) {
        val names = columns.keys.toList()
        val assignments = names.mapIndexed { index, field -> "${field.column} = :value$index" } + "corrected_at = :now"
        val statement =
            names.foldIndexed(jdbc.sql("UPDATE announcement SET ${assignments.joinToString()} WHERE id = :id")) { index, sql, field ->
                sql.param("value$index", columns[field])
            }
        try {
            statement
                .param("id", id)
                .param("now", now.atOffset(ZoneOffset.UTC))
                .update()
        } catch (exception: DataIntegrityViolationException) {
            throw refusal(exception)
        }
    }

    /** Erases the name of the announcement [id] and the consent: the trigger of V10 keeps them from coming back. */
    fun anonymise(id: UUID) {
        jdbc
            .sql("UPDATE announcement SET deceased_display = NULL, consent_name = false WHERE id = :id")
            .param("id", id)
            .update()
    }

    /** Withdraws the announcement [id] at [now] and purges it at once (ADR 0003, point 6; M2-18 spec, section 5). */
    fun withdraw(
        id: UUID,
        by: WithdrawnBy,
        now: Instant,
    ) {
        jdbc
            .sql(
                """
                UPDATE announcement
                SET status = 'WITHDRAWN', withdrawn_at = :now, withdrawn_by = :by,
                    deceased_display = NULL, gender = NULL, withdrawal_token_hash = NULL, burial_cemetery_key = NULL,
                    repatriation_country = NULL, ceremony_language = NULL, estimated_time = NULL, purged_at = :now
                WHERE id = :id AND status = 'PUBLISHED' AND :now < expires_at
                """,
            ).param("id", id)
            .param("by", by.name)
            .param("now", now.atOffset(ZoneOffset.UTC))
            .update()
    }

    /** Replaces the hash of the withdrawal token of the announcement [id]: the previous link no longer works (R7). */
    fun replaceWithdrawalToken(
        id: UUID,
        tokenHash: String,
    ) {
        jdbc
            .sql("UPDATE announcement SET withdrawal_token_hash = :tokenHash WHERE id = :id")
            .param("id", id)
            .param("tokenHash", tokenHash)
            .update()
    }

    /**
     * Erases the comments of the reports on the announcement [announcementId] at [now], for a withdrawal or an
     * anonymisation (S1; M2-18 and M2-19 spec, section 9), with [purgeReportCommentsSql]; returns how many reports it
     * purged.
     */
    fun purgeReportComments(
        announcementId: UUID,
        now: Instant,
    ): Int =
        jdbc
            .sql("WITH comments AS (${purgeReportCommentsSql(":announcementId")}) SELECT count(*) FROM comments")
            .param("announcementId", announcementId)
            .param("now", now.atOffset(ZoneOffset.UTC))
            .query(Int::class.java)
            .single()

    /** The exception of a refused correction: the 400 of the field a rule of the database names, or [exception] itself. */
    private fun refusal(exception: DataIntegrityViolationException): RuntimeException {
        val constraint = violatedConstraint(exception)
        if (constraint == NonProductionNameGuard.CONSTRAINT) {
            log.error("Non-production name guard refused a name: check JANAZA_ENVIRONMENT")
        }
        return CONSTRAINT_ERRORS[constraint]?.let { InvalidParameterException(listOf(it)) } ?: exception
    }

    // M2-17.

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
            .sql("$RECORD_SELECT WHERE a.id = :id")
            .param("id", id)
            .query { rs, _ -> announcementRecord(rs) }
            .optional()
            .orElse(null)

    // ---------------------------------------------------------------------------------------------------------------------
    // The hourly job (M2-20 spec, sections 3.1 to 3.3), through AnnouncementTransitions. Each write locks again those of the
    // given rows that are still due (FOR UPDATE SKIP LOCKED: a row an API request holds is left to the next pass), so that
    // the row-by-row retry of a failed batch, in its own transaction, never writes a row that is no longer due.

    /**
     * Ends the names of those of [ids] that still carry one at [now], past their name_expires_at, and purges the comments
     * of their reports (S1): consent_name stays true, as the trace of the consent.
     */
    fun endNames(
        ids: List<UUID>,
        now: Instant,
    ): DeadlineOutcome =
        deadlineWrite(
            """
            WITH due AS (
                SELECT id FROM announcement
                WHERE id = ANY (CAST(:ids AS uuid[])) AND deceased_display IS NOT NULL AND name_expires_at <= :now
                FOR UPDATE SKIP LOCKED
            ), written AS (
                UPDATE announcement a SET deceased_display = NULL FROM due WHERE a.id = due.id RETURNING a.id
            ), comments AS (${purgeReportCommentsSql("SELECT id FROM written")})
            SELECT ARRAY(SELECT id FROM written) AS ids, (SELECT count(*) FROM comments) AS report_comments
            """,
            ids,
            now,
        )

    /**
     * Expires and purges those of [ids] that are not purged and past their expires_at at [now] (C5; ADR 0003, point 6):
     * DRAFT or PUBLISHED becomes EXPIRED, the columns of announcement_purged_row become NULL (R21), purged_at is set, and
     * the comments of their reports are purged (S1).
     */
    fun expire(
        ids: List<UUID>,
        now: Instant,
    ): DeadlineOutcome =
        deadlineWrite(
            """
            WITH due AS (
                SELECT id FROM announcement
                WHERE id = ANY (CAST(:ids AS uuid[])) AND purged_at IS NULL AND expires_at <= :now
                FOR UPDATE SKIP LOCKED
            ), written AS (
                UPDATE announcement a
                SET status = 'EXPIRED', deceased_display = NULL, gender = NULL, withdrawal_token_hash = NULL,
                    burial_cemetery_key = NULL, repatriation_country = NULL, ceremony_language = NULL, estimated_time = NULL,
                    purged_at = :now
                FROM due WHERE a.id = due.id AND a.status IN ('DRAFT', 'PUBLISHED')
                RETURNING a.id
            ), comments AS (${purgeReportCommentsSql("SELECT id FROM written")})
            SELECT ARRAY(SELECT id FROM written) AS ids, (SELECT count(*) FROM comments) AS report_comments
            """,
            ids,
            now,
        )

    /**
     * Deletes those of [ids] that are purged and whose prayer date is on or before [lastPrayerDate] (the private log, kept
     * 12 months after the prayer date; ADR 0003, points 6 and 7). A row that is not purged is never deleted. Its reports go
     * in cascade. Returns the ids deleted.
     */
    fun deletePurged(
        ids: List<UUID>,
        lastPrayerDate: LocalDate,
    ): List<UUID> =
        jdbc
            .sql(
                """
                DELETE FROM announcement
                WHERE id IN (
                    SELECT id FROM announcement
                    WHERE id = ANY (CAST(:ids AS uuid[])) AND purged_at IS NOT NULL AND prayer_date <= :lastPrayerDate
                    FOR UPDATE SKIP LOCKED)
                RETURNING id
                """,
            ).param("ids", uuidArray(ids))
            .param("lastPrayerDate", lastPrayerDate)
            .query { rs, _ -> rs.getObject("id", UUID::class.java) }
            .list()

    private fun deadlineWrite(
        sql: String,
        ids: List<UUID>,
        now: Instant,
    ): DeadlineOutcome =
        jdbc
            .sql(sql)
            .param("ids", uuidArray(ids))
            .param("now", now.atOffset(ZoneOffset.UTC))
            .query { rs, _ ->
                DeadlineOutcome(
                    ids = (rs.getArray("ids").array as Array<*>).filterIsInstance<UUID>(),
                    reportComments = rs.getInt("report_comments"),
                )
            }.single()
}

private val log = LoggerFactory.getLogger(AnnouncementRepository::class.java)

/**
 * S1 (M2-18 and M2-19 spec, section 9; ADR 0003): the one statement that erases the comments of the reports on
 * announcements, at the bound :now, for the three paths of an announcement (a withdrawal or an anonymisation, the end of
 * its name, its expiry). [announcementIds] is an SQL expression of the ids of those announcements, a bound parameter or a
 * subquery, never a value. Returns the ids of the reports purged. A report whose comment is already purged keeps its
 * purged_at. The hourly job's step 4a and the team's decision on a report write their own (M2-20, M2-21).
 */
private fun purgeReportCommentsSql(announcementIds: String): String =
    """
    UPDATE report r SET comment = NULL, purged_at = :now
    WHERE r.announcement_id IN ($announcementIds) AND r.purged_at IS NULL
    RETURNING r.id
    """

/**
 * The columns of an [AnnouncementRecord] (M2-18 to M2-21), with the names of its organization, its mosque (and its
 * position, for the public page) and its cemetery; read by [announcementRecord]. The reads of M2-21 add their own WHERE.
 */
internal const val RECORD_SELECT = """
    SELECT a.id, a.short_id, a.status, a.organization_id, a.organization_type, o.name AS organization_name,
           a.publisher_id, a.mosque_id, m.name AS mosque_name, m.address AS mosque_address,
           ST_Y(m.location::geometry) AS mosque_lat, ST_X(m.location::geometry) AS mosque_lon, a.prayer_date, a.prayer,
           a.estimated_time, a.gender, a.burial_kind, a.burial_cemetery_key, c.name AS cemetery_name,
           a.repatriation_country, a.ceremony_language, a.consent_name, a.consent_text_version, a.deceased_display,
           a.created_at, a.published_at, a.corrected_at, a.reviewed_at, a.withdrawn_at, a.withdrawn_by,
           a.name_expires_at, a.expires_at, a.purged_at
    FROM announcement a
    JOIN organization o ON o.id = a.organization_id
    JOIN organization m ON m.id = a.mosque_id
    LEFT JOIN cemetery c ON c.key = a.burial_cemetery_key
"""

/** The [AnnouncementRecord] of a row of [RECORD_SELECT]. */
internal fun announcementRecord(rs: ResultSet): AnnouncementRecord =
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
                location = Location(rs.getDouble("mosque_lat"), rs.getDouble("mosque_lon")),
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

/**
 * What a deadline of the hourly job wrote (M2-20 spec, sections 3.1 and 3.2): the ids of the announcements, and the number
 * of report comments purged with them.
 */
data class DeadlineOutcome(
    val ids: List<UUID>,
    val reportComments: Int,
)

/** [ids] as a PostgreSQL array literal, bound as one parameter and cast to uuid[]: a UUID holds no character to escape. */
private fun uuidArray(ids: Collection<UUID>): String = ids.joinToString(",", "{", "}")
