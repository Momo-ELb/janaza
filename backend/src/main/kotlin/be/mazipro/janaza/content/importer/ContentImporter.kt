package be.mazipro.janaza.content.importer

import be.mazipro.janaza.content.Authority
import be.mazipro.janaza.content.Cemetery
import be.mazipro.janaza.content.Checklist
import be.mazipro.janaza.content.Consulate
import be.mazipro.janaza.content.ContentDocument
import be.mazipro.janaza.content.ContentEntry
import be.mazipro.janaza.content.ContentKind
import be.mazipro.janaza.content.ContentTree
import be.mazipro.janaza.content.Destination
import be.mazipro.janaza.content.Problem
import be.mazipro.janaza.content.Region
import be.mazipro.janaza.content.ValidationReport
import be.mazipro.janaza.content.YamlResult
import be.mazipro.janaza.content.checklistName
import be.mazipro.janaza.content.importer.ContentImportRepository.Companion.IMPORTED
import be.mazipro.janaza.content.importer.ContentImportRepository.Companion.WITHDRAWN
import be.mazipro.janaza.content.readYaml
import be.mazipro.janaza.content.rules.brusselsToday
import be.mazipro.janaza.content.validate
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.security.MessageDigest
import java.time.Clock

/** What an import did (M2-12 spec, section 3). */
sealed interface ImportResult {
    /** Same paths, same fingerprints as the last import: nothing written. */
    data class Unchanged(
        val files: Int,
    ) : ImportResult

    /** The new and changed files imported with their next revision, the deleted ones withdrawn. */
    data class Applied(
        val imported: Int,
        val withdrawn: Int,
        val unchanged: Int,
    ) : ImportResult

    /** Nothing applied: the files in error ([invalidFiles], with their errors), or no content to validate at all. */
    data class Rejected(
        val invalidFiles: Map<String, List<String>>,
    ) : ImportResult
}

/**
 * The import of content/ (ADR 0006, point 6 and amendment of 2026-10-29; M2-12 spec, section 3): all or nothing, in one
 * transaction under an advisory lock, idempotent by the SHA-256 of each file, versioned by a revision per file that never
 * goes back. Content values are never logged: only paths, counts, JSON pointers and rule ids.
 */
