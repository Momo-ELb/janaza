package be.mazipro.janaza.content

import be.mazipro.janaza.TEST_NOW
import be.mazipro.janaza.content.rules.brusselsToday
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.io.path.createDirectories
import kotlin.io.path.writeBytes
import kotlin.test.assertEquals

/** The content of the repository, relative to backend/ where Gradle runs the tests: its schemas are the contract. */
val REPOSITORY_CONTENT: Path = Path.of("../content")

/** The schemas v1 of content/schema/, which every test case is checked against. */
val REPOSITORY_SCHEMAS: List<ContentFile> by lazy { ContentTree.readSchemas(REPOSITORY_CONTENT) }

/** The date of the tests in Brussels: Monday 2 November 2026, as [TEST_NOW]. */
val TEST_TODAY: LocalDate = brusselsToday(Clock.fixed(TEST_NOW, ZoneOffset.UTC))

/** The files of the valid case (backend/src/test/resources/content-cases/valid/), by their path in content/. */
object CaseFiles {
    const val CHECKLIST = "checklists/bxl-inhumation.yaml"
    const val UNDECIDED = "checklists/bxl-pas-encore-decide.yaml"
    const val CEMETERY = "directory/cemeteries/cimetiere-fictif-test.yaml"
    const val CONSULATE = "directory/consulates/consulat-fictif-test.yaml"
    const val COMMUNE = "directory/authorities/commune-fictif-anderlecht.yaml"
    const val INTERCOMMUNALE = "directory/authorities/intercommunale-fictif-test.yaml"
}

/**
 * A content folder for a test: a case of content-cases/ (a mini content/ folder, M2-11 spec section 8), changed by
 * exact text edits so that each test shows the one line it breaks. Checked against [REPOSITORY_SCHEMAS].
 */
class ContentCase private constructor(
    private val files: Map<String, ByteArray>,
) {
    fun text(path: String): String = files.getValue(path).decodeToString()

    /** [path] with its only occurrence of [old] replaced by [new]. */
    fun edit(
        path: String,
        old: String,
        new: String,
    ): ContentCase {
        val text = text(path)
        assertEquals(1, text.windowed(old.length).count { it == old }, "\"$old\" must occur once in $path")
        return with(path, text.replace(old, new))
    }

    fun with(
        path: String,
        text: String,
    ): ContentCase = with(path, text.toByteArray())

    fun with(
        path: String,
        bytes: ByteArray,
    ): ContentCase = ContentCase(files + (path to bytes))

    fun without(path: String): ContentCase = ContentCase(files - path)

    fun tree(): ContentTree = ContentTree(files.map { (path, bytes) -> ContentFile(path, bytes) }.sortedBy { it.path }, REPOSITORY_SCHEMAS)

    fun validate(
        today: LocalDate = TEST_TODAY,
        base: ContentCase? = null,
    ): ValidationReport = validate(tree(), today, base?.tree())

    /** Writes the case and the repository schemas under [root], as validateContent reads a content folder. */
    fun writeTo(root: Path): Path {
        (files + REPOSITORY_SCHEMAS.associate { it.path to it.bytes }).forEach { (path, bytes) ->
            root.resolve(path).also { it.parent.createDirectories() }.writeBytes(bytes)
        }
        return root
    }

    companion object {
        fun load(name: String): ContentCase {
            val root = Path.of(checkNotNull(ContentCase::class.java.getResource("/content-cases/$name")) { "no case $name" }.toURI())
            return ContentCase(ContentTree.read(root).files.associate { it.path to it.bytes })
        }

        /** The four examples of content/schema/examples/, laid out as the content files they document. */
        fun examples(): ContentCase {
            val examples = REPOSITORY_CONTENT.resolve("schema/examples")
            return ContentCase(
                mapOf(
                    "checklists/bxl-inhumation.yaml" to "checklist.yaml",
                    "directory/cemeteries/cimetiere-fictif-exemple.yaml" to "cemetery.yaml",
                    "directory/consulates/consulat-fictif-exemple.yaml" to "consulate.yaml",
                    "directory/authorities/commune-fictif-exemple.yaml" to "authority.yaml",
                ).mapValues { (_, example) -> Files.readAllBytes(examples.resolve(example)) },
            )
        }
    }
}

/** The errors of [report] as (file, pointer, rule), in the order of the output. */
fun errorsOf(report: ValidationReport): List<Triple<String, String, String>> = report.errors.map { Triple(it.file, it.pointer, it.rule) }

/** The warnings of [report] as (file, pointer, rule). */
fun warningsOf(report: ValidationReport): List<Triple<String, String, String>> =
    report.warnings.map { Triple(it.file, it.pointer, it.rule) }
