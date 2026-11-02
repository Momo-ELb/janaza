package be.mazipro.janaza.api

import be.mazipro.janaza.FixedClockConfiguration
import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.TestIdToken
import be.mazipro.janaza.TestcontainersConfiguration
import be.mazipro.janaza.insertAccount
import be.mazipro.janaza.insertOrganization
import be.mazipro.janaza.insertPublisher
import be.mazipro.janaza.security.InternalToken
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.Pattern
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockHttpServletRequestDsl
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.MockMvcResultMatchersDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping
import java.net.URI
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The problems that Spring MVC builds itself get a type of the API (M2-13, section 8; review point D1 of sprint 1):
 * a missing required parameter, a parameter refused by a validation annotation, 405, 406 and 415. Nothing of Spring's
 * own message reaches the client.
 *
 * The 405 and OPTIONS cases run on every GET route of /api/v1 at the time of the test, so the routes of later tasks are
 * covered as they arrive; the 415 case runs on POST /api/v1/reports (M2-14). [Probe], a controller of this test only,
 * adds the validation annotations that no route uses yet, in this test's own context (the shared context, and so
 * OpenApiDocumentTests, never sees it).
 *
 * Since M2-15 (deny by default), the probe and the account, publisher and admin routes need a token, and the admin routes
 * an admin: the requests are signed in as an admin of this test, whom the public routes ignore. Since M2-21, that admin is
 * also an active publisher, and the requests carry the internal token, for the GET routes of the portal and the page.
 */
