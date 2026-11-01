package be.mazipro.janaza.reference

import org.postgresql.util.PSQLException
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.datasource.SingleConnectionDataSource
import java.sql.Connection
import javax.sql.DataSource
import kotlin.test.fail

/** Which rule of the database refused a row: its SQLSTATE and the constraint, or the column of a NOT NULL. */
data class Refusal(
    val sqlState: String,
    val constraintOrColumn: String,
)

/** SQLSTATE of the violations the reference tables raise. */
object SqlStates {
    const val NOT_NULL = "23502"
    const val FOREIGN_KEY = "23503"
    const val UNIQUE = "23505"
    const val CHECK = "23514"

    /** restrict_violation: what the append-only trigger of audit_log raises (V9). */
    const val RESTRICT = "23001"
}

/**
 * Rows written on one connection whose work is rolled back at the end, so that the tables stay as Flyway left them for
 * the other tests of the shared context. Every value is a bound parameter, written as text and cast to the column type
 * by PostgreSQL (`CAST(:verified_at AS date)`); a column absent from a row takes its default.
 */
class RolledBackSql private constructor(
    private val connection: Connection,
) {
    private val jdbc = JdbcClient.create(SingleConnectionDataSource(connection, true))

    /** Inserts [row] into [table]; the column types come from [types]. */
    fun insert(
        table: String,
        types: Map<String, String>,
        row: Map<String, String?>,
    ) {
        val columns = row.keys.toList()
        val values = columns.joinToString { "CAST(:$it AS ${types.getValue(it)})" }
        jdbc
            .sql("INSERT INTO $table (${columns.joinToString()}) VALUES ($values)")
            .params(row)
            .update()
    }

    /** The rule that refuses [row]; the connection goes back to where it was, so that the test can go on. */
    fun refusal(
        table: String,
        types: Map<String, String>,
        row: Map<String, String?>,
    ): Refusal {
        val savepoint = connection.setSavepoint()
        try {
            insert(table, types, row)
        } catch (e: DataAccessException) {
            connection.rollback(savepoint)
            val cause =
                generateSequence<Throwable>(e) { it.cause }.filterIsInstance<PSQLException>().firstOrNull()
                    ?: throw e
            val message = checkNotNull(cause.serverErrorMessage)
            return Refusal(checkNotNull(cause.sqlState), message.constraint ?: checkNotNull(message.column))
        }
        fail("$table accepted a row that a constraint should refuse")
    }

    /** Runs [work], then puts the connection back to where it was before, whether [work] failed or not. */
    fun <T> withSavepoint(work: () -> T): T {
        val savepoint = connection.setSavepoint()
        try {
            return work()
        } finally {
            connection.rollback(savepoint)
        }
    }

    /** Runs a statement that returns no row (DO, ALTER, SET...), with [params] bound. */
    fun execute(
        sql: String,
        vararg params: Pair<String, Any?>,
    ): Int =
        jdbc
            .sql(sql)
            .params(params.toMap())
            .update()

    fun <T : Any> single(
        sql: String,
        type: Class<T>,
        vararg params: Pair<String, Any?>,
    ): T =
        jdbc
            .sql(sql)
            .params(params.toMap())
            .query(type)
            .single()

    companion object {
        fun <T> rolledBack(
            dataSource: DataSource,
            work: RolledBackSql.() -> T,
        ): T =
            dataSource.connection.use { connection ->
                connection.autoCommit = false
                try {
                    RolledBackSql(connection).work()
                } finally {
                    connection.rollback()
                }
            }
    }
}
