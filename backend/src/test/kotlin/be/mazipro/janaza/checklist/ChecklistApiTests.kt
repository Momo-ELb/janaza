package be.mazipro.janaza.checklist

import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.api.ApiExceptionHandler
import be.mazipro.janaza.content.CaseFiles
import be.mazipro.janaza.content.ContentCase
import be.mazipro.janaza.content.ContentKeysRepository
import be.mazipro.janaza.content.ContentProperties
import be.mazipro.janaza.content.frHash
import be.mazipro.janaza.content.importer.ContentImporter
import be.mazipro.janaza.removeImportedContent
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.matchesPattern
import org.hamcrest.Matchers.not
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.core.env.ConfigurableEnvironment
import org.springframework.core.env.Environment
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.MockMvcResultMatchersDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Clock
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * GET /api/v1/checklists/{region}/{destination} (M2-12 spec, sections 4 and 7), on the valid case of content-cases/ with
 * a Dutch text reviewed and another one to review. The shared context serves the published checklists only.
 */
class ChecklistApiTests
    @Autowired
    constructor(
        private val mockMvc: MockMvc,
        private val jdbc: JdbcTemplate,
        private val importer: ContentImporter,
        private val repository: ChecklistRepository,
        private val keys: ContentKeysRepository,
        private val clock: Clock,
        private val environment: Environment,
        handler: ApiExceptionHandler,
        @Qualifier("requestMappingHandlerAdapter") adapter: RequestMappingHandlerAdapter,
    ) : PostgisIntegrationTest() {
        /** The same controller with JANAZA_CONTENT_SERVE_DRAFTS=true, as in local, e2e, staging and the closed beta. */
        private val servingDrafts: MockMvc =
            MockMvcBuilders
                .standaloneSetup(ChecklistController(ChecklistService(repository, keys, ContentProperties(serveDrafts = true), clock)))
                .setControllerAdvice(handler)
                .setMessageConverters(*adapter.messageConverters.toTypedArray())
                .build()

        @BeforeEach
        fun importCase() {
            importer.importContent(CASE.tree(), null)
        }

        @AfterEach
        fun removeCase() {
            jdbc.removeImportedContent()
        }

        @Test
        fun `M2-12 A1 A2 N10 N11 answers the checklist in camelCase, with the language of each text and the fallback`() {
            mockMvc.get("$BURIAL?lang=NL").andExpect {
                status { isOk() }
                content { contentType(MediaType.APPLICATION_JSON) }
                jsonPath("$.region") { value("BRUSSELS") }
                jsonPath("$.destination") { value("BURIAL_BE") }
                jsonPath("$.revision") { value(1) }
                jsonPath("$.status") { value("PUBLISHED") }
                jsonPath("$.lang") { value("NL") }
                jsonPath("$.fallback") { value(true) }
                jsonPath(
                    "$.reviewers[*].id",
                ) { value(contains("pf-fictif-2026-10", "mosquee-fictif-2026-10", "association-fictif-2026-09")) }
                jsonPath("$.reviewers[0].type") { value("FUNERAL_HOME") }
                // N11: a partner is named only with its written consent (name_public); the others are not.
                jsonPath("$.reviewers[0].name") { value("Pompes funèbres Fictif") }
                jsonPath("$.reviewers[1].name") { value(nullValue()) }
                jsonPath("$.reviewers[2].name") { value(nullValue()) }
                jsonPath("$.reviewers[0].namePublic") { doesNotExist() }
                jsonPath("$.reviewers[0].reviewedAt") { value("2026-10-28") }
                jsonPath("$.oldestVerifiedAt") { value("2026-10-28") }
                jsonPath("$.stale") { value(false) }
                jsonPath("$.steps[*].id") { value(contains("fictif-constat", "fictif-declaration", "fictif-inhumation")) }
                // A reviewed translation is served, a translation to review falls back to French (S3).
                jsonPath("$.steps[0].who.text") { value("Fictieve naaste die de stap zet.") }
                jsonPath("$.steps[0].who.lang") { value("NL") }
                jsonPath("$.steps[0].title.text") { value("Fictif : faire constater le décès par un médecin") }
                jsonPath("$.steps[0].title.lang") { value("FR") }
                jsonPath("$.steps[0].moment") { value("NOW") }
                jsonPath("$.steps[0].deathPlaces") { value(contains("HOME", "OTHER")) }
                jsonPath("$.steps[0].details.text") { value("Fictif première ligne du détail.\nFictif deuxième ligne du détail.") }
                jsonPath("$.steps[0].where") { value(nullValue()) }
                jsonPath("$.steps[0].duration") { value(nullValue()) }
                jsonPath("$.steps[0].documents[0].role") { value("RECEIVE") }
                jsonPath("$.steps[0].documents[0].text.lang") { value("FR") }
                jsonPath("$.steps[0].cost.kind") { value("RANGE") }
                jsonPath("$.steps[0].cost.minEur") { value(0) }
                jsonPath("$.steps[0].cost.maxEur") { value(100) }
                jsonPath("$.steps[0].cost.note") { value(nullValue()) }
                jsonPath("$.steps[0].calls[0].kind") { value("FUNERAL_HOME") }
                jsonPath("$.steps[0].calls[0].organizationId") { value(nullValue()) }
                jsonPath("$.steps[0].sources[0].label") { value("Ordonnance Fictif du 29/11/2018, art. 3") }
                jsonPath("$.steps[0].sources[0].url") { value("https://www.example.org/ordonnance") }
                jsonPath("$.steps[0].verifiedAt") { value("2026-10-28") }
                jsonPath("$.steps[0].stale") { value(false) }
                jsonPath("$.steps[0].toVerify") { value(nullValue()) }
                jsonPath("$.steps[0].reviewedBy") { value(contains("pf-fictif-2026-10", "mosquee-fictif-2026-10")) }
                jsonPath("$.comparison") { value(nullValue()) }
                content { string(not(containsString("verified_at"))) }
                content { string(not(containsString("a_relire"))) }
            }
        }

        @Test
        fun `M2-12 A5 A6 S9 S10 answers the calls resolved in the directory, the places of death and the summary`() {
            val commune = idOf("commune-fictif-anderlecht")
            val consulate = idOf("consulat-fictif-test")
            val intercommunale = idOf("intercommunale-fictif-test")

            mockMvc.get("$BURIAL?lang=NL").andExpect {
                status { isOk() }
                // S10: without death places, the step applies to every place.
                jsonPath("$.steps[1].deathPlaces") { value(contains("HOSPITAL", "HOME", "OTHER")) }
                // S9: without key the app chooses; with a key, the active entry.
                jsonPath("$.steps[1].calls[0].organizationId") { value(nullValue()) }
                jsonPath("$.steps[1].calls[1].organizationId") { value(commune) }
                jsonPath("$.steps[1].calls[2].organizationId") { value(consulate) }
                jsonPath("$.steps[1].calls[2].cemeteryKey") { value(nullValue()) }
                jsonPath("$.steps[1].toVerify.ask.kind") { value("INTERCOMMUNALE") }
                jsonPath("$.steps[1].toVerify.ask.organizationId") { value(intercommunale) }
                jsonPath("$.steps[2].calls[0].cemeteryKey") { value("cimetiere-fictif-test") }
                jsonPath("$.steps[2].calls[0].organizationId") { value(nullValue()) }
                jsonPath("$.summary.delay.text.lang") { value("FR") }
                jsonPath("$.summary.cost.cost.kind") { value("RANGE") }
                jsonPath("$.summary.cost.cost.minEur") { value(2000) }
                jsonPath("$.summary.cost.cost.note.text") { value("Fictif coût qui dépend de la commune.") }
                jsonPath("$.summary.documents.items[0].role") { value("RECEIVE") }
                jsonPath("$.summary.attendance.toVerify.ask.cemeteryKey") { value("cimetiere-fictif-test") }
                jsonPath("$.summary.attendance.stale") { value(false) }
                jsonPath("$.summary.reviewedBy") { value(contains("pf-fictif-2026-10", "mosquee-fictif-2026-10")) }
            }
        }

        @Test
        fun `M2-12 S4 never falls back when French is asked`() {
            mockMvc.get("$BURIAL?lang=FR").andExpect {
                status { isOk() }
                jsonPath("$.lang") { value("FR") }
                jsonPath("$.fallback") { value(false) }
                jsonPath("$.steps[0].who.text") { value("Fictif proche qui fait la démarche.") }
            }
        }

        @Test
        fun `M2-12 S1 S2 a draft answers 404 like an absent destination when drafts are not served`() {
            val draft =
                mockMvc
                    .get("$BRUSSELS/UNDECIDED?lang=FR")
                    .andExpect { status { isNotFound() } }
                    .andReturn()
                    .response
            val absent =
                mockMvc
                    .get("$BRUSSELS/REPATRIATION_TR?lang=FR")
                    .andExpect { status { isNotFound() } }
                    .andReturn()
                    .response

            assertEquals(absent.contentAsString.replace("REPATRIATION_TR", "UNDECIDED"), draft.contentAsString)
            mockMvc.get("$BRUSSELS/UNDECIDED?lang=FR").andExpect {
                content { contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON) }
                jsonPath("$.type") { value("/problems/not-found") }
                jsonPath("$.detail") { value("No checklist for this region and destination") }
            }
        }

        @Test
        fun `M2-12 S8 when drafts are served, the draft answers with its status and the comparison of the region`() {
            servingDrafts.get("$BRUSSELS/UNDECIDED?lang=FR").andExpect {
                status { isOk() }
                jsonPath("$.status") { value("DRAFT") }
                jsonPath("$.destination") { value("UNDECIDED") }
                jsonPath("$.summary") { value(nullValue()) }
                jsonPath("$.comparison.length()") { value(1) }
                jsonPath("$.comparison[0].destination") { value("BURIAL_BE") }
                jsonPath("$.comparison[0].revision") { value(1) }
                jsonPath("$.comparison[0].status") { value("PUBLISHED") }
                jsonPath("$.comparison[0].reviewers.length()") { value(3) }
                jsonPath("$.comparison[0].reviewers[*].name") { value(contains("Pompes funèbres Fictif", null, null)) }
                jsonPath("$.comparison[0].summary.delay.text.text") { value("Fictif délai habituel entre le décès et l'inhumation.") }
                jsonPath("$.reviewers.length()") { value(0) }
            }
        }

        @ParameterizedTest(name = "{0}")
        @CsvSource(
            "'/BRUSSELS/BURIAL_BE', lang, is required",
            "'/BRUSSELS/BURIAL_BE?lang=EN', lang, 'must be one of FR, NL, AR, TR'",
            "'/BRUSSELS/BURIAL_BE?lang=fr', lang, 'must be one of FR, NL, AR, TR'",
            "'/XX/BURIAL_BE?lang=FR', region, 'must be one of BRUSSELS, FLANDERS, WALLONIA'",
            "'/brussels/BURIAL_BE?lang=FR', region, 'must be one of BRUSSELS, FLANDERS, WALLONIA'",
            "'/BRUSSELS/BURIAL?lang=FR', destination, " +
                "'must be one of BURIAL_BE, REPATRIATION_MA, REPATRIATION_TR, REPATRIATION_OTHER, UNDECIDED'",
        )
        fun `M2-12 answers 400 on an unknown region, destination or language, and on a missing language`(
            path: String,
            parameter: String,
            message: String,
        ) {
            mockMvc.get("/api/v1/checklists$path").andExpect {
                status { isBadRequest() }
                content { contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON) }
                jsonPath("$.type") { value("/problems/invalid-parameter") }
                jsonPath("$.errors.length()") { value(1) }
                jsonPath("$.errors[0].parameter") { value(parameter) }
                jsonPath("$.errors[0].message") { value(message) }
                noCaching()
            }
        }

        @Test
        fun `M2-12 answers 405 to a write and 406 without JSON, neither with ETag nor Cache-Control`() {
            mockMvc.post("$BURIAL?lang=FR").andExpect {
                status { isMethodNotAllowed() }
                jsonPath("$.type") { value("/problems/method-not-allowed") }
                noCaching()
            }
            // D1 of the e2e run: the 406 is found while writing the body of an answer that would have been cached.
            mockMvc.get("$BURIAL?lang=FR") { header(HttpHeaders.ACCEPT, "application/xml") }.andExpect {
                status { isNotAcceptable() }
                jsonPath("$.type") { value("/problems/not-acceptable") }
                noCaching()
            }
            val notAcceptable = http("GET", HttpHeaders.ACCEPT to "application/xml")
            assertEquals(406, notAcceptable.statusCode())
            assertTrue(notAcceptable.headers().firstValue(HttpHeaders.CACHE_CONTROL).isEmpty, "${notAcceptable.headers()}")
            assertTrue(notAcceptable.headers().firstValue(HttpHeaders.ETAG).isEmpty, "${notAcceptable.headers()}")
        }

        @Test
        fun `M2-12 N4 sends a strong ETag and no-cache, and 304 without body when the ETag is current`() {
            val response =
                mockMvc
                    .get("$BURIAL?lang=FR")
                    .andExpect {
                        status { isOk() }
                        header { string(HttpHeaders.CACHE_CONTROL, "no-cache") }
                        // Strong: no W/ prefix.
                        header { string(HttpHeaders.ETAG, matchesPattern("\"0[0-9a-f]{32}\"")) }
                        header { doesNotExist(HttpHeaders.VARY) }
                    }.andReturn()
                    .response
            val etag = checkNotNull(response.getHeader(HttpHeaders.ETAG))

            mockMvc.get("$BURIAL?lang=FR") { header(HttpHeaders.IF_NONE_MATCH, etag) }.andExpect {
                status { isNotModified() }
                content { string("") }
                header { string(HttpHeaders.ETAG, etag) }
                header { string(HttpHeaders.CACHE_CONTROL, "no-cache") }
            }
            val dutch =
                mockMvc
                    .get("$BURIAL?lang=NL")
                    .andReturn()
                    .response
                    .getHeader(HttpHeaders.ETAG)
            assertNotEquals(etag, dutch)
            mockMvc.get("$BURIAL?lang=NL") { header(HttpHeaders.IF_NONE_MATCH, etag) }.andExpect { status { isOk() } }
        }

        @Test
        fun `M2-12 a problem has neither ETag nor Cache-Control`() {
            mockMvc.get("$BRUSSELS/REPATRIATION_MA?lang=FR").andExpect {
                status { isNotFound() }
                noCaching()
            }
        }

        @Test
        fun `M2-12 HEAD answers as GET, without body`() {
            val get = http("GET")
            val head = http("HEAD")

            assertEquals(200, head.statusCode())
            assertEquals("", head.body())
            assertTrue(get.body().isNotEmpty())
            assertNotNull(get.headers().firstValue(HttpHeaders.ETAG).orElse(null))
            assertEquals(get.headers().firstValue(HttpHeaders.ETAG), head.headers().firstValue(HttpHeaders.ETAG))
            assertEquals(get.headers().firstValue(HttpHeaders.CACHE_CONTROL), head.headers().firstValue(HttpHeaders.CACHE_CONTROL))
        }

        @Test
        fun `M2-12 N4 HEAD with a current If-None-Match answers 304, and with an old one 200`() {
            val etag = http("GET").headers().firstValue(HttpHeaders.ETAG).orElseThrow()

            val current = http("HEAD", HttpHeaders.IF_NONE_MATCH to etag)
            val old = http("HEAD", HttpHeaders.IF_NONE_MATCH to "\"0${"0".repeat(32)}\"")

            assertEquals(304, current.statusCode())
            assertEquals("", current.body())
            assertEquals(etag, current.headers().firstValue(HttpHeaders.ETAG).orElse(null))
            assertEquals(200, old.statusCode())
            assertEquals(etag, old.headers().firstValue(HttpHeaders.ETAG).orElse(null))
        }

        @Test
        fun `M2-12 the tests read no infra env file, and serve the published checklists only`() {
            val sources = (environment as ConfigurableEnvironment).propertySources.map { it.name }

            assertTrue(sources.none { ".env" in it }, "$sources")
            assertEquals(false, environment.getProperty("janaza.content.serve-drafts", Boolean::class.java))
        }

        private fun MockMvcResultMatchersDsl.noCaching() {
            header { doesNotExist(HttpHeaders.ETAG) }
            header { doesNotExist(HttpHeaders.CACHE_CONTROL) }
        }

        private fun idOf(contentKey: String): String =
            checkNotNull(jdbc.queryForObject("SELECT id::text FROM organization WHERE content_key = ?", String::class.java, contentKey))

        private fun http(
            method: String,
            vararg headers: Pair<String, String>,
        ): HttpResponse<String> {
            val port = environment.getRequiredProperty("local.server.port")
            val request =
                HttpRequest
                    .newBuilder(URI("http://localhost:$port$BURIAL?lang=FR"))
                    .method(method, HttpRequest.BodyPublishers.noBody())
                    .apply { headers.forEach { (name, value) -> header(name, value) } }
                    .build()
            return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString())
        }

        private companion object {
            const val BRUSSELS = "/api/v1/checklists/BRUSSELS"
            const val BURIAL = "$BRUSSELS/BURIAL_BE"

            /** The valid case, with the Dutch of one text reviewed by a native speaker. */
            val CASE: ContentCase by lazy {
                val who = "Fictif proche qui fait la démarche."
                ContentCase.load("valid").edit(
                    CaseFiles.CHECKLIST,
                    "fr: $who\n      nl: { status: a_traduire }",
                    "fr: $who\n      nl:\n        status: relu\n        text: Fictieve naaste die de stap zet.\n" +
                        "        fr_hash: ${frHash(who)}\n        reviewed_by: traducteur natif NL Fictif\n        reviewed_at: 2026-10-28",
                )
            }
        }
    }
