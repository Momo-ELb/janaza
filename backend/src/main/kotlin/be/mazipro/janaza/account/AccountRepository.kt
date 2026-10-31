package be.mazipro.janaza.account

import be.mazipro.janaza.BRUSSELS
import be.mazipro.janaza.security.FirebaseUid
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

/** The columns of an account row that the API shows. */
data class AccountRecord(
    val id: UUID,
    val language: AccountLanguage,
    val isAdmin: Boolean,
    val createdAt: Instant,
    val lastActiveOn: LocalDate,
)

/**
 * The only access to the account table (V9), ported from StageKamp (ADR 0001). Accounts are reached through the Firebase UID
 * of the request, never through an id sent by the client: a request reaches its own account only. `is_admin` is only
 * read here: AdminCommand alone writes it (ADR 0003, point 3).
 */
@Repository
class AccountRepository(
    private val jdbc: JdbcClient,
) {
    /**
     * The id of the account of [uid], created on its first request, and marked active today in Brussels. The row stays
     * locked until the transaction ends: the requests of one account run one after the other. Two first requests at once
     * create a single account: the second insert waits for the first, then finds its row.
     */
    fun lockOrCreate(
        uid: FirebaseUid,
        now: Instant,
    ): UUID = lock(uid, now) ?: insert(uid, now, now.atZone(BRUSSELS).toLocalDate())

    /**
     * Like [lockOrCreate], for an account that already exists: null, and nothing written, when [uid] has none. For the
     * requests that need a role, which an account created on the spot cannot hold.
     */
    fun lock(
        uid: FirebaseUid,
        now: Instant,
    ): UUID? {
        val today = now.atZone(BRUSSELS).toLocalDate()
        val account =
            jdbc
                .sql("SELECT id, last_active_on FROM account WHERE firebase_uid = :uid FOR NO KEY UPDATE")
                .param("uid", uid.value)
                .query { rs, _ -> rs.getObject("id", UUID::class.java) to rs.getObject("last_active_on", LocalDate::class.java) }
                .optional()
                .orElse(null) ?: return null
        val (id, lastActiveOn) = account
        // One write a day at most, and not on updated_at, which only follows the changes of the account.
        if (lastActiveOn.isBefore(today)) {
            jdbc
                .sql("UPDATE account SET last_active_on = :today WHERE id = :id")
                .param("id", id)
                .param("today", today)
                .update()
        }
        return id
    }

    fun find(id: UUID): AccountRecord =
        jdbc
            .sql("SELECT id, language, is_admin, created_at, last_active_on FROM account WHERE id = :id")
            .param("id", id)
            .query { rs, _ ->
                AccountRecord(
                    id = rs.getObject("id", UUID::class.java),
                    language = AccountLanguage.valueOf(rs.getString("language")),
                    isAdmin = rs.getBoolean("is_admin"),
                    createdAt = rs.getObject("created_at", OffsetDateTime::class.java).toInstant(),
                    lastActiveOn = rs.getObject("last_active_on", LocalDate::class.java),
                )
            }.single()

    /** True when [uid] has an account with `is_admin`: the role of the admin routes. Creates nothing, writes nothing. */
    fun isAdmin(uid: FirebaseUid): Boolean =
        jdbc
            .sql("SELECT EXISTS (SELECT 1 FROM account WHERE firebase_uid = :uid AND is_admin)")
            .param("uid", uid.value)
            .query { rs, _ -> rs.getBoolean(1) }
            .single()

    // The no-op update makes the insert return the id of a row that a concurrent request inserted first.
    private fun insert(
        uid: FirebaseUid,
        now: Instant,
        today: LocalDate,
    ): UUID =
        jdbc
            .sql(
                """
                INSERT INTO account (firebase_uid, created_at, updated_at, last_active_on) VALUES (:uid, :now, :now, :today)
                ON CONFLICT (firebase_uid) DO UPDATE SET firebase_uid = excluded.firebase_uid
                RETURNING id
                """,
            ).param("uid", uid.value)
            .param("now", now.atOffset(ZoneOffset.UTC))
            .param("today", today)
            .query { rs, _ -> rs.getObject("id", UUID::class.java) }
            .single()
}
