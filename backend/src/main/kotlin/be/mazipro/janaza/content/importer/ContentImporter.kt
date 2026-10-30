package be.mazipro.janaza.content.importer

import be.mazipro.janaza.content.Authority
import be.mazipro.janaza.content.Cemetery
import be.mazipro.janaza.content.Checklist
import be.mazipro.janaza.content.Consulate
import be.mazipro.janaza.content.ContentDocument
import be.mazipro.janaza.content.ContentEntry
import be.mazipro.janaza.content.ContentFile
import be.mazipro.janaza.content.ContentKind
import be.mazipro.janaza.content.ContentTree
import be.mazipro.janaza.content.Destination
import be.mazipro.janaza.content.Problem
import be.mazipro.janaza.content.Region
import be.mazipro.janaza.content.ValidationReport
import be.mazipro.janaza.content.YamlResult
import be.mazipro.janaza.content.checklistName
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
    /** Same paths, same fingerprints and same import format as the last import: nothing written. */
    data class Unchanged(
        val files: Int,
    ) : ImportResult

    /**
     * The new and changed files imported with their next revision, the deleted ones withdrawn. When the import format
     * changed, every file counts as changed.
     */
    data class Applied(
        val imported: Int,
        val withdrawn: Int,
        val unchanged: Int,
    ) : ImportResult

    /**
     * Nothing applied: the files in error ([invalidFiles], with their errors), or none (empty) when there is no content to
     * validate at all or the content would withdraw every checklist.
     */
    data class Rejected(
        val invalidFiles: Map<String, List<String>>,
    ) : ImportResult
}

/**
 * The import of content/ (ADR 0006, point 6 and amendments of 2026-10-29; M2-12 spec, section 3 and amendments): all or
 * nothing, in one transaction under an advisory lock, idempotent by the SHA-256 of each file and by the import format,
 * versioned by a revision per file that never goes back. Content values are never logged: only paths, counts, JSON
 * pointers and rule ids.
 */
@Service
class ContentImporter(
    private val repository: ContentImportRepository,
    private val clock: Clock,
) {
    /**
     * Imports [content], recording [gitCommit] (null when unknown) on every line it writes. An import that would withdraw
     * every checklist at once is refused unless [allowWithdrawAllChecklists] (`janaza.content.allow-withdraw-all-checklists`).
     */
    @Transactional
    fun importContent(
        content: ContentTree,
        gitCommit: String?,
        allowWithdrawAllChecklists: Boolean = false,
    ): ImportResult {
        val hashes = content.files.associate { it.path to sha256(it.bytes) }
        val format = ImportFormat(IMPORT_FORMAT_VERSION, schemasSha256(content.schemas))
        repository.lock()
        val active = repository.activeFiles()
        val sameFormat = active.values.all { it.format == format }
        val unchanged = sameFormat && hashes == active.mapValues { it.value.sha256 }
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

            !allowWithdrawAllChecklists && withdrawsEveryChecklist(report, active) -> {
                log.error(
                    "Content import rejected: it would withdraw every checklist, previous content kept " +
                        "(janaza.content.allow-withdraw-all-checklists=true allows it for one deployment)",
                )
                ImportResult.Rejected(emptyMap())
            }

            else -> {
                if (!sameFormat) log.info("Content import: the import format or the schemas changed, every file is imported again")
                // A file imported with another format is imported again, changed or not.
                val changed = report.documents.filter { !sameFormat || hashes[it.file.path] != active[it.file.path]?.sha256 }
                apply(changed, hashes, active, format, gitCommit)
            }
        }
    }

    /**
     * True when checklists are imported now and none would be left (M2-12 amendment of 2026-10-29, point 3): a content
     * folder emptied by mistake would otherwise take the 72 hours away from every family at the next start.
     */
    private fun withdrawsEveryChecklist(
        report: ValidationReport,
        active: Map<String, ActiveFile>,
    ): Boolean = active.values.any { it.kind == ContentKind.CHECKLIST } && report.documents.none { it.kind == ContentKind.CHECKLIST }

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

    /**
     * Step 5: withdrawals first (a commune entry renamed frees its commune), then the [changed] entries in the order of
     * their keys, each line recording [format].
     */
    private fun apply(
        changed: List<ContentDocument>,
        hashes: Map<String, String>,
        active: Map<String, ActiveFile>,
        format: ImportFormat,
        gitCommit: String?,
    ): ImportResult {
        val withdrawn = (active.keys - hashes.keys).sorted().map { active.getValue(it) }
        withdrawn.forEach { file ->
            withdraw(file)
            repository.recordWithdrawn(file, gitCommit)
        }
        val revisions = repository.lastRevisions()
        changed.sortedWith(compareBy({ IMPORT_ORDER.indexOf(it.kind) }, { it.file.path })).forEach { document ->
            val path = document.file.path
            val revision = (revisions[path] ?: 0) + 1
            val file = ActiveFile(path, document.kind, document.file.stem, hashes.getValue(path))
            store(document, file, revision)
            repository.recordImported(file, revision, format, gitCommit)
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

    companion object {
        /**
         * The version of the mapping from files to rows (ContentRows, upsert queries): incremented by any change of it, so
         * that the next import maps every file again (ADR 0006 and M2-12 spec, amendments of 2026-10-29).
         */
        const val IMPORT_FORMAT_VERSION = 1

        private val log = LoggerFactory.getLogger(ContentImporter::class.java)

        /** Foreign keys first: the managers of the cemeteries are authorities. */
        private val IMPORT_ORDER = listOf(ContentKind.AUTHORITY, ContentKind.CONSULATE, ContentKind.CEMETERY, ContentKind.CHECKLIST)

        /** The checklist file names (`bxl-inhumation`) and their region and destination, to withdraw a deleted file. */
        private val CHECKLIST_NAMES: Map<String, Pair<Region, Destination>> =
            Region.entries.flatMap { region -> Destination.entries.map { checklistName(region, it) to (region to it) } }.toMap()

        /** The shapes of content_import.path and content_key (V5). */
        private val IMPORT_PATH = Regex("^(checklists|directory/(cemeteries|consulates|authorities))/[a-z0-9-]+\\.yaml$")
        private val CONTENT_KEY = Regex("^[a-z0-9]+(-[a-z0-9]+)*$")
        private const val MAX_KEY_LENGTH = 60
        private const val SHORT_COMMIT = 7

        private fun sha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

        /** The fingerprint of [schemas]: their paths and contents, in the order of their paths. */
        fun schemasSha256(schemas: List<ContentFile>): String =
            sha256(schemas.sortedBy { it.path }.joinToString("") { "${it.path}\u0000${sha256(it.bytes)}\n" }.toByteArray())
    }
}
