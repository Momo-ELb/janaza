package be.mazipro.janaza.content

import tools.jackson.databind.JsonNode
import tools.jackson.databind.PropertyNamingStrategies
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule
import java.nio.file.Path
import java.time.LocalDate

// The validation of content/ (M2-11 spec, sections 3 to 5), shared by the validateContent command and the import of
// M2-12: the same files, the same schemas, the same rules. No network, no database, no Spring context.

/** A file that reached the model: its YAML is valid, its schema accepts it and its dates are real dates. */
class ContentDocument(
    val file: ContentFile,
    val kind: ContentKind,
    val entry: ContentEntry,
)

/** What [validate] found: the problems in the order of the output, and the files that reached the model. */
class ValidationReport(
    val problems: List<Problem>,
    val documents: List<ContentDocument>,
    val fileCount: Int,
) {
    val errors: List<Problem> get() = problems.filter { it.severity == Severity.ERROR }
    val warnings: List<Problem> get() = problems.filter { it.severity == Severity.WARNING }

    /** No error: warnings never fail the validation. */
    val isValid: Boolean get() = errors.isEmpty()
}

/** Validates the content folder [contentDir] on [today] in Brussels, against [baseDir], the same folder in the base branch. */
fun validate(
    contentDir: Path,
    today: LocalDate,
    baseDir: Path? = null,
): ValidationReport = validate(ContentTree.read(contentDir), today, baseDir?.let { ContentTree.read(it) })

/**
 * Validates [content] on [today] in Brussels. With [base], the checklists present in both versions are also compared
 * (section 5). The schemas come from [content]; a missing schema is an [IllegalArgumentException].
 */
fun validate(
    content: ContentTree,
    today: LocalDate,
    base: ContentTree? = null,
): ValidationReport {
    val schemas = ContentSchemas(content.schemas)
    val problems = mutableListOf<Problem>()
    val placed = mutableListOf<Pair<ContentFile, ContentKind>>()
    val read = mutableListOf<ReadFile>()
    val schemaValid = mutableSetOf<String>()
    val documents = mutableListOf<ContentDocument>()
    content.files.forEach { file ->
        val kind = ContentKind.of(file.path)
        if (kind == null) {
            problems += Problem(file.path, "", "not an allowed file: checklists/<name>.yaml or directory/<folder>/<key>.yaml", "layout")
            return@forEach
        }
        placed += file to kind
        val tree =
            when (val yaml = readYaml(file.bytes)) {
                is YamlResult.Refused -> {
                    problems += yaml.problems.map { Problem(file.path, "", it, YAML_RULE) }
                    return@forEach
                }

                is YamlResult.Read -> {
                    yaml.tree
                }
            }
        read += ReadFile(file, kind, tree)
        val schemaProblems = schemas.validate(kind, tree).map { Problem(file.path, it.pointer, it.message, SCHEMA_RULE) }
        val ruleProblems = treeProblems(file.path, tree, today)
        problems += schemaProblems + ruleProblems
        if (schemaProblems.isEmpty()) schemaValid += file.path
        if (schemaProblems.isEmpty() && ruleProblems.none { it.rule == "date" }) {
            val entry = toModel(kind, tree)
            documents += ContentDocument(file, kind, entry)
            if (entry is Checklist) problems += checklistProblems(file, entry)
        }
    }
    problems += directoryProblems(placed, read)
    if (base != null) problems += comparedWithBase(read.filter { it.kind == ContentKind.CHECKLIST && it.file.path in schemaValid }, base)
    return ValidationReport(problems.distinct().sortedWith(Problem.ORDER), documents, content.files.size)
}

/** Section 5: each checklist present in [base] too, as long as its base version is valid YAML. */
private fun comparedWithBase(
    checklists: List<ReadFile>,
    base: ContentTree,
): List<Problem> {
    val baseFiles = base.files.associateBy { it.path }
    return checklists.flatMap { current ->
        val before = baseFiles[current.file.path]?.let { readYaml(it.bytes) as? YamlResult.Read }?.tree
        before?.takeIf { it.isObject }?.let { baseProblems(current.file.path, current.tree, it) }.orEmpty()
    }
}

/** Reads the YAML trees into the model, snake_case properties; the schema has already checked every type. */
internal val modelMapper: JsonMapper =
    JsonMapper
        .builder()
        .addModule(KotlinModule.Builder().build())
        .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
        .build()

/** The model of [tree], a file of [kind] that its schema accepts. */
fun toModel(
    kind: ContentKind,
    tree: JsonNode,
): ContentEntry =
    modelMapper.treeToValue(
        tree,
        when (kind) {
            ContentKind.CHECKLIST -> Checklist::class.java
            ContentKind.CEMETERY -> Cemetery::class.java
            ContentKind.CONSULATE -> Consulate::class.java
            ContentKind.AUTHORITY -> Authority::class.java
        },
    ) as ContentEntry
