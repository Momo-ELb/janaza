package be.mazipro.janaza

import be.mazipro.janaza.announcement.lifecycle.WithdrawalToken
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.simple.JdbcClient
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.util.UUID

// Announcements written in SQL by the tests of M2-18 and M2-19, with obviously fictitious names only. Every value is a
// bound parameter.

/** The withdrawal token of the announcements of the fixtures, unless a test gives its own: only its hash is stored. */
const val FIXTURE_WITHDRAWAL_TOKEN = "Fictif0Token0Retrait00"

/** The comment marker of the reports of the fixtures, as in ReportLogsTests: it must never reach a log nor a notification. */
const val SECRET_COMMENT = "Fictif-Commentaire-Secret"

/**
 * Inserts a PUBLISHED announcement of the organization [organizationId] for the prayer of [mosqueId] (the organization by
 * default), created at [createdAt]; returns its id. Named when [deceasedDisplay] is given, with the consent. Its
 * withdrawal link is [token]. The deadlines are computed by the database from [prayerDate].
 */
@Suppress("LongParameterList") // One parameter per column a test may set; all have a default.
fun JdbcTemplate.insertAnnouncement(
    organizationId: UUID,
    publisherId: UUID?,
    shortId: String,
    organizationType: String = "MOSQUE",
    mosqueId: UUID = organizationId,
    prayerDate: LocalDate = LocalDate.of(2026, 11, 3),
    prayer: String = "DHUHR",
    estimatedTime: LocalTime? = null,
    gender: String = "MALE",
    burialKind: String = "UNKNOWN",
    cemeteryKey: String? = null,
    country: String? = null,
    ceremonyLanguage: String? = null,
    deceasedDisplay: String? = null,
    createdAt: Instant = TEST_NOW,
    reviewedAt: Instant? = null,
    token: String = FIXTURE_WITHDRAWAL_TOKEN,
): UUID =
    JdbcClient
        .create(this)
        .sql(
            """
            INSERT INTO announcement (short_id, organization_id, organization_type, publisher_id, mosque_id, created_at,
                                      prayer_date, prayer, estimated_time, burial_kind, burial_cemetery_key,
                                      repatriation_country, ceremony_language, gender, consent_name, consent_text_version,
                                      deceased_display, status, published_at, reviewed_at, withdrawal_token_hash)
            VALUES (:shortId, :organizationId, :organizationType, :publisherId, :mosqueId, :createdAt, :prayerDate, :prayer,
                    :estimatedTime, :burialKind, :cemeteryKey, :country, :ceremonyLanguage, :gender, :consent,
                    :consentVersion, :name, 'PUBLISHED', :createdAt, :reviewedAt, :tokenHash)
            RETURNING id
            """,
        ).param("shortId", shortId)
        .param("organizationId", organizationId)
        .param("organizationType", organizationType)
        .param("publisherId", publisherId)
        .param("mosqueId", mosqueId)
        .param("createdAt", createdAt.atOffset(ZoneOffset.UTC))
        .param("prayerDate", prayerDate)
        .param("prayer", prayer)
        .param("estimatedTime", estimatedTime)
        .param("burialKind", burialKind)
        .param("cemeteryKey", cemeteryKey)
        .param("country", country)
        .param("ceremonyLanguage", ceremonyLanguage)
        .param("gender", gender)
        .param("consent", deceasedDisplay != null)
        .param("consentVersion", deceasedDisplay?.let { "2026-10-28" })
        .param("name", deceasedDisplay)
        .param("reviewedAt", reviewedAt?.atOffset(ZoneOffset.UTC))
        .param("tokenHash", WithdrawalToken.hash(token))
        .query(UUID::class.java)
        .single()

/** Inserts a report of [type] on the announcement [announcementId], with [comment], due at [expiresAt]; returns its id. */
fun JdbcTemplate.insertAnnouncementReport(
    announcementId: UUID,
    expiresAt: Instant,
    type: String = "WITHDRAWAL_REQUEST",
    comment: String? = SECRET_COMMENT,
): UUID =
    JdbcClient
        .create(this)
        .sql(
            """
            INSERT INTO report (announcement_id, type, comment, created_at, expires_at)
            VALUES (:announcementId, :type, :comment, :createdAt, :expiresAt) RETURNING id
            """,
        ).param("announcementId", announcementId)
        .param("type", type)
        .param("comment", comment)
        .param("createdAt", TEST_NOW.atOffset(ZoneOffset.UTC))
        .param("expiresAt", expiresAt.atOffset(ZoneOffset.UTC))
        .query(UUID::class.java)
        .single()

/** The internal notifications of [announcementId]: audience, organization, kind and report, in the order written. */
fun JdbcTemplate.notifications(announcementId: UUID): List<String> =
    query(
        """
        SELECT audience, organization_id, kind, report_id FROM internal_notification WHERE announcement_id = ?
        ORDER BY created_at, id
        """,
        { rs, _ -> "${rs.getString(1)} ${rs.getObject(2)} ${rs.getString(3)} ${rs.getObject(4)}" },
        announcementId,
    )

/** The audit rows of [target]: actor, actor id, action and the column names, in the order written. */
fun JdbcTemplate.auditOf(target: UUID): List<String> =
    query(
        "SELECT actor_kind, actor_id, action, changed_fields::text FROM audit_log WHERE target_id = ? ORDER BY occurred_at, id",
        { rs, _ -> "${rs.getString(1)} ${rs.getObject(2)} ${rs.getString(3)} ${rs.getString(4)}" },
        target,
    )

/**
 * Runs [block] inside a savepoint of the test's transaction, rolled back if it throws: a statement the database refuses
 * then leaves the transaction usable for the next one.
 */
fun <T> JdbcTemplate.inSavepoint(block: () -> T): T {
    execute("SAVEPOINT refused_statement")
    return try {
        block()
    } catch (exception: RuntimeException) {
        execute("ROLLBACK TO SAVEPOINT refused_statement")
        throw exception
    }
}