@Import(TestcontainersConfiguration::class, FixedClockConfiguration::class, DefaultProblemsTests.ProbeConfiguration::class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DefaultProblemsTests
    @Autowired
    constructor(
        private val mockMvc: MockMvc,
        @Qualifier("requestMappingHandlerMapping") private val handlerMapping: RequestMappingHandlerMapping,
        private val jdbc: JdbcTemplate,
    ) : PostgisIntegrationTest() {
        /** The methods of each route pattern under /api/v1, and so which ones it refuses. */
        private val methodsByPattern: Map<String, Set<HttpMethod>> by lazy {
            handlerMapping.handlerMethods.keys
                .flatMap { info ->
                    info.patternValues.map {
                        it to
                            info.methodsCondition.methods.map { method -> HttpMethod.valueOf(method.name) }
                    }
                }.filter { (pattern, _) -> pattern.startsWith("/api/v1/") }
                .groupBy({ it.first }, { it.second })
                .mapValues { (_, methods) -> methods.flatten().toSet() }
        }

        /** The GET routes, with their path variables filled in: any value reaches the 405 and OPTIONS answers. */
        fun getRoutes(): List<String> =
            methodsByPattern
                .filterValues { HttpMethod.GET in it }
                .keys
                .map { it.replace(PATH_VARIABLE, "x") }
                .sorted()

        @BeforeAll
        fun givenAnAdmin() {
            // Also an active publisher: the publisher routes have GET operations since M2-21.
            val account = jdbc.insertAccount(ADMIN_UID, admin = true)
            jdbc.insertPublisher(jdbc.insertOrganization(ORGANIZATION), accountId = account)
        }

        @AfterAll
        fun deleteTheAdmin() {
            jdbc.update("DELETE FROM publisher WHERE organization_id IN (SELECT id FROM organization WHERE name = ?)", ORGANIZATION)
            jdbc.update("DELETE FROM organization WHERE name = ?", ORGANIZATION)
            jdbc.update("DELETE FROM account WHERE firebase_uid = ?", ADMIN_UID)
        }

        @Test
        fun `M2-13 the probe routes are under api v1 in this context only`() {
            assertTrue(getRoutes().containsAll(listOf("$PROBE/items", "$PROBE/items/x")), "${getRoutes()}")
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("getRoutes")
        fun `M2-13 D1 answers 405 with Allow when a route does not accept the method`(path: String) {
            val accepted = methodsByPattern.getValue(methodsByPattern.keys.single { it.replace(PATH_VARIABLE, "x") == path })
            (listOf(HttpMethod.POST, HttpMethod.PUT, HttpMethod.PATCH, HttpMethod.DELETE) - accepted).forEach { method ->
                mockMvc.request(method, URI(path)) { signedIn() }.andExpect {
                    status { isMethodNotAllowed() }
                    header { string(HttpHeaders.ALLOW, containsString("GET")) }
                    header { string("X-Content-Type-Options", "nosniff") }
                    problem(path, "/problems/method-not-allowed", "Method not allowed", 405, "This URL does not accept this HTTP method")
                    content { string(not(containsString("Request method"))) }
                    content { string(not(containsString(method.name()))) }
                }
            }
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("getRoutes")
        fun `M2-13 keeps Spring's answer to OPTIONS on an existing route`(path: String) {
            mockMvc.request(HttpMethod.OPTIONS, URI(path)) { signedIn() }.andExpect {
                status { isOk() }
                header { string(HttpHeaders.ALLOW, containsString("GET")) }
            }
        }

        @Test
        fun `M2-13 keeps Spring's answer to HEAD on an existing route`() {
            // MockMvc keeps the body of a HEAD response; the servlet container drops it.
            mockMvc.request(HttpMethod.HEAD, URI("$PROBE/items?lang=FR")) { signedIn() }.andExpect { status { isOk() } }
        }

        @Test
        fun `M2-13 D1 reports a missing required parameter as required`() {
            mockMvc.get("$PROBE/items") { signedIn() }.andExpect {
                status { isBadRequest() }
                invalidParameter("$PROBE/items", "lang: is required")
                jsonPath("$.errors.length()") { value(1) }
                jsonPath("$.errors[0].parameter") { value("lang") }
                jsonPath("$.errors[0].message") { value("is required") }
            }
        }

        @Test
        fun `M2-13 D1 reports a missing required parameter of an application route as required`() {
            mockMvc.get("/api/v1/checklists/BRUSSELS/BURIAL_BE").andExpect {
                status { isBadRequest() }
                invalidParameter("/api/v1/checklists/BRUSSELS/BURIAL_BE", "lang: is required")
            }
            mockMvc.get("/api/v1/organizations/0192f0c4-7d1e-7c3a-9b2e-5a1f3c4d5e6f").andExpect {
                status { isBadRequest() }
                invalidParameter("/api/v1/organizations/0192f0c4-7d1e-7c3a-9b2e-5a1f3c4d5e6f", "lang: is required")
            }
        }

        @Test
        fun `M2-13 D1 reports each parameter that a validation annotation refuses, on its own name`() {
            mockMvc.get("$PROBE/items?lang=FR&limit=0&country=mar") { signedIn() }.andExpect {
                status { isBadRequest() }
                invalidParameter("$PROBE/items", "limit: invalid value; country: invalid value")
                jsonPath("$.errors.length()") { value(2) }
                jsonPath("$.errors[0].parameter") { value("limit") }
                jsonPath("$.errors[1].parameter") { value("country") }
                jsonPath("$.errors[1].message") { value("invalid value") }
            }
            mockMvc.get("$PROBE/items/Bad_Key") { signedIn() }.andExpect {
                status { isBadRequest() }
                invalidParameter("$PROBE/items/Bad_Key", "key: invalid value")
            }
            mockMvc.get("$PROBE/items?lang=FR&limit=100&country=MA") { signedIn() }.andExpect { status { isOk() } }
        }

        @ParameterizedTest
        @ValueSource(strings = ["application/xml", "text/html", "image/png"])
        fun `M2-13 D1 answers 406 in application problem json whatever the client accepts`(accept: String) {
            mockMvc
                .get("$PROBE/items?lang=FR") {
                    signedIn()
                    header(HttpHeaders.ACCEPT, accept)
                }.andExpect {
                    status { isNotAcceptable() }
                    problem(
                        "$PROBE/items",
                        "/problems/not-acceptable",
                        "Not acceptable",
                        406,
                        "This resource is only available as application/json",
                    )
                    content { string(not(containsString(accept))) }
                }
        }

        @Test
        fun `M2-13 M2-14 D1 answers 415 with Accept application json to a report in another format`() {
            listOf("text/plain", "application/xml", "application/x-www-form-urlencoded").forEach { type ->
                mockMvc
                    .post(REPORTS) {
                        contentType = MediaType.parseMediaType(type)
                        content = "type=OTHER"
                    }.andExpect {
                        status { isUnsupportedMediaType() }
                        header { string(HttpHeaders.ACCEPT, "application/json") }
                        problem(
                            REPORTS,
                            "/problems/unsupported-media-type",
                            "Unsupported media type",
                            415,
                            "The request body must be application/json",
                        )
                        content { string(not(containsString(type))) }
                    }
            }
            // The same body in JSON reaches the endpoint, which refuses it for what it says.
            mockMvc
                .post(REPORTS) {
                    contentType = MediaType.APPLICATION_JSON
                    content = """{"type": "OTHER"}"""
                }.andExpect {
                    status { isBadRequest() }
                    jsonPath("$.errors[0].parameter") { value("target") }
                }
        }

        @Test
        fun `M2-13 D1 no error response under api v1 is about blank`() {
            val failures =
                listOf(
                    mockMvc.get("$PROBE/items") { signedIn() },
                    mockMvc.get("$PROBE/items?lang=FR&limit=abc") { signedIn() },
                    mockMvc.get("$PROBE/items?lang=FR&limit=0") { signedIn() },
                    mockMvc.get("$PROBE/items/Bad_Key") { signedIn() },
                    mockMvc.get("$PROBE/items?lang=FR") {
                        signedIn()
                        header(HttpHeaders.ACCEPT, "application/xml")
                    },
                    mockMvc.request(HttpMethod.DELETE, URI("$PROBE/items")) { signedIn() },
                    mockMvc.post(REPORTS) {
                        contentType = MediaType.TEXT_PLAIN
                        content = "Fictif"
                    },
                    mockMvc.post(REPORTS) {
                        contentType = MediaType.APPLICATION_JSON
                        content = "{"
                    },
                    mockMvc.get("/api/v1/checklists/BRUSSELS/BURIAL_BE"),
                    mockMvc.get("/api/v1/cemeteries?lang=XX"),
                    mockMvc.get("/api/v1/no-such-route"),
                    mockMvc.get("/api/v1/no-such-route") { signedIn() },
                    mockMvc.request(HttpMethod.PUT, URI("/api/v1/no-such-route")) { signedIn() },
                    mockMvc.get("/api/v1/admin/publishers") { header(HttpHeaders.AUTHORIZATION, TestIdToken().bearer()) },
                ).map { it.andReturn().response }

            failures.forEach { response ->
                assertTrue(response.status >= 400, "${response.status}")
                assertTrue(response.contentType.orEmpty().startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE), response.contentType)
                assertFalse("about:blank" in response.contentAsString, response.contentAsString)
                assertTrue(""""type":"/problems/""" in response.contentAsString, response.contentAsString)
            }
        }

        private fun MockHttpServletRequestDsl.signedIn() {
            header(HttpHeaders.AUTHORIZATION, ADMIN)
            // The internal routes need theirs (M2-19, M2-21); every other route ignores it.
            header(InternalToken.HEADER, INTERNAL_TOKEN)
        }

        private fun MockMvcResultMatchersDsl.problem(
            path: String,
            type: String,
            title: String,
            status: Int,
            detail: String,
        ) {
            content { contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON) }
            jsonPath("$.type") { value(type) }
            jsonPath("$.title") { value(title) }
            jsonPath("$.status") { value(status) }
            jsonPath("$.detail") { value(detail) }
            jsonPath("$.instance") { value(path) }
            // Nothing else: no Spring message, no media types, no method.
            jsonPath("$.length()") { value(5) }
        }

        private fun MockMvcResultMatchersDsl.invalidParameter(
            path: String,
            detail: String,
        ) {
            content { contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON) }
            jsonPath("$.type") { value("/problems/invalid-parameter") }
            jsonPath("$.title") { value("Invalid parameter") }
            jsonPath("$.status") { value(400) }
            jsonPath("$.detail") { value(detail) }
            jsonPath("$.instance") { value(path) }
            jsonPath("$.length()") { value(6) }
        }

        @TestConfiguration(proxyBeanMethods = false)
        class ProbeConfiguration {
            @Bean
            fun defaultProblemsProbe(): Probe = Probe()
        }

        /** Nested in a test class, so component scanning skips it: only [ProbeConfiguration] maps it, in this test's context. */
        @RestController
        @RequestMapping(PROBE)
        class Probe {
            @GetMapping("/items")
            fun items(
                @RequestParam lang: String,
                @RequestParam @Min(1) @Max(100) limit: Int = 50,
                @RequestParam @Pattern(regexp = "^[A-Z]{2}$") country: String? = null,
            ): Map<String, Any?> = mapOf("lang" to lang, "limit" to limit, "country" to country)

            @GetMapping("/items/{key}")
            fun item(
                @PathVariable @Pattern(regexp = "^[a-z0-9]+(-[a-z0-9]+)*$") key: String,
            ): Map<String, Any> = mapOf("key" to key)
        }

        companion object {
            const val PROBE = "/api/v1/default-problems-probe"
            const val REPORTS = "/api/v1/reports"
            private const val ADMIN_UID = "test-uid-default-problems"
            private const val ORGANIZATION = "Fictif Mosquée des problèmes par défaut"

            /** The internal token of the tests (build.gradle.kts). */
            private const val INTERNAL_TOKEN = "test-only-internal-token-0123456789abcdef"
            private val ADMIN = TestIdToken(uid = ADMIN_UID).bearer()
            private val PATH_VARIABLE = Regex("""\{[^}]+}""")
        }
    }
