package be.mazipro.janaza.content.export

import be.mazipro.janaza.BRUSSELS
import be.mazipro.janaza.content.Authority
import be.mazipro.janaza.content.Cemetery
import be.mazipro.janaza.content.Checklist
import be.mazipro.janaza.content.Consulate
import be.mazipro.janaza.content.ContentDocument
import be.mazipro.janaza.content.ValidationReport
import be.mazipro.janaza.content.rules.brusselsToday
import be.mazipro.janaza.content.validate
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.time.Clock
import java.time.ZonedDateTime
import kotlin.system.exitProcess

// The exportChecklistReview command (sprint 3 spec, part D; ADR 0006, point 4; M1-05, N11), run from backend/ like
// validateContent, on the developer's computer, without network, database nor Spring context:
//   ./gradlew exportChecklistReview
//   ./gradlew exportChecklistReview --args="--content=../content --out=build/review --commit=<sha>"
// It validates the content first, with the code of validateContent: with an error, it prints the problems and writes
// nothing (exit code 1). Then one self-contained HTML page per checklist, <out>/<file>-<16 first hex digits of the
// SHA-256 of the file>.html, to send to the partners, who print it or save it as a PDF. Exit code 2 for a wrong usage.

const val EXPORT_USAGE =
    "usage: ./gradlew exportChecklistReview --args=\"[--content=../content] [--out=build/review] [--commit=<sha>]\""

/** The length of the fingerprint in a page's file name. */
private const val NAME_HASH_LENGTH = 16

/** A commit as git prints it, abbreviated or not. */
private val COMMIT = Regex("[0-9a-f]{7,40}")

/** Runs the command with [args] at the time of [clock] in Brussels, printing with [out]; returns the exit code. */
fun exportChecklistReview(
    args: List<String>,
    clock: Clock = Clock.systemUTC(),
    out: (String) -> Unit = ::println,
): Int =
    runCatching { exportOptions(args) }
        .mapCatching { options -> options to validate(options.content, brusselsToday(clock)) }
        .fold(
            onSuccess = { (options, report) ->
                report.problems.forEach { out(it.line()) }
                if (report.isValid) {
                    val pages = write(report, options, clock.instant().atZone(BRUSSELS))
                    pages.forEach { out("wrote $it") }
                    out("${count(pages.size, "page")} in ${options.out}")
                    0
                } else {
                    out("${count(report.errors.size, "error")} in the content: no page written")
                    1
                }
            },
            onFailure = { e ->
                // A wrong usage, a missing folder or schema; anything else is a fault of the command itself.
                if (e !is IllegalArgumentException) throw e
                out("error: ${e.message}")
                out(EXPORT_USAGE)
                2
            },
        )

private class ExportOptions(
    val content: Path,
    val out: Path,
    val commit: String?,
)

/** The options given by [args]; an [IllegalArgumentException] says why they are wrong, without quoting an unknown one. */
private fun exportOptions(args: List<String>): ExportOptions {
    var content = "../content"
    var out = "build/review"
    var commit: String? = null
    args.forEach { arg ->
        when {
            arg.startsWith("--content=") -> content = arg.removePrefix("--content=")
            arg.startsWith("--out=") -> out = arg.removePrefix("--out=")
            arg.startsWith("--commit=") -> commit = arg.removePrefix("--commit=")
            else -> throw IllegalArgumentException("unknown argument")
        }
    }
    require(Files.isDirectory(Path.of(content))) { "$content is not a folder" }
    require(!Files.exists(Path.of(out)) || Files.isDirectory(Path.of(out))) { "$out is not a folder" }
    commit?.let { require(COMMIT.matches(it)) { "--commit must be a commit hash: 7 to 40 hexadecimal digits in lower case" } }
    return ExportOptions(Path.of(content), Path.of(out), commit)
}

/** Writes the page of each checklist of [report], valid content, generated at [now]; returns the files written. */
private fun write(
    report: ValidationReport,
    options: ExportOptions,
    now: ZonedDateTime,
): List<Path> {
    val names = directoryNames(report.documents)
    Files.createDirectories(options.out)
    return report.documents.mapNotNull { document ->
        (document.entry as? Checklist)?.let { checklist ->
            val sha256 = sha256(document.file.bytes)
            val page = reviewPage(checklist, ReviewContext(document.file.path, sha256, now, options.commit, names))
            options.out.resolve("${document.file.stem}-${sha256.take(NAME_HASH_LENGTH)}.html").also { Files.writeString(it, page) }
        }
    }
}

/** The official French name of each directory entry, by key (its file name). */
private fun directoryNames(documents: List<ContentDocument>): Map<String, String> =
    documents
        .mapNotNull { document ->
            when (val entry = document.entry) {
                is Cemetery -> entry.name.fr
                is Consulate -> entry.name.fr
                is Authority -> entry.name.fr
                is Checklist -> null
            }?.let { document.file.stem to it }
        }.toMap()

private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

private fun count(
    n: Int,
    noun: String,
): String = "$n $noun${if (n == 1) "" else "s"}"

fun main(args: Array<String>) {
    exitProcess(exportChecklistReview(args.toList()))
}
