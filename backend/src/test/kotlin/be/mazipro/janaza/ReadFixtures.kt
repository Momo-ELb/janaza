package be.mazipro.janaza

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.simple.JdbcClient
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

// The states of an announcement that the tests of M2-21 read, written in SQL as the transitions would leave them, with
// obviously fictitious names only. Every value is a bound parameter.

/** Withdraws the announcement [id] at [at] by the team, purged at once as AnnouncementTransitions.withdraw leaves it. */
fun JdbcTemplate.withdrawInSql(
    id: UUID,
    at: Instant = TEST_NOW,
) {
    JdbcClient
        .create(this)
        .sql(
            """
            UPDATE announcement SET status = 'WITHDRAWN', withdrawn_at = :at, withdrawn_by = 'TEAM', purged_at = :at,
                   deceased_display = NULL, gender = NULL, estimated_time = NULL, withdrawal_token_hash = NULL,
                   burial_cemetery_key = NULL, repatriation_country = NULL, ceremony_language = NULL
            WHERE id = :id
            """,
        ).param("id", id)
        .param("at", at.atOffset(ZoneOffset.UTC))
        .update()
}

/** Expires the announcement [id] at [at], purged as the hourly job leaves it (M2-20). */
fun JdbcTemplate.expireInSql(
    id: UUID,
    at: Instant = TEST_NOW,
) {
    JdbcClient
        .create(this)
        .sql(
            """
            UPDATE announcement SET status = 'EXPIRED', purged_at = :at, deceased_display = NULL, gender = NULL,
                   estimated_time = NULL, withdrawal_token_hash = NULL, burial_cemetery_key = NULL, repatriation_country = NULL,
                   ceremony_language = NULL
            WHERE id = :id
            """,
        ).param("id", id)
        .param("at", at.atOffset(ZoneOffset.UTC))
        .update()
}

/** Inserts a DRAFT announcement of the mosque [mosqueId] (no route creates one in V1); returns its id. */
fun JdbcTemplate.insertDraftAnnouncement(
    mosqueId: UUID,
    shortId: String,
    prayerDate: LocalDate = LocalDate.of(2026, 11, 3),
): UUID =
    JdbcClient
        .create(this)
        .sql(
            """
            INSERT INTO announcement (short_id, organization_id, organization_type, mosque_id, created_at, prayer_date, prayer,
                                      burial_kind, gender, status)
            VALUES (:shortId, :mosqueId, 'MOSQUE', :mosqueId, :createdAt, :prayerDate, 'DHUHR', 'UNKNOWN', 'MALE', 'DRAFT')
            RETURNING id
            """,
        ).param("shortId", shortId)
        .param("mosqueId", mosqueId)
        .param("createdAt", TEST_NOW.atOffset(ZoneOffset.UTC))
        .param("prayerDate", prayerDate)
        .query(UUID::class.java)
        .single()
