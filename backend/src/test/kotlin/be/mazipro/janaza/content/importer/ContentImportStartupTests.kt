package be.mazipro.janaza.content.importer

import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.content.CaseFiles
import be.mazipro.janaza.content.ContentCase
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.DefaultApplicationArguments
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.core.env.Environment
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The backend starts with a rejected content (ADR 0006, amendment of 2026-10-29; M2-12 spec, section 3): this context
 * imports, at startup, the valid case with one invalid checklist. Its own database: nothing was imported before.
 */
@ExtendWith(OutputCaptureExtension::class)
class ContentImportStartupTests
    @Autowired
    constructor(
        private val runner: ContentImportRunner,
        private val jdbc: JdbcTemplate,
        private val environment: Environment,
    ) : PostgisIntegrationTest() {
        @Test
        fun `M2-12 the backend starts and is ready with a rejected content, which is recorded once`() {
            assertEquals(200, get("/actuator/health/readiness").statusCode())
            assertEquals(
                listOf(
                    mapOf(
                        "path" to CaseFiles.CHECKLIST,
                        "result" to "REJECTED",
                        "errors" to "{\"/steps/0/who/fr [trimmed]\"}",
                        "git_commit" to "abc1234",
                    ),
                ),
                jdbc.queryForList("SELECT path, result, errors::text AS errors, git_commit FROM content_import"),
            )
            listOf("organization", "cemetery", "checklist").forEach {
                assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM $it", Int::class.java), it)
            }
            assertEquals(404, get("/api/v1/checklists/BRUSSELS/BURIAL_BE?lang=FR").statusCode())
        }

        @Test
        fun `M2-12 a restart logs the rejection again without the text, and adds no line`(output: CapturedOutput) {
            runner.run(DefaultApplicationArguments())

            assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM content_import", Int::class.java))
            assertTrue("Content import rejected: 1 invalid file(s), previous content kept" in output.out, output.out)
            assertTrue("${CaseFiles.CHECKLIST}: /steps/0/who/fr [trimmed]" in output.out, output.out)
            assertFalse(SECRET in output.toString())
        }

        private fun get(path: String): HttpResponse<String> {
            val port = environment.getRequiredProperty("local.server.port")
            val request = HttpRequest.newBuilder(URI("http://localhost:$port$path")).GET().build()
            return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString())
        }

        companion object {
            private const val SECRET = "Fictif-Contenu-Secret"

            private val content: Path by lazy {
                val invalid =
                    ContentCase
                        .load("valid")
                        .edit(
                            CaseFiles.CHECKLIST,
                            "fr: Fictif proche qui fait la démarche.",
                            "fr: \"$SECRET proche qui fait la démarche. \"",
                        )
                invalid.writeTo(Files.createTempDirectory("janaza-content-"))
            }

            @JvmStatic
            @DynamicPropertySource
            fun invalidContent(registry: DynamicPropertyRegistry) {
                registry.add("janaza.content.location") { content.toUri().toString() }
                registry.add("janaza.content.git-commit") { "abc1234" }
            }

            @OptIn(ExperimentalPathApi::class)
            @JvmStatic
            @AfterAll
            fun removeContent() {
                content.deleteRecursively()
            }
        }
    }
