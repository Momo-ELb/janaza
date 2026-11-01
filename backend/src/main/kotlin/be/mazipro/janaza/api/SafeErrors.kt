package be.mazipro.janaza.api

import org.postgresql.util.PSQLException
import java.sql.SQLException

// What a log may say about an unexpected exception (ADR 0003, point 1; R4): the classes of the exception and of its
// causes, the SQLSTATE and the violated constraint when the database refused something, and where in the backend it was
// thrown. Never a message: a constraint violation, a parser or a converter may quote the values it refused, a name or
// a free-text comment included.

private const val MAX_CAUSES = 10
private const val BACKEND_PACKAGE = "be.mazipro.janaza."

/** A description of [exception] without any value: `classes, SQLState 23514, constraint report_comment_check, at ...`. */
fun describeSafely(exception: Throwable): String {
    val chain = generateSequence(exception) { it.cause }.take(MAX_CAUSES).toList()
    val sqlState = chain.filterIsInstance<SQLException>().firstNotNullOfOrNull { it.sqlState }
    val constraint = violatedConstraint(exception)
    val at =
        chain
            .flatMap { it.stackTrace.asList() }
            .firstOrNull { it.className.startsWith(BACKEND_PACKAGE) }
            ?.let { "${it.className}.${it.methodName}(${it.fileName}:${it.lineNumber})" }
    return listOfNotNull(
        chain.joinToString(" caused by ") { it.javaClass.name },
        sqlState?.let { "SQLState $it" },
        constraint?.let { "constraint $it" },
        at?.let { "at $it" },
    ).joinToString(", ")
}

/** The constraint that the database names in [exception] or one of its causes, if any: a name, never a value. */
fun violatedConstraint(exception: Throwable): String? =
    generateSequence(exception) { it.cause }
        .take(MAX_CAUSES)
        .filterIsInstance<PSQLException>()
        .firstNotNullOfOrNull { it.serverErrorMessage?.constraint }
