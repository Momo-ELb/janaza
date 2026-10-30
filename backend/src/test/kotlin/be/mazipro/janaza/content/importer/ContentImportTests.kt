package be.mazipro.janaza.content.importer

import be.mazipro.janaza.AdvisoryLocks
import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.content.CaseFiles
import be.mazipro.janaza.content.ContentCase
import be.mazipro.janaza.content.ContentFile
import be.mazipro.janaza.content.ContentProperties
import be.mazipro.janaza.content.ContentTree
import be.mazipro.janaza.content.REPOSITORY_SCHEMAS
import be.mazipro.janaza.insertOrganization
import be.mazipro.janaza.removeImportedContent
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.sql.DataSource
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The import of content/ (M2-12 spec, sections 3 and 7): all or nothing, idempotent, versioned per file, never touching
 * the back office. The cases of content-cases/ (M2-11) are imported by hand, then removed: no content at startup here.
 */
@ExtendWith(OutputCaptureExtension::class)
class ContentImportTests
    @Autowired
    constructor(
        private val importer: ContentImporter,
        private val jdbc: JdbcTemplate,
        private val dataSource: DataSource,
        private val mockMvc: MockMvc,
    ) : PostgisIntegrationTest() {
        private val valid = ContentCase.load("valid")

        @AfterEach
        fun removeImportedContent() {
            jdbc.removeImportedContent()
        }

        @Test
        fun `M2-12 the first import creates every entry at revision 1, with one IMPORTED line per file and the commit`() {
            assertEquals(ImportResult.Applied(imported = 6, withdrawn = 0, unchanged = 0), importer.importContent(valid.tree(), COMMIT))

            assertEquals(
                CASE_PATHS.map { listOf(it, "IMPORTED", 1, COMMIT) },
                lines().map { listOf(it["path"], it["result"], it["revision"], it["git_commit"]) },
            )
            assertEquals(
                listOf(
                    "commune-fictif-anderlecht" to "COMMUNE",
                    "consulat-fictif-test" to "CONSULATE",
                    "intercommunale-fictif-test" to "INTERCOMMUNALE",
                ),
                jdbc.query(
                    "SELECT content_key, type FROM organization WHERE managed_by = 'CONTENT' AND content_revision = 1 ORDER BY content_key",
                ) { rs, _ ->
                    rs.getString(1) to rs.getString(2)
                },
            )
            assertEquals(listOf("BURIAL_BE:PUBLISHED:1", "UNDECIDED:DRAFT:1"), checklists())
            assertEquals(
                1,
                count("SELECT count(*) FROM cemetery WHERE key = 'cimetiere-fictif-test' AND revision = 1 AND withdrawn_at IS NULL"),
            )
        }

        @Test
        fun `M2-12 each IMPORTED line records the import format and the fingerprint of the schemas, a WITHDRAWN one neither`() {
            importer.importContent(valid.tree(), COMMIT)
            importer.importContent(valid.without(CaseFiles.CHECKLIST).tree(), COMMIT)

            val schemas = ContentImporter.schemasSha256(REPOSITORY_SCHEMAS)
            assertEquals(
                listOf("IMPORTED:${ContentImporter.IMPORT_FORMAT_VERSION}:$schemas" to 6, "WITHDRAWN:null:null" to 1),
                jdbc
                    .query("SELECT result, format_version, schemas_sha256 FROM content_import") { rs, _ ->
                        "${rs.getString(1)}:${rs.getObject(2)}:${rs.getString(3)}"
                    }.groupingBy { it }
                    .eachCount()
                    .toList(),
            )
        }

        @Test
        fun `M2-12 another import format imports every file again, unchanged ones included`(output: CapturedOutput) {
            importer.importContent(valid.tree(), COMMIT)
            // As if the lines had been imported by a backend with another mapping of the files to the rows.
            jdbc.update("UPDATE content_import SET format_version = format_version + 1")

            assertEquals(ImportResult.Applied(6, 0, 0), importer.importContent(valid.tree(), COMMIT))

            assertEquals(listOf("BURIAL_BE:PUBLISHED:2", "UNDECIDED:DRAFT:2"), checklists())
            assertEquals(6, count("SELECT count(*) FROM content_import WHERE revision = 2 AND format_version = 1"))
            assertTrue("the import format or the schemas changed, every file is imported again" in output.out, output.out)
            assertEquals(ImportResult.Unchanged(6), importer.importContent(valid.tree(), COMMIT))
        }

        @Test
        fun `M2-12 changed schemas import every file again`() {
            importer.importContent(valid.tree(), COMMIT)
            val common = REPOSITORY_SCHEMAS.single { it.path.endsWith("common.schema.json") }
            // The same rules, another text: a description changed in a schema.
            val changed =
                ContentFile(
                    common.path,
                    common.bytes
                        .decodeToString()
                        .replaceFirst("\"description\": \"", "\"description\": \"Fictif. ")
                        .toByteArray(),
                )
            val schemas = REPOSITORY_SCHEMAS - common + changed

            assertEquals(ImportResult.Applied(6, 0, 0), importer.importContent(ContentTree(valid.tree().files, schemas), COMMIT))

            assertEquals(6, count("SELECT count(*) FROM content_import WHERE revision = 2"))
            assertEquals(ImportResult.Unchanged(6), importer.importContent(ContentTree(valid.tree().files, schemas), COMMIT))
        }

        @Test
        fun `M2-12 lines imported before V7, without a format, are imported again once`() {
            importer.importContent(valid.tree(), COMMIT)
            jdbc.update("UPDATE content_import SET format_version = NULL, schemas_sha256 = NULL")

            assertEquals(ImportResult.Applied(6, 0, 0), importer.importContent(valid.tree(), COMMIT))
            assertEquals(ImportResult.Unchanged(6), importer.importContent(valid.tree(), COMMIT))
        }

        @Test
        fun `M2-12 the import format of a line goes with an IMPORTED result, both or neither`() {
            importer.importContent(valid.tree(), COMMIT)

            listOf(
                "UPDATE content_import SET schemas_sha256 = NULL",
                "UPDATE content_import SET format_version = 0",
                "UPDATE content_import SET schemas_sha256 = 'not-a-sha'",
            ).forEach { update ->
                val refused = runCatching { jdbc.update(update) }.exceptionOrNull()
                assertTrue(refused is DataIntegrityViolationException, "$update: $refused")
            }
            importer.importContent(valid.without(CaseFiles.CHECKLIST).tree(), COMMIT)
            val refused =
                runCatching {
                    jdbc.update(
                        "UPDATE content_import SET format_version = 1, schemas_sha256 = repeat('a', 64) WHERE result = 'WITHDRAWN'",
                    )
                }
            assertTrue(refused.exceptionOrNull() is DataIntegrityViolationException, "$refused")
        }

        @Test
        fun `M2-12 an import that would withdraw every checklist is refused, unless allowed`(output: CapturedOutput) {
            importer.importContent(valid.tree(), COMMIT)
            val noChecklist = valid.without(CaseFiles.CHECKLIST).without(CaseFiles.UNDECIDED)

            assertEquals(ImportResult.Rejected(emptyMap()), importer.importContent(noChecklist.tree(), COMMIT))

            assertEquals(0, count("SELECT count(*) FROM checklist WHERE withdrawn_at IS NOT NULL"))
            assertEquals(0, count("SELECT count(*) FROM content_import WHERE result <> 'IMPORTED'"))
            assertTrue("Content import rejected: it would withdraw every checklist, previous content kept" in output.out, output.out)

            assertEquals(
                ImportResult.Applied(0, 2, 4),
                importer.importContent(noChecklist.tree(), COMMIT, allowWithdrawAllChecklists = true),
            )
            assertEquals(2, count("SELECT count(*) FROM checklist WHERE withdrawn_at IS NOT NULL"))
        }

        @Test
        fun `M2-12 withdrawing one checklist of two, or importing none at all, needs no permission`() {
            assertEquals(
                ImportResult.Applied(4, 0, 0),
                importer.importContent(valid.without(CaseFiles.CHECKLIST).without(CaseFiles.UNDECIDED).tree(), COMMIT),
            )
            importer.importContent(valid.tree(), COMMIT)

            assertEquals(ImportResult.Applied(0, 1, 5), importer.importContent(valid.without(CaseFiles.UNDECIDED).tree(), COMMIT))
        }

        @Test
        fun `M2-09 M2-10 maps the fields of the files to the columns`() {
            importer.importContent(valid.tree(), null)

            val consulate =
                jdbc.queryForMap(
                    """
                    SELECT name, name_nl, country, region, commune_nis, on_call, email, ST_Y(location::geometry) AS lat,
                           jsonb_array_length(phones) AS phones, phones -> 1 ->> 'always_open' AS emergency,
                           details ? 'jurisdiction' AS jurisdiction, details ? 'documents' AS documents, details ? 'note' AS note,
                           sources -> 0 ->> 'label' AS source, verified_at::text AS verified_at
                    FROM organization WHERE content_key = 'consulat-fictif-test'
                    """,
                )
            assertEquals("Consulat Fictif de test", consulate["name"])
            assertNull(consulate["name_nl"])
            assertEquals("MA", consulate["country"])
            assertEquals("21004", consulate["commune_nis"])
            // A5, B3: one number always open.
            assertEquals(true, consulate["on_call"])
            assertEquals(50.842, consulate["lat"])
            assertEquals(3, consulate["phones"])
            assertEquals("true", consulate["emergency"])
            assertEquals(listOf(true, true, false), listOf(consulate["jurisdiction"], consulate["documents"], consulate["note"]))
            assertEquals("Page de contact Fictif", consulate["source"])
            assertEquals("2026-10-28", consulate["verified_at"])
            assertEquals(
                false,
                jdbc.queryForObject(
                    "SELECT on_call FROM organization WHERE content_key = 'intercommunale-fictif-test'",
                    Boolean::class.java,
                ),
            )

            val cemetery =
                jdbc.queryForMap(
                    """
                    SELECT manager_key, residents, resident_communes::text AS communes, concession, concession_bodies,
                           concession_years::text AS years, places_available, places_verified_at::text AS places_at,
                           note ->> 'fr' AS note, phones -> 0 -> 'hours' -> 1 ->> 'closes' AS closes
                    FROM cemetery WHERE key = 'cimetiere-fictif-test'
                    """,
                )
            assertEquals("intercommunale-fictif-test", cemetery["manager_key"])
            assertEquals("RESIDENTS_ONLY", cemetery["residents"])
            assertEquals("{21001,21012}", cemetery["communes"])
            assertEquals(3, cemetery["concession_bodies"])
            assertEquals("{30,50}", cemetery["years"])
            assertEquals(120, cemetery["places_available"])
            assertEquals("2026-10-20", cemetery["places_at"])
            assertEquals("Fictif précision sur les conditions, à vérifier auprès du gestionnaire.", cemetery["note"])
            assertEquals("24:00", cemetery["closes"])

            // The validated file, whole and as written.
            assertEquals(
                "fictif-etape-retiree",
                jdbc.queryForObject(
                    "SELECT content -> 'retired_step_ids' ->> 0 FROM checklist WHERE destination = 'BURIAL_BE'",
                    String::class.java,
                ),
            )
        }

        @Test
        fun `M2-12 records no commit when GIT_COMMIT is empty or not a commit`() {
            importer.importContent(valid.tree(), ContentProperties(gitCommit = "not-a-commit").gitCommit)

            assertEquals(6, count("SELECT count(*) FROM content_import WHERE git_commit IS NULL"))
        }

        @Test
        fun `M2-12 a second identical import writes nothing`(output: CapturedOutput) {
            importer.importContent(valid.tree(), COMMIT)
            val before = jdbc.queryForList("SELECT id, imported_at FROM content_import ORDER BY id")
            val checklistsBefore = jdbc.queryForList("SELECT region, destination, imported_at FROM checklist ORDER BY destination")

            assertEquals(ImportResult.Unchanged(6), importer.importContent(valid.tree(), "abcdef0"))

            assertEquals(before, jdbc.queryForList("SELECT id, imported_at FROM content_import ORDER BY id"))
            assertEquals(checklistsBefore, jdbc.queryForList("SELECT region, destination, imported_at FROM checklist ORDER BY destination"))
            assertTrue("Content import: 0 imported, 0 withdrawn, 6 unchanged (commit abcdef0)" in output.out, output.out)
        }

        @Test
        fun `M2-12 a modified file gets revision 2, alone`(output: CapturedOutput) {
            importer.importContent(valid.tree(), COMMIT)

            val modified = valid.edit(CaseFiles.CEMETERY, "Avenue Fictive 3", "Avenue Fictive 4")
            assertEquals(ImportResult.Applied(1, 0, 5), importer.importContent(modified.tree(), COMMIT))

            assertEquals(listOf(CaseFiles.CEMETERY), paths("SELECT path FROM content_import WHERE revision = 2"))
            assertEquals(
                listOf(2, 1),
                listOf(
                    "cemetery WHERE key = 'cimetiere-fictif-test'",
                    "organization WHERE content_key = 'intercommunale-fictif-test'",
                ).map {
                    count("SELECT ${if (it.startsWith("cemetery")) "revision" else "content_revision"} FROM $it")
                },
            )
            assertEquals("Avenue Fictive 4, 1070 Anderlecht", jdbc.queryForObject("SELECT address FROM cemetery", String::class.java))
            assertTrue("Content import: 1 imported, 0 withdrawn, 5 unchanged (commit abc1234)" in output.out, output.out)
        }

        @Test
        fun `M2-12 a deleted file is withdrawn and its row kept, the checklist answers 404 and the cemetery leaves the lists`() {
            val bis = valid.with(BIS, valid.text(CaseFiles.CEMETERY).replace("Cimetière Fictif de test", "Cimetière Fictif bis"))
            importer.importContent(bis.tree(), COMMIT)
            mockMvc.get("/api/v1/checklists/BRUSSELS/BURIAL_BE?lang=FR").andExpect { status { isOk() } }
            assertEquals(2, cemeteriesListed())

            val deleted = bis.without(CaseFiles.CHECKLIST).without(BIS)
            assertEquals(ImportResult.Applied(0, 2, 5), importer.importContent(deleted.tree(), COMMIT))

            assertEquals(
                listOf(CaseFiles.CHECKLIST, BIS),
                paths("SELECT path FROM content_import WHERE result = 'WITHDRAWN' AND sha256 IS NULL AND revision IS NULL ORDER BY path"),
            )
            assertEquals(1, count("SELECT count(*) FROM checklist WHERE destination = 'BURIAL_BE' AND withdrawn_at IS NOT NULL"))
            assertEquals(1, count("SELECT count(*) FROM cemetery WHERE key = 'cimetiere-fictif-bis' AND withdrawn_at IS NOT NULL"))
            mockMvc.get("/api/v1/checklists/BRUSSELS/BURIAL_BE?lang=FR").andExpect { status { isNotFound() } }
            mockMvc.get("/api/v1/cemeteries/cimetiere-fictif-bis?lang=FR").andExpect { status { isNotFound() } }
            assertEquals(1, cemeteriesListed())
        }

        @Test
        fun `M2-12 a file added again gets the next revision and is no longer withdrawn`() {
            importer.importContent(valid.tree(), COMMIT)
            importer.importContent(valid.without(CaseFiles.CHECKLIST).tree(), COMMIT)

            assertEquals(ImportResult.Applied(1, 0, 5), importer.importContent(valid.tree(), COMMIT))

            assertEquals(listOf("BURIAL_BE:PUBLISHED:2", "UNDECIDED:DRAFT:1"), checklists())
            assertEquals(0, count("SELECT count(*) FROM checklist WHERE withdrawn_at IS NOT NULL"))
            assertEquals(
                listOf("IMPORTED:1", "WITHDRAWN:null", "IMPORTED:2"),
                jdbc.query("SELECT result, revision FROM content_import WHERE path = ? ORDER BY imported_at", { rs, _ ->
                    "${rs.getString(1)}:${rs.getObject(2)}"
                }, CaseFiles.CHECKLIST),
            )
        }

        @Test
        fun `M2-12 a rollback from B to A imports A again with a greater revision`() {
            val b = valid.edit(CaseFiles.CHECKLIST, "Fictif proche ou pompe funèbre.", "Fictif proche, ou pompe funèbre.")
            importer.importContent(valid.tree(), COMMIT)
            importer.importContent(b.tree(), COMMIT)

            importer.importContent(valid.tree(), COMMIT)

            assertEquals(listOf("BURIAL_BE:PUBLISHED:3", "UNDECIDED:DRAFT:1"), checklists())
            assertEquals(
                "Fictif proche ou pompe funèbre.",
                jdbc.queryForObject(
                    "SELECT content -> 'steps' -> 1 -> 'who' ->> 'fr' FROM checklist WHERE destination = 'BURIAL_BE'",
                    String::class.java,
                ),
            )
        }

        @Test
        fun `M2-12 one invalid file among valid changes applies nothing, is rejected once and logged without its text`(
            output: CapturedOutput,
        ) {
            importer.importContent(valid.tree(), COMMIT)
            val invalid =
                valid
                    .edit(CaseFiles.CEMETERY, "Avenue Fictive 3", "Avenue Fictive 4")
                    .edit(CaseFiles.CHECKLIST, "fr: Fictif proche qui fait la démarche.", "fr: \"$SECRET proche qui fait la démarche. \"")

            assertEquals(
                ImportResult.Rejected(mapOf(CaseFiles.CHECKLIST to listOf("/steps/0/who/fr [trimmed]"))),
                importer.importContent(invalid.tree(), COMMIT),
            )
            // A restart with the same content: still one line.
            importer.importContent(invalid.tree(), COMMIT)

            assertEquals("Avenue Fictive 3, 1070 Anderlecht", jdbc.queryForObject("SELECT address FROM cemetery", String::class.java))
            assertEquals(0, count("SELECT count(*) FROM content_import WHERE revision > 1"))
            val rejected =
                jdbc.queryForMap(
                    "SELECT path, kind, content_key, errors::text AS errors, git_commit, revision FROM content_import " +
                        "WHERE result = 'REJECTED'",
                )
            assertEquals(
                mapOf(
                    "path" to CaseFiles.CHECKLIST,
                    "kind" to "CHECKLIST",
                    "content_key" to "bxl-inhumation",
                    "errors" to "{\"/steps/0/who/fr [trimmed]\"}",
                    "git_commit" to COMMIT,
                    "revision" to null,
                ),
                rejected,
            )
            assertTrue("Content import rejected: 1 invalid file(s), previous content kept" in output.out, output.out)
            assertTrue("Content import rejected ${CaseFiles.CHECKLIST}: /steps/0/who/fr [trimmed]" in output.out, output.out)
            assertFalse(SECRET in output.toString(), "the content never reaches a log")
        }

        @Test
        fun `M2-12 a file outside the content layout is logged but has no line, its path being no content path`(output: CapturedOutput) {
            val stray = valid.with("checklists/LISEZMOI.md", "Fictif")

            assertEquals(
                ImportResult.Rejected(mapOf("checklists/LISEZMOI.md" to listOf("[layout]"))),
                importer.importContent(stray.tree(), null),
            )

            assertEquals(0, count("SELECT count(*) FROM content_import"))
            assertEquals(0, count("SELECT count(*) FROM organization"))
            assertTrue("Content import rejected checklists/LISEZMOI.md: [layout]" in output.out, output.out)
        }

        @Test
        fun `M2-12 an empty content location or one without schemas withdraws nothing`(output: CapturedOutput) {
            importer.importContent(valid.tree(), COMMIT)

            // Changed files, so that the content needs a validation.
            val changed = valid.edit(CaseFiles.CEMETERY, "Avenue Fictive 3", "Avenue Fictive 4").tree().files

            assertEquals(ImportResult.Rejected(emptyMap()), importer.importContent(ContentTree(emptyList(), REPOSITORY_SCHEMAS), COMMIT))
            assertEquals(ImportResult.Rejected(emptyMap()), importer.importContent(ContentTree(changed, emptyList()), COMMIT))
            assertEquals(
                ImportResult.Rejected(emptyMap()),
                importer.importContent(ContentTree(changed, REPOSITORY_SCHEMAS.drop(1)), COMMIT),
            )
            // Unchanged files without their schemas: another fingerprint of the schemas, so a validation, which fails.
            assertEquals(ImportResult.Rejected(emptyMap()), importer.importContent(ContentTree(valid.tree().files, emptyList()), COMMIT))

            assertEquals(0, count("SELECT count(*) FROM content_import WHERE result <> 'IMPORTED'"))
            assertEquals(0, count("SELECT count(*) FROM checklist WHERE withdrawn_at IS NOT NULL"))
            assertTrue("no content file or no schema at the content location, previous content kept" in output.out, output.out)
            assertTrue("the content schemas are incomplete, previous content kept" in output.out, output.out)
        }

        @Test
        fun `M2-12 an authority and the cemetery that names it are imported together, and a call names the consulate`() {
            val manager = valid.text(CaseFiles.INTERCOMMUNALE).replace("Intercommunale Fictif d'inhumation", "Intercommunale Fictif bis")
            val together =
                valid
                    .with("directory/authorities/intercommunale-fictif-bis.yaml", manager)
                    .with(
                        BIS,
                        valid.text(CaseFiles.CEMETERY).replace("manager: intercommunale-fictif-test", "manager: intercommunale-fictif-bis"),
                    )

            assertEquals(ImportResult.Applied(8, 0, 0), importer.importContent(together.tree(), null))

            assertEquals(
                "intercommunale-fictif-bis",
                jdbc.queryForObject("SELECT manager_key FROM cemetery WHERE key = 'cimetiere-fictif-bis'", String::class.java),
            )
            val consulate =
                jdbc.queryForObject(
                    "SELECT id::text FROM organization WHERE content_key = 'consulat-fictif-test'",
                    String::class.java,
                )
            mockMvc.get("/api/v1/checklists/BRUSSELS/BURIAL_BE?lang=FR").andExpect {
                status { isOk() }
                jsonPath("$.steps[1].calls[2].kind") { value("CONSULATE") }
                jsonPath("$.steps[1].calls[2].organizationId") { value(consulate) }
            }
        }

        @Test
        fun `M2-12 never touches an organization of the back office`() {
            val mosque =
                jdbc.insertOrganization(
                    "Fictif Mosquée du back-office",
                    phones = """[{"number": "+3220000010", "label": "MAIN"}]""",
                )
            val before = jdbc.queryForMap("SELECT * FROM organization WHERE id = ?", mosque).toString()

            importer.importContent(valid.tree(), COMMIT)
            importer.importContent(valid.without(CaseFiles.CONSULATE).without(CaseFiles.CHECKLIST).tree(), COMMIT)

            assertEquals(before, jdbc.queryForMap("SELECT * FROM organization WHERE id = ?", mosque).toString())
        }

        @Test
        fun `M2-12 a second import started meanwhile waits for the lock, and nothing is imported twice`() {
            val pool = Executors.newFixedThreadPool(2)
            try {
                val imports =
                    dataSource.connection.use { lock ->
                        lock.autoCommit = false
                        lock.prepareStatement("SELECT pg_advisory_xact_lock(?)::text").use {
                            it.setLong(1, AdvisoryLocks.CONTENT_IMPORT)
                            it.executeQuery().close()
                        }
                        val started = List(2) { pool.submit<ImportResult> { importer.importContent(valid.tree(), COMMIT) } }
                        Thread.sleep(WAIT_MILLIS)
                        assertFalse(started.any { it.isDone }, "both imports wait for the lock")
                        lock.rollback()
                        started
                    }

                val results = imports.map { it.get(1, TimeUnit.MINUTES) }

                assertEquals(setOf(ImportResult.Applied(6, 0, 0), ImportResult.Unchanged(6)), results.toSet())
                assertEquals(6, count("SELECT count(*) FROM content_import"))
                assertEquals(2, count("SELECT count(*) FROM checklist"))
            } finally {
                pool.shutdownNow()
            }
        }

        @Test
        fun `M2-12 the content of the repository, as processResources embeds it, imports without rejection`() {
            val content = readContent(ContentProperties.DEFAULT_LOCATION)

            val result = importer.importContent(content, null)

            assertEquals(ImportResult.Applied(content.files.size, 0, 0), result)
            assertEquals(0, count("SELECT count(*) FROM content_import WHERE result = 'REJECTED'"))
            assertEquals(content.files.size, count("SELECT count(*) FROM content_import WHERE result = 'IMPORTED'"))
        }

        private fun lines(): List<Map<String, Any?>> =
            jdbc.queryForList("SELECT path, result, revision, git_commit FROM content_import ORDER BY path")

        private fun checklists(): List<String> =
            jdbc.query("SELECT destination, status, revision FROM checklist ORDER BY destination") { rs, _ ->
                "${rs.getString(1)}:${rs.getString(2)}:${rs.getInt(3)}"
            }

        private fun paths(sql: String): List<String> = jdbc.query(sql) { rs, _ -> rs.getString(1) }

        private fun count(sql: String): Int = checkNotNull(jdbc.queryForObject(sql, Int::class.java))

        private fun cemeteriesListed(): Int =
            mockMvc
                .get("/api/v1/cemeteries?lang=FR")
                .andExpect { status { isOk() } }
                .andReturn()
                .response.contentAsString
                .split("\"key\":\"cimetiere-fictif-")
                .size - 1

        private companion object {
            const val COMMIT = "abc1234"
            const val SECRET = "Fictif-Contenu-Secret"
            const val BIS = "directory/cemeteries/cimetiere-fictif-bis.yaml"
            const val WAIT_MILLIS = 500L

            /** The files of the valid case, in the order of their paths. */
            val CASE_PATHS =
                listOf(
                    CaseFiles.CHECKLIST,
                    CaseFiles.UNDECIDED,
                    CaseFiles.COMMUNE,
                    CaseFiles.INTERCOMMUNALE,
                    CaseFiles.CEMETERY,
                    CaseFiles.CONSULATE,
                )
        }
    }