@Service
class ContentImporter(
    private val repository: ContentImportRepository,
    private val clock: Clock,
) {
    /** Imports [content], recording [gitCommit] (null when unknown) on every line it writes. */
    @Transactional
    fun importContent(
        content: ContentTree,
        gitCommit: String?,
    ): ImportResult {
        val hashes = content.files.associate { it.path to sha256(it.bytes) }
        repository.lock()
        val active = repository.activeFiles()
        val unchanged = hashes == active.mapValues { it.value.sha256 }
        val report = if (unchanged) null else validation(content)
        return when {
            unchanged -> {
                log.info("Content import: 0 imported, 0 withdrawn, {} unchanged ({})", hashes.size, commit(gitCommit))
                ImportResult.Unchanged(hashes.size)
            }

            report == null -> {
                ImportResult.Rejected(emptyMap())
            }

            !report.isValid -> {
                reject(report, hashes, gitCommit)
            }

            else -> {
                apply(report, hashes, active, gitCommit)
            }
        }
    }

    /** The validation of [content] on today's date in Brussels, or null when there is nothing to validate it with. */
    private fun validation(content: ContentTree): ValidationReport? {
        if (content.files.isEmpty() || content.schemas.isEmpty()) {
            log.error("Content import rejected: no content file or no schema at the content location, previous content kept")
            return null
        }
        return try {
            validate(content, brusselsToday(clock))
        } catch (_: IllegalArgumentException) {
            // A schema is missing or has no $id: validateContent reports it as a wrong usage.
            log.error("Content import rejected: the content schemas are incomplete, previous content kept")
            null
        }
    }

    /** Step 4: nothing applied; one REJECTED line per invalid file and fingerprint, and the errors logged without values. */
    private fun reject(
        report: ValidationReport,
        hashes: Map<String, String>,
        gitCommit: String?,
    ): ImportResult {
        val invalid =
            report.errors
                .groupBy { it.file }
                .mapValues { (_, problems) -> problems.map { it.errorLine() }.distinct() }
                .toSortedMap()
        log.error("Content import rejected: {} invalid file(s), previous content kept", invalid.size)
        invalid.forEach { (path, errors) ->
            log.error("Content import rejected {}: {}", path, errors.joinToString(", "))
            // A file outside the content layout (a stray README, a bad file name) has no line: content_import refuses its path.
            val sha = hashes[path]
            val file = sha?.let { fileOf(path, it) }
            if (file != null) repository.recordRejected(file, jsonText(errors), gitCommit)
        }
        return ImportResult.Rejected(invalid)
    }

    /** Step 5: withdrawals first (a commune entry renamed frees its commune), then the entries in the order of their keys. */
    private fun apply(
        report: ValidationReport,
        hashes: Map<String, String>,
        active: Map<String, ActiveFile>,
        gitCommit: String?,
    ): ImportResult {
        val withdrawn = (active.keys - hashes.keys).sorted().map { active.getValue(it) }
        withdrawn.forEach { file ->
            withdraw(file)
            repository.record(file, WITHDRAWN, null, gitCommit)
        }
        val revisions = repository.lastRevisions()
        val changed =
            report.documents
                .filter { hashes[it.file.path] != active[it.file.path]?.sha256 }
                .sortedWith(compareBy({ IMPORT_ORDER.indexOf(it.kind) }, { it.file.path }))
        changed.forEach { document ->
            val path = document.file.path
            val revision = (revisions[path] ?: 0) + 1
            val file = ActiveFile(path, document.kind, document.file.stem, hashes.getValue(path))
            store(document, file, revision)
            repository.record(file, IMPORTED, revision, gitCommit)
        }
        val unchanged = hashes.size - changed.size
        log.info("Content import: {} imported, {} withdrawn, {} unchanged ({})", changed.size, withdrawn.size, unchanged, commit(gitCommit))
        return ImportResult.Applied(changed.size, withdrawn.size, unchanged)
    }

    private fun withdraw(file: ActiveFile) {
        when (file.kind) {
            ContentKind.CHECKLIST -> {
                val (region, destination) = CHECKLIST_NAMES.getValue(file.contentKey)
                repository.withdrawChecklist(region, destination)
            }

            ContentKind.CEMETERY -> {
                repository.withdrawCemetery(file.contentKey)
            }

            ContentKind.CONSULATE, ContentKind.AUTHORITY -> {
                repository.withdrawOrganization(file.contentKey)
            }
        }
    }

    /** Writes the row of [document], a valid file, from its YAML tree (field mapping: M2-09 and M2-10 spec, section 6). */
    private fun store(
        document: ContentDocument,
        file: ActiveFile,
        revision: Int,
    ) {
        val tree = (readYaml(document.file.bytes) as YamlResult.Read).tree
        when (val entry: ContentEntry = document.entry) {
            is Checklist -> repository.upsertChecklist(checklistRow(entry, tree, file, revision))
            is Cemetery -> repository.upsertCemetery(cemeteryRow(entry, tree, file, revision))
            is Authority -> repository.upsertOrganization(authorityRow(entry, tree, file, revision))
            is Consulate -> repository.upsertOrganization(consulateRow(entry, tree, file, revision))
        }
    }

    private fun Problem.errorLine(): String = if (pointer.isEmpty()) "[$rule]" else "$pointer [$rule]"

    /** The content_import identity of [path], or null when its path or key does not fit the table (V5). */
    private fun fileOf(
        path: String,
        sha256: String,
    ): ActiveFile? {
        val kind = ContentKind.of(path)?.takeIf { IMPORT_PATH.matches(path) }
        val key = path.substringAfterLast('/').removeSuffix(".yaml").takeIf { CONTENT_KEY.matches(it) && it.length <= MAX_KEY_LENGTH }
        return if (kind == null || key == null) null else ActiveFile(path, kind, key, sha256)
    }

    private fun commit(gitCommit: String?): String = gitCommit?.let { "commit ${it.take(SHORT_COMMIT)}" } ?: "no commit"

    private companion object {
        val log = LoggerFactory.getLogger(ContentImporter::class.java)

        /** Foreign keys first: the managers of the cemeteries are authorities. */
        val IMPORT_ORDER = listOf(ContentKind.AUTHORITY, ContentKind.CONSULATE, ContentKind.CEMETERY, ContentKind.CHECKLIST)

        /** The checklist file names (`bxl-inhumation`) and their region and destination, to withdraw a deleted file. */
        val CHECKLIST_NAMES: Map<String, Pair<Region, Destination>> =
            Region.entries.flatMap { region -> Destination.entries.map { checklistName(region, it) to (region to it) } }.toMap()

        /** The shapes of content_import.path and content_key (V5). */
        val IMPORT_PATH = Regex("^(checklists|directory/(cemeteries|consulates|authorities))/[a-z0-9-]+\\.yaml$")
        val CONTENT_KEY = Regex("^[a-z0-9]+(-[a-z0-9]+)*$")
        const val MAX_KEY_LENGTH = 60
        const val SHORT_COMMIT = 7

        fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
