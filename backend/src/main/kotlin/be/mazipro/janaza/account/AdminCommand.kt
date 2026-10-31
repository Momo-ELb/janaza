package be.mazipro.janaza.account

import be.mazipro.janaza.audit.AccountField
import be.mazipro.janaza.audit.AuditAction
import be.mazipro.janaza.audit.AuditActor
import be.mazipro.janaza.audit.AuditLog
import be.mazipro.janaza.audit.AuditTarget
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.datasource.SingleConnectionDataSource
import java.sql.Connection
import java.sql.DriverManager
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Properties
import java.util.UUID
import kotlin.system.exitProcess

// The adminCommand command (M2-15 spec, section 6; ADR 0003, point 3): the only way to set or clear account.is_admin,
// run on the server, never through the API.
//   ./gradlew adminCommand --args="grant <account-id>"     (locally, on the database of infra/)
//   java -Dloader.main=be.mazipro.janaza.account.AdminCommandKt org.springframework.boot.loader.launch.PropertiesLauncher list
//                                                          (in the backend container)
// A plain JDBC connection with the backend's variables: no Spring context, so neither the content import nor the hourly
// job runs. Exit code 0 when done, 1 for an unknown account or one already in that state, 2 for a wrong usage (unknown
// argument, malformed id, missing variable). Never prints a Firebase UID nor an e-mail address.

const val ADMIN_COMMAND_USAGE = "usage: adminCommand grant <account-id> | revoke <account-id> | list"

/** The database variables of the backend (application.yaml), all required. */
private val DATABASE_VARIABLES = listOf("POSTGRES_HOST", "POSTGRES_PORT", "POSTGRES_DB", "POSTGRES_USER", "POSTGRES_PASSWORD")

private const val MAX_PORT = 65_535

private sealed interface AdminAction {
    data class Grant(
        val accountId: UUID,
    ) : AdminAction

    data class Revoke(
        val accountId: UUID,
    ) : AdminAction

    data object ListAdmins : AdminAction
}

/** Runs the command with [args] on the database of [env] at the time of [clock], printing with [out]; returns the exit code. */
fun adminCommand(
    args: List<String>,
    env: Map<String, String> = System.getenv(),
    clock: Clock = Clock.systemUTC(),
    out: (String) -> Unit = ::println,
): Int {
    val parsed = runCatching { action(args) to connectionSettings(env) }
    val (action, settings) =
        parsed.getOrElse { e ->
            // A wrong usage; anything else is a fault of the command itself.
            if (e !is IllegalArgumentException) throw e
            out("error: ${e.message}")
            out(ADMIN_COMMAND_USAGE)
            return 2
        }
    // One transaction: closing the connection before the commit, on an exception, rolls it back.
    return connect(settings).use { connection ->
        connection.autoCommit = false
        run(action, JdbcClient.create(SingleConnectionDataSource(connection, true)), clock.instant(), out).also { connection.commit() }
    }
}

private fun action(args: List<String>): AdminAction =
    when {
        args == listOf("list") -> AdminAction.ListAdmins
        args.size == 2 && args[0] == "grant" -> AdminAction.Grant(accountId(args[1]))
        args.size == 2 && args[0] == "revoke" -> AdminAction.Revoke(accountId(args[1]))
        else -> throw IllegalArgumentException("unknown arguments")
    }

private fun accountId(value: String): UUID =
    runCatching { UUID.fromString(value) }
        .getOrNull()
        ?.takeIf { it.toString() == value.lowercase() }
        ?: throw IllegalArgumentException("the account id is not a UUID")

private class ConnectionSettings(
    val url: String,
    val properties: Properties,
)

private fun connectionSettings(env: Map<String, String>): ConnectionSettings {
    DATABASE_VARIABLES.forEach { require(!env[it].isNullOrEmpty()) { "$it is not set" } }
    val port = env.getValue("POSTGRES_PORT").toIntOrNull()
    require(port != null && port in 1..MAX_PORT) { "POSTGRES_PORT is not a port number" }
    val properties =
        Properties().apply {
            setProperty("user", env.getValue("POSTGRES_USER"))
            setProperty("password", env.getValue("POSTGRES_PASSWORD"))
            // ADR 0003, point 1: a violated constraint does not copy the row into the message of the exception.
            setProperty("logServerErrorDetail", "false")
        }
    return ConnectionSettings("jdbc:postgresql://${env.getValue("POSTGRES_HOST")}:$port/${env.getValue("POSTGRES_DB")}", properties)
}

private fun connect(settings: ConnectionSettings): Connection = DriverManager.getConnection(settings.url, settings.properties)

private fun run(
    action: AdminAction,
    jdbc: JdbcClient,
    now: Instant,
    out: (String) -> Unit,
): Int =
    when (action) {
        is AdminAction.Grant -> {
            setAdmin(jdbc, action.accountId, true, now, out)
        }

        is AdminAction.Revoke -> {
            setAdmin(jdbc, action.accountId, false, now, out)
        }

        AdminAction.ListAdmins -> {
            val admins =
                jdbc
                    .sql("SELECT id, created_at, last_active_on FROM account WHERE is_admin ORDER BY created_at, id")
                    .query { rs, _ ->
                        val createdAt = rs.getObject("created_at", OffsetDateTime::class.java).toInstant()
                        "${rs.getObject("id", UUID::class.java)} created $createdAt, last active on " +
                            rs.getObject("last_active_on", LocalDate::class.java)
                    }.list()
            admins.ifEmpty { listOf("no admin") }.forEach(out)
            0
        }
    }

/** Sets is_admin of [accountId] to [admin], with its audit line, in the transaction of the command. */
private fun setAdmin(
    jdbc: JdbcClient,
    accountId: UUID,
    admin: Boolean,
    now: Instant,
    out: (String) -> Unit,
): Int {
    val current =
        jdbc
            .sql("SELECT is_admin FROM account WHERE id = :id FOR NO KEY UPDATE")
            .param("id", accountId)
            .query { rs, _ -> rs.getBoolean(1) }
            .optional()
            .orElse(null)
    val error =
        when {
            current == null -> "no account has this id"
            current == admin -> if (admin) "the account is already an admin" else "the account is not an admin"
            else -> null
        }
    if (error != null) {
        out("error: $error")
        return 1
    }
    jdbc
        .sql("UPDATE account SET is_admin = :admin, updated_at = :now WHERE id = :id")
        .param("id", accountId)
        .param("admin", admin)
        .param("now", now.atOffset(ZoneOffset.UTC))
        .update()
    val action = if (admin) AuditAction.ADMIN_GRANTED else AuditAction.ADMIN_REVOKED
    AuditLog(jdbc).record(AuditActor.System, action, AuditTarget.account(accountId), setOf(AccountField.IS_ADMIN), now)
    out(if (admin) "$accountId is now an admin" else "$accountId is no longer an admin")
    return 0
}

fun main(args: Array<String>) {
    exitProcess(adminCommand(args.toList()))
}
