package be.mazipro.janaza.content

import be.mazipro.janaza.TEST_NOW
import be.mazipro.janaza.content.CaseFiles.CEMETERY
import be.mazipro.janaza.content.CaseFiles.CHECKLIST
import be.mazipro.janaza.content.CaseFiles.COMMUNE
import be.mazipro.janaza.content.ContentRulesTests.Companion.VALID
import be.mazipro.janaza.content.ContentRulesTests.Companion.WHO_OF_FIRST_STEP
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.time.Clock
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The validateContent command (M2-11 spec, sections 3 and 8.4): its arguments, its output and its exit codes. */
class ValidateContentCommandTests {
    @TempDir
    lateinit var dir: Path

    private val clock = Clock.fixed(TEST_NOW, ZoneOffset.UTC)

    private fun run(vararg args: String): Pair<Int, List<String>> {
        val lines = mutableListOf<String>()
        val code = validateContent(args.toList(), clock) { lines += it }
        return code to lines
    }

    @Test
    fun `exits with 0 and counts the files when the content is valid`() {
        val content = VALID.writeTo(dir.resolve("content"))

        assertEquals(0 to listOf("0 errors, 0 warnings in 6 files"), run("--content=$content"))
    }

    @Test
    fun `exits with 0 with warnings only`() {
        val content = VALID.edit(COMMUNE, "verified_at: 2026-10-28", "verified_at: 2026-08-03").writeTo(dir.resolve("content"))

        assertEquals(
            0 to
                listOf(
                    "warning: content/$COMMUNE: /verified_at: verified 91 days ago, re-verify (E2) [reverify]",
                    "0 errors, 1 warning in 6 files",
                ),
            run("--content=$content"),
        )
    }

    @Test
    fun `exits with 1 and prints one line per problem, sorted by file then location`() {
        val content =
            VALID
                .edit(COMMUNE, "verified_at: 2026-10-28", "verified_at: 2026-05-05")
                .edit(CEMETERY, "shroud: UNKNOWN", "shroud: YES")
                .edit(CHECKLIST, "moment: WITHIN_72H", "moment: NOW")
                .edit(CHECKLIST, "min_eur: 0\n      max_eur: 100", "min_eur: 100\n      max_eur: 50")
                .with("directory/cemeteries/notes.txt", "Fictif")
                .writeTo(dir.resolve("content"))

        assertEquals(
            1 to
                listOf(
                    "content/$CHECKLIST: /steps/0/cost/max_eur: is below min_eur [cost-range]",
                    "content/$CHECKLIST: /steps/2/moment: goes back in time: " +
                        "the moments are NOW, WITHIN_24H, WITHIN_72H, AFTER [step-order]",
                    "warning: content/$COMMUNE: /verified_at: verified 181 days ago: " +
                        "shown to families with a warning, re-verify (N10) [stale]",
                    "content/$CEMETERY: /conditions/shroud: must be one of ALLOWED, NOT_ALLOWED, UNKNOWN [schema]",
                    "content/directory/cemeteries/notes.txt: not an allowed file: " +
                        "checklists/<name>.yaml or directory/<folder>/<key>.yaml [layout]",
                    "4 errors, 1 warning in 7 files",
                ),
            run("--content=$content"),
        )
    }

    @Test
    fun `N7 never prints the phone number that personal-data finds`() {
        val content =
            VALID
                .edit(
                    CHECKLIST,
                    WHO_OF_FIRST_STEP,
                    "fr: Fictif proche qui appelle le 0475 12 34 56.",
                ).writeTo(dir.resolve("content"))

        val (code, lines) = run("--content=$content")

        assertEquals(1, code)
        assertEquals(
            listOf(
                "content/$CHECKLIST: /steps/0/who/fr: " +
                    "contains a phone number or an e-mail address: contacts go in contacts or calls [personal-data]",
                "1 error, 0 warnings in 6 files",
            ),
            lines,
        )
        assertTrue(lines.none { "0475" in it || "12 34 56" in it })
    }

    @Test
    fun `B1 accepts a cemetery in Flanders managed by a Brussels commune, refuses a commune outside the table as before`() {
        val beersel =
            VALID
                .edit(CEMETERY, "commune: \"21001\"", "commune: \"23003\"")
                .edit(CEMETERY, "manager: intercommunale-fictif-test", "manager: commune-fictif-anderlecht")
                .writeTo(dir.resolve("beersel"))
        val unknown = VALID.edit(CEMETERY, "commune: \"21001\"", "commune: \"23999\"").writeTo(dir.resolve("unknown"))

        assertEquals(0 to listOf("0 errors, 0 warnings in 6 files"), run("--content=$beersel"))
        assertEquals(
            1 to
                listOf(
                    "content/$CEMETERY: /commune: is not a commune of the commune table [commune]",
                    "1 error, 0 warnings in 6 files",
                ),
            run("--content=$unknown"),
        )
    }

    @Test
    fun `C refuses a fingerprint written without quotes, and says to write it between quotes`() {
        val content = VALID.edit(CHECKLIST, "fr_hash: \"fedc910fb0532be4\"", "fr_hash: 1234567890123456").writeTo(dir.resolve("content"))

        assertEquals(
            1 to
                listOf(
                    "content/$CHECKLIST: /steps/0/title/nl/fr_hash: must be string: write it between quotes [schema]",
                    "1 error, 0 warnings in 6 files",
                ),
            run("--content=$content"),
        )
    }

    @Test
    fun `compares with the base folder given by --base`() {
        val base = VALID.writeTo(dir.resolve("base"))
        val content = VALID.edit(CHECKLIST, "le décès à la commune", "le décès à l'état civil").writeTo(dir.resolve("content"))

        assertEquals(
            1 to
                listOf(
                    "content/$CHECKLIST: /steps/1/reviewed_by: the reviewed content is new or changed: " +
                        "cite only reviews added since the base version [review-after-change]",
                    "1 error, 0 warnings in 6 files",
                ),
            run("--content=$content", "--base=$base"),
        )
    }

    @Test
    fun `exits with 2 on an unknown argument, a missing folder or missing schemas`() {
        val content = VALID.writeTo(dir.resolve("content"))
        val noSchemas = VALID.writeTo(dir.resolve("no-schemas")).also { root -> root.resolve("schema").toFile().deleteRecursively() }

        listOf(
            arrayOf("--content=$content", "--fix"),
            arrayOf("--content=${dir.resolve("missing")}"),
            arrayOf("--content=$content", "--base=${dir.resolve("missing")}"),
            arrayOf("--content=$noSchemas"),
        ).forEach { args ->
            val (code, lines) = run(*args)
            assertEquals(2, code, args.joinToString())
            assertTrue(lines.first().startsWith("error: "), "$lines")
            assertEquals(USAGE, lines.last())
        }
    }

    @Test
    fun `validates the content of the repository by default`() {
        val (code, lines) = run()

        assertTrue(code in 0..1, "$lines")
        assertTrue(lines.last().matches(Regex("""\d+ errors?, \d+ warnings? in \d+ files?""")), lines.last())
    }
}
