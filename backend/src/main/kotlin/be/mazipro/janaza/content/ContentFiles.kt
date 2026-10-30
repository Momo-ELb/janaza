package be.mazipro.janaza.content

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.isRegularFile
import kotlin.io.path.name
import kotlin.io.path.readBytes
import kotlin.io.path.relativeTo

// The files of content/ (ADR 0006; M2-11 spec, section 2), as relative paths and bytes: validateContent reads them from
// a folder, the import (M2-12) from the classpath, and both hand them to the same validation.

/** A file of content/: its path relative to content/ with "/" separators (`checklists/bxl-inhumation.yaml`), and its bytes. */
class ContentFile(
    val path: String,
    val bytes: ByteArray,
) {
    /** The file name without its folder and extension: the key of a directory entry. */
    val stem: String get() = path.substringAfterLast('/').removeSuffix(".yaml")
}

/** The four kinds of content files, each in its folder and checked against its schema. */
enum class ContentKind(
    val folder: String,
    val schemaFile: String,
) {
    CHECKLIST("checklists", "checklist.schema.json"),
    CEMETERY("directory/cemeteries", "cemetery.schema.json"),
    CONSULATE("directory/consulates", "consulate.schema.json"),
    AUTHORITY("directory/authorities", "authority.schema.json"),
    ;

    /** A directory entry, keyed by its file name; a checklist is keyed by its region and destination. */
    val isDirectory: Boolean get() = this != CHECKLIST

    companion object {
        /** The kind of the file at [path], or null when the path is not `<folder>/<name>.yaml` (rule `layout`). */
        fun of(path: String): ContentKind? =
            entries.firstOrNull { kind ->
                path.startsWith("${kind.folder}/") && path.removePrefix("${kind.folder}/").let { '/' !in it && it.endsWith(".yaml") }
            }
    }
}

/** The content files under `checklists/` and `directory/`, and the schemas of `schema/`. */
class ContentTree(
    val files: List<ContentFile>,
    val schemas: List<ContentFile>,
) {
    companion object {
        /** The folders whose every file is content: any other file there is a `layout` error. */
        val CONTENT_FOLDERS = listOf("checklists", "directory")

        /** Reads [root]: every regular file under its content folders, and the `.schema.json` files of `schema/`. */
        fun read(root: Path): ContentTree {
            val files =
                CONTENT_FOLDERS
                    .map { root.resolve(it) }
                    .filter { Files.isDirectory(it) }
                    .flatMap { folder -> Files.walk(folder).use { paths -> paths.filter { it.isRegularFile() }.toList() } }
                    .map { ContentFile(it.relativeTo(root).joinToString("/"), it.readBytes()) }
                    .sortedBy { it.path }
            return ContentTree(files, readSchemas(root))
        }

        /** The `.schema.json` files of `schema/` under [root]. */
        fun readSchemas(root: Path): List<ContentFile> {
            val folder = root.resolve("schema")
            if (!Files.isDirectory(folder)) return emptyList()
            return Files
                .list(folder)
                .use { paths -> paths.filter { it.isRegularFile() && it.name.endsWith(".schema.json") }.toList() }
                .map { ContentFile("schema/${it.name}", it.readBytes()) }
                .sortedBy { it.path }
        }
    }
}
