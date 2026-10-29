package be.mazipro.janaza.content

import be.mazipro.janaza.content.rules.brusselsToday
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import kotlin.system.exitProcess

// The validateContent command (M2-11 spec, section 3), run from backend/ like bootRun:
//   ./gradlew validateContent
//   ./gradlew validateContent --args="--content=../content --base=build/base-content"
// One line per problem, sorted by file then location, then a count. Exit code 0 without error (warnings allowed), 1 with
// at least one error, 2 for a wrong usage (unknown argument, missing folder, missing schema).

const val USAGE = "usage: ./gradlew validateContent --args=\"[--content=../content] [--base=<the content folder of the base branch>]\""

/** Runs the command with [args] on the date of [clock] in Brussels, printing with [out]; returns the exit code. */
fun validateContent(
    args: List<String>,
    clock: Clock = Clock.systemUTC(),
    out: (String) -> Unit = ::println,
): Int =
    runCatching { options(args) }
        .mapCatching { validate(it.content, brusselsToday(clock), it.base) }
        .fold(
            onSuccess = { report ->
                report.problems.forEach { out(it.line()) }
                out(
                    "${count(
                        report.errors.size,
                        "error",
                    )}, ${count(report.warnings.size, "warning")} in ${count(report.fileCount, "file")}",
                )
                if (report.isValid) 0 else 1
            },
            onFailure = { e ->
                // A wrong usage, a missing folder or schema; anything else is a fault of the command itself.
                if (e !is IllegalArgumentException) throw e
                out("error: ${e.message}")
                out(USAGE)
                2
            },
        )

private class Options(
    val content: Path,
    val base: Path?,
)

/** The folders given by [args], `../content` by default; an [IllegalArgumentException] says why they are wrong. */
private fun options(args: List<String>): Options {
    var content = "../content"
    var base: String? = null
    args.forEach { arg ->
        when {
            arg.startsWith("--content=") -> content = arg.removePrefix("--content=")
            arg.startsWith("--base=") -> base = arg.removePrefix("--base=")
            else -> throw IllegalArgumentException("unknown argument")
        }
    }
    listOfNotNull(content, base).forEach { require(Files.isDirectory(Path.of(it))) { "$it is not a folder" } }
    return Options(Path.of(content), base?.let { Path.of(it) })
}

private fun count(
    n: Int,
    noun: String,
): String = "$n $noun${if (n == 1) "" else "s"}"

fun main(args: Array<String>) {
    exitProcess(validateContent(args.toList()))
}
