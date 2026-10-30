package be.mazipro.janaza.content

import tools.jackson.databind.JsonNode

// The rules across files (M2-11 spec, section 4): `file-name` of a directory entry, `unique-key`, `reference` and
// `commune` (A5, B1). The keys come from every file in its right folder, and the types of the authorities from those
// that are valid YAML, so that a file refused by an earlier rule does not also make every reference to it fail.

/** A key of the directory, as in the schema `key` and the `content_key` column: the file name of an entry. */
private val KEY = Regex("^[a-z0-9]+(-[a-z0-9]+)*$")
private const val MAX_KEY_LENGTH = 60

/** A content file read as a tree, in its folder. */
class ReadFile(
    val file: ContentFile,
    val kind: ContentKind,
    val tree: JsonNode,
)

/**
 * The problems of the rules across files: [placed] are the files in their right folder, with their kind, and [files]
 * those of them that are valid YAML.
 */
fun directoryProblems(
    placed: List<Pair<ContentFile, ContentKind>>,
    files: List<ReadFile>,
): List<Problem> {
    val entries = placed.filter { (_, kind) -> kind.isDirectory }.map { (file, kind) -> PlacedEntry(file, kind) }
    val keysOf = entries.groupBy { it.kind }.mapValues { (_, group) -> group.map { it.file.stem }.toSet() }
    val types = files.filter { it.kind == ContentKind.AUTHORITY }.associate { it.file.stem to it.tree["type"].stringOrNull() }
    val references = References(keysOf, keysOf[ContentKind.AUTHORITY].orEmpty().associateWith { types[it] })
    return buildList {
        entries.forEach { entry ->
            val stem = entry.file.stem
            if (!KEY.matches(stem) || stem.length > MAX_KEY_LENGTH) {
                add(
                    Problem(
                        entry.file.path,
                        "",
                        "the file name must be a key: lower-case letters, digits and single dashes, 60 characters at most",
                        "file-name",
                    ),
                )
            }
        }
        entries.groupBy { it.file.stem }.values.filter { it.size > 1 }.forEach { same ->
            same.forEach { entry ->
                val others = same.filter { it !== entry }.joinToString { it.file.path }
                add(Problem(entry.file.path, "", "the key is also the file name of $others", "unique-key"))
            }
        }
        files.forEach { addAll(references.problems(it)) }
        files.forEach { addAll(communeProblems(it)) }
        addAll(oneCommuneEntryPerCommune(files))
    }
}

private class PlacedEntry(
    val file: ContentFile,
    val kind: ContentKind,
)

/**
 * `reference`: the targets of calls and of to_verify, and the manager of a cemetery, exist with the right kind.
 * [authorityTypes] gives the type of each authority, null when its file could not be read (then any type matches).
 */
private class References(
    private val keysOf: Map<ContentKind, Set<String>>,
    private val authorityTypes: Map<String, String?>,
) {
    fun problems(read: ReadFile): List<Problem> =
        buildList {
            val manager = read.tree["manager"].stringOrNull()
            if (read.kind == ContentKind.CEMETERY && manager != null && manager !in keys(ContentKind.AUTHORITY)) {
                add(Problem(read.file.path, "/manager", "no authority of directory/authorities has this key", "reference"))
            }
            callTargets(read.tree, "", null).forEach { (at, target) ->
                val kind = target["kind"].stringOrNull()
                val key = target["key"].stringOrNull() ?: return@forEach
                val missing =
                    when (kind) {
                        "CONSULATE" -> {
                            (key !in keys(ContentKind.CONSULATE)).then("no consulate of directory/consulates has this key")
                        }

                        "COMMUNE", "INTERCOMMUNALE" -> {
                            // An authority that is not valid YAML has no known type: its own error is enough.
                            (key !in authorityTypes || authorityTypes[key]?.let { it != kind } == true)
                                .then("no authority of type $kind in directory/authorities has this key")
                        }

                        "CEMETERY" -> {
                            (key !in keys(ContentKind.CEMETERY)).then("no cemetery of directory/cemeteries has this key")
                        }

                        // A mosque or a funeral home has no key: the schema refuses one.
                        else -> {
                            null
                        }
                    }
                missing?.let { add(Problem(read.file.path, at.child("key"), it, "reference")) }
            }
        }

    private fun keys(kind: ContentKind): Set<String> = keysOf[kind].orEmpty()

    private fun Boolean.then(message: String): String? = if (this) message else null

    /** The call targets of a tree: the items of `calls` and the `ask` of a to_verify, with their pointers. */
    private fun callTargets(
        node: JsonNode,
        at: String,
        key: String?,
    ): List<Pair<String, JsonNode>> =
        when {
            node.isArray -> {
                node.values().flatMapIndexed { index, item ->
                    val target = if (key == "calls" && item.isObject) listOf(at.child(index) to item) else emptyList()
                    target + callTargets(item, at.child(index), null)
                }
            }

            node.isObject -> {
                val target = if (key == "ask") listOf(at to node) else emptyList()
                target + node.properties().flatMap { (name, value) -> callTargets(value, at.child(name), name) }
            }

            else -> {
                emptyList()
            }
        }
}

private val NIS_SHAPE = Regex("^[0-9]{5}$")

/** `commune`: every REFNIS code is a known commune, and an entry with a commune and a region has the commune's region. */
private fun communeProblems(read: ReadFile): List<Problem> =
    buildList {
        val commune = read.tree["commune"]?.takeIf { it.isString && NIS_SHAPE.matches(it.asString()) }?.asString()
        if (commune != null && read.kind.isDirectory) {
            val region = KnownCommunes.regions[commune]
            val declared = read.tree["region"].stringOrNull()
            when {
                region == null -> {
                    add(Problem(read.file.path, "/commune", "is not a commune of the commune table", "commune"))
                }

                declared != null && declared != region.name -> {
                    add(
                        Problem(read.file.path, "/region", "is not the region of the commune", "commune"),
                    )
                }
            }
        }
        read.tree
            .path("conditions")
            .path("residents")
            .path("communes")
            .values()
            .forEachIndexed { index, code ->
                if (code.isString && NIS_SHAPE.matches(code.asString()) && code.asString() !in KnownCommunes.regions) {
                    add(
                        Problem(
                            read.file.path,
                            pointer("conditions", "residents", "communes", index),
                            "is not a commune of the commune table",
                            "commune",
                        ),
                    )
                }
            }
    }

/** `commune`: at most one COMMUNE authority per commune, the target of the "call the commune" buttons (A5). */
private fun oneCommuneEntryPerCommune(files: List<ReadFile>): List<Problem> =
    files
        .filter { it.kind == ContentKind.AUTHORITY && it.tree["type"].stringOrNull() == "COMMUNE" && it.tree["commune"]?.isString == true }
        .groupBy { it.tree["commune"].asString() }
        .values
        .filter { it.size > 1 }
        .flatMap { same ->
            same.map { entry ->
                val others = same.filter { it !== entry }.joinToString { it.file.path }
                Problem(entry.file.path, "/commune", "another COMMUNE authority has this commune: $others", "commune")
            }
        }
