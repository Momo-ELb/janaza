package be.mazipro.janaza.retention

import be.mazipro.janaza.BRUSSELS
import be.mazipro.janaza.announcement.lifecycle.SecureShortIdGenerator
import be.mazipro.janaza.announcement.lifecycle.WithdrawalToken
import be.mazipro.janaza.announcement.rules.ConsentText
import be.mazipro.janaza.insertCemetery
import be.mazipro.janaza.insertOrganization
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.simple.JdbcClient
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.util.UUID

// Rows of the tests of the hourly job (M2-20 spec, section 10), written in SQL and committed, since the job runs its own
// transactions; removed before and after each test. Obviously fictitious names only; every value is a bound parameter.

/** The comment of the reports of these tests: a marker that must never reach a log, nor survive its deadline. */
const val COMMENT_MARKER = "Fictif-Commentaire-Secret"

/** A consented name of these tests. */
const val DECEASED_NAME = "Fictif Rétention-Secret"

const val CEMETERY_KEY = "cimetiere-fictif-retention"

/** The rows of a retention test, around its own mosque. */
class RetentionRows(
    private val jdbc: JdbcTemplate,
) {
    private val client = JdbcClient.create(jdbc)
    private val shortIds = SecureShortIdGenerator()

    /** The mosque of the announcements and of the directory reports. */
    val mosque: UUID by lazy { jdbc.insertOrganization(MOSQUE) }

    /**
     * Inserts an announcement of [mosque] for [prayerDate], created the day before at noon in Brussels: PUBLISHED (or
     * DRAFT, which only SQL writes), with every detail the purge erases, a consented [name] if any, and a cemetery
     * ([cemetery]) or a repatriation; returns its id.
     */
    fun announcement(
        prayerDate: LocalDate,
        name: String? = null,
        status: String = "PUBLISHED",
        publisher: UUID? = null,
        cemetery: Boolean = false,
    ): UUID {
        val createdAt = createdAt(prayerDate)
        return client
            .sql(
                """
                INSERT INTO announcement (short_id, organization_id, organization_type, publisher_id, mosque_id, created_at,
                                          prayer_date, prayer, estimated_time, burial_kind, burial_cemetery_key,
                                          repatriation_country, ceremony_language, gender, consent_name, consent_text_version,
                                          deceased_display, status, published_at, withdrawal_token_hash)
                VALUES (:shortId, :mosque, 'MOSQUE', :publisher, :mosque, :createdAt, :prayerDate, 'DHUHR', :time, :burialKind,
                        :cemetery, :country, 'ar', 'FEMALE', :consent, :consentVersion, :name, :status, :publishedAt, :tokenHash)
                RETURNING id
                """,
            ).param("shortId", shortIds.next())
            .param("mosque", mosque)
            .param("publisher", publisher)
            .param("createdAt", createdAt.atOffset(ZoneOffset.UTC))
            .param("prayerDate", prayerDate)
            .param("time", LocalTime.of(13, 30))
            .param("burialKind", if (cemetery) "CEMETERY" else "REPATRIATION")
            .param("cemetery", if (cemetery) cemeteryKey else null)
            .param("country", if (cemetery) null else "MA")
            .param("consent", name != null)
            .param("consentVersion", name?.let { ConsentText.CURRENT_VERSION })
            .param("name", name)
            .param("status", status)
            .param("publishedAt", createdAt.atOffset(ZoneOffset.UTC).takeIf { status == "PUBLISHED" })
            .param("tokenHash", WithdrawalToken.issue().hash)
            .query { rs, _ -> rs.getObject("id", UUID::class.java) }
            .single()
    }

    /** Inserts [count] anonymous PUBLISHED announcements of [mosque] for [prayerDate]; returns their ids. */
    fun announcements(
        count: Int,
        prayerDate: LocalDate,
    ): List<UUID> =
        client
            .sql(
                """
                INSERT INTO announcement (short_id, organization_id, organization_type, mosque_id, created_at, prayer_date,
                                          prayer, burial_kind, gender, status, published_at, withdrawal_token_hash)
                SELECT 'R' || lpad(CAST(i AS text), 9, '0'), :mosque, 'MOSQUE', :mosque, :createdAt, :prayerDate, 'ASR',
                       'UNKNOWN', 'MALE', 'PUBLISHED', :createdAt, md5(:salt || i) || md5(i || :salt)
                FROM generate_series(1, :count) AS i
                RETURNING id
                """,
            ).param("mosque", mosque)
            .param("createdAt", createdAt(prayerDate).atOffset(ZoneOffset.UTC))
            .param("prayerDate", prayerDate)
            .param("salt", UUID.randomUUID().toString())
            .param("count", count)
            .query { rs, _ -> rs.getObject("id", UUID::class.java) }
            .list()

    /** Inserts an announcement already purged, as a withdrawal or the expiry leaves it; returns its id. */
    fun purgedAnnouncement(
        prayerDate: LocalDate,
        status: String = "EXPIRED",
        publisher: UUID? = null,
    ): UUID {
        val createdAt = createdAt(prayerDate).atOffset(ZoneOffset.UTC)
        return client
            .sql(
                """
                INSERT INTO announcement (short_id, organization_id, organization_type, publisher_id, mosque_id, created_at,
                                          prayer_date, prayer, burial_kind, consent_name, consent_text_version, status,
                                          published_at, withdrawn_at, withdrawn_by, purged_at)
                VALUES (:shortId, :mosque, 'MOSQUE', :publisher, :mosque, :createdAt, :prayerDate, 'DHUHR', 'REPATRIATION', true,
                        :consentVersion, :status, :createdAt, :withdrawnAt, :withdrawnBy, :purgedAt)
                RETURNING id
                """,
            ).param("shortId", shortIds.next())
            .param("mosque", mosque)
            .param("publisher", publisher)
            .param("createdAt", createdAt)
            .param("prayerDate", prayerDate)
            .param("consentVersion", ConsentText.CURRENT_VERSION)
            .param("status", status)
            .param("withdrawnAt", createdAt.plusHours(1).takeIf { status == "WITHDRAWN" })
            .param("withdrawnBy", "RELATIVE".takeIf { status == "WITHDRAWN" })
            .param("purgedAt", createdAt.plusHours(1))
            .query { rs, _ -> rs.getObject("id", UUID::class.java) }
            .single()
    }

    /**
     * Inserts a report on [announcement], until its expires_at, created an hour after the announcement or at [createdAt]
     * (before its expires_at: a report never outlives its announcement, report_announcement_deadline). Returns its id.
     */
    fun announcementReport(
        announcement: UUID,
        comment: String? = COMMENT_MARKER,
        type: String = "WRONG_INFO",
        createdAt: Instant? = null,
    ): UUID =
        client
            .sql(
                """
                INSERT INTO report (announcement_id, type, comment, created_at, expires_at)
                SELECT id, :type, :comment, coalesce(CAST(:createdAt AS timestamptz), created_at + interval '1 hour'), expires_at
                FROM announcement WHERE id = :announcement
                RETURNING id
                """,
            ).param("announcement", announcement)
            .param("type", type)
            .param("comment", comment)
            .param("createdAt", createdAt?.atOffset(ZoneOffset.UTC))
            .query { rs, _ -> rs.getObject("id", UUID::class.java) }
            .single()

    /** Inserts a report on [mosque] created at [createdAt], until 90 days later, decided at [reviewedAt] if given. */
    fun directoryReport(
        createdAt: Instant,
        reviewedAt: Instant? = null,
        comment: String? = COMMENT_MARKER,
    ): UUID =
        client
            .sql(
                """
                INSERT INTO report (organization_id, type, comment, status, created_at, reviewed_at, expires_at)
                VALUES (:mosque, 'OTHER', :comment, :status, :createdAt, :reviewedAt, :expiresAt)
                RETURNING id
                """,
            ).param("mosque", mosque)
            .param("comment", comment)
            .param("status", if (reviewedAt == null) "PENDING" else "ACCEPTED")
            .param("createdAt", createdAt.atOffset(ZoneOffset.UTC))
            .param("reviewedAt", reviewedAt?.atOffset(ZoneOffset.UTC))
            .param("expiresAt", createdAt.plus(REPORT_DAYS).atOffset(ZoneOffset.UTC))
            .query { rs, _ -> rs.getObject("id", UUID::class.java) }
            .single()

    /**
     * Inserts an internal notification on [announcement] created at [createdAt]: for the team, or for [organization] if
     * given; about [report] if given (ANNOUNCEMENT_REPORTED), a withdrawal otherwise. Returns its id.
     */
    fun notification(
        announcement: UUID,
        createdAt: Instant,
        report: UUID? = null,
        organization: UUID? = null,
    ): UUID =
        client
            .sql(
                """
                INSERT INTO internal_notification (audience, organization_id, kind, announcement_id, report_id, created_at)
                VALUES (:audience, :organization, :kind, :announcement, :report, :createdAt)
                RETURNING id
                """,
            ).param("audience", if (organization == null) "TEAM" else "ORGANIZATION")
            .param("organization", organization)
            .param("kind", if (report == null) "ANNOUNCEMENT_WITHDRAWN" else "ANNOUNCEMENT_REPORTED")
            .param("announcement", announcement)
            .param("report", report)
            .param("createdAt", createdAt.atOffset(ZoneOffset.UTC))
            .query { rs, _ -> rs.getObject("id", UUID::class.java) }
            .single()

    /** A column of the row [id] of [table], or null. */
    fun <T : Any> column(
        table: String,
        column: String,
        id: UUID,
        type: Class<T>,
    ): T? =
        client
            .sql("SELECT $column FROM $table WHERE id = :id")
            .param("id", id)
            .query { rs, _ -> rs.getObject(column, type) }
            .optional()
            .orElse(null)

    /** True when [column] of the row [id] of [table] is NULL. */
    fun isNull(
        table: String,
        column: String,
        id: UUID,
    ): Boolean =
        client
            .sql("SELECT $column IS NULL FROM $table WHERE id = :id")
            .param("id", id)
            .query(Boolean::class.java)
            .single()

    /** True when the row [id] of [table] exists. */
    fun exists(
        table: String,
        id: UUID,
    ): Boolean =
        client
            .sql("SELECT EXISTS (SELECT FROM $table WHERE id = :id)")
            .param("id", id)
            .query(Boolean::class.java)
            .single()

    /** The audit rows of [targets]: action, actor kind and changed fields, at their time. */
    fun audit(vararg targets: UUID): List<AuditRow> =
        client
            .sql(
                """
                SELECT action, actor_kind, array_to_string(changed_fields, ',') AS fields, occurred_at, target_id FROM audit_log
                WHERE target_id = ANY (CAST(:targets AS uuid[])) ORDER BY occurred_at, action, target_id
                """,
            ).param("targets", targets.joinToString(",", "{", "}"))
            .query { rs, _ ->
                AuditRow(
                    rs.getString("action"),
                    rs.getString("actor_kind"),
                    rs.getString("fields"),
                    rs.getObject("occurred_at", java.time.OffsetDateTime::class.java).toInstant(),
                    rs.getObject("target_id", UUID::class.java),
                )
            }.list()

    /**
     * Runs [work] while a test trigger refuses the purge of the announcements [refused] (pre-mortem 3), with a message that
     * quotes the comment marker, as a database error could quote a row; then removes the trigger.
     */
    fun <T> refusingPurgeOf(
        refused: Collection<UUID>,
        work: () -> T,
    ): T {
        jdbc.execute("CREATE TABLE retention_test_refused (id uuid PRIMARY KEY)")
        try {
            refused.forEach { jdbc.update("INSERT INTO retention_test_refused (id) VALUES (?)", it) }
            jdbc.execute(
                """
                CREATE FUNCTION retention_test_refuse() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    IF NEW.purged_at IS NOT NULL AND EXISTS (SELECT FROM retention_test_refused WHERE id = NEW.id) THEN
                        RAISE EXCEPTION '$COMMENT_MARKER refused by the test' USING ERRCODE = 'check_violation', TABLE = 'announcement';
                    END IF;
                    RETURN NEW;
                END
                $$
                """,
            )
            jdbc.execute(
                "CREATE TRIGGER retention_test_refuse BEFORE UPDATE ON announcement FOR EACH ROW EXECUTE FUNCTION retention_test_refuse()",
            )
            return work()
        } finally {
            jdbc.execute("DROP TRIGGER IF EXISTS retention_test_refuse ON announcement")
            jdbc.execute("DROP FUNCTION IF EXISTS retention_test_refuse()")
            jdbc.execute("DROP TABLE retention_test_refused")
        }
    }

    /** Removes every row the job could see: the shared database is as Flyway left it, but the audit rows (kept 12 months). */
    fun clean() {
        jdbc.update("DELETE FROM internal_notification")
        jdbc.update("DELETE FROM report")
        jdbc.update("DELETE FROM announcement")
        jdbc.update("DELETE FROM publisher")
        jdbc.update("DELETE FROM account WHERE firebase_uid LIKE 'test-uid-retention%'")
        jdbc.update("DELETE FROM cemetery WHERE key = ?", CEMETERY_KEY)
        jdbc.update("DELETE FROM organization WHERE name LIKE 'Fictif Rétention%'")
    }

    /** A cemetery of the directory, managed by an intercommunale, created once per test. */
    private val cemeteryKey: String by lazy {
        jdbc.insertOrganization("Fictif Rétention Intercommunale", type = "INTERCOMMUNALE", commune = null, contentKey = INTERCOMMUNALE_KEY)
        jdbc.insertCemetery(CEMETERY_KEY, "Fictif Rétention Cimetière", INTERCOMMUNALE_KEY)
        CEMETERY_KEY
    }

    private fun createdAt(prayerDate: LocalDate): Instant =
        prayerDate
            .minusDays(1)
            .atTime(12, 0)
            .atZone(BRUSSELS)
            .toInstant()

    private companion object {
        const val MOSQUE = "Fictif Rétention Mosquée"
        const val INTERCOMMUNALE_KEY = "intercommunale-fictif-retention"
        val REPORT_DAYS: java.time.Duration = java.time.Duration.ofDays(90)
    }
}

/** An audit row, without anything else than names and ids. */
data class AuditRow(
    val action: String,
    val actorKind: String,
    val fields: String,
    val occurredAt: Instant,
    val targetId: UUID,
)
