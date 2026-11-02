package be.mazipro.janaza.security

import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.TestFirebase
import be.mazipro.janaza.TestIdToken
import be.mazipro.janaza.report.ReportRateLimiter
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.Arguments.arguments
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.autoconfigure.error.BasicErrorController
import org.springframework.context.ApplicationContext
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.request
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.servlet.mvc.method.RequestMappingInfoHandlerMapping
import java.net.URI
import kotlin.test.assertEquals

/**
 * Deny by default (M2-15 spec, section 4.1; tech-lead review of sprint 1): every route needs a valid Firebase ID token but
 * the public ones, which ignore the Authorization header. An unknown route answers 401 without a token, 404 with one; an
 * unknown route under a public prefix stays 404. Nothing outside the public routes may be cached. Rolled back: an
 * authenticated GET /api/v1/me creates an account.
 */
@Transactional
class DenyByDefaultTests
    @Autowired
    constructor(
        private val mockMvc: MockMvc,
        private val reportRateLimiter: ReportRateLimiter,
        private val context: ApplicationContext,
    ) : PostgisIntegrationTest() {
        @BeforeEach
        fun refillTheReportLimit() {
            reportRateLimiter.reset()
        }

        @ParameterizedTest(name = "{0} {1}")
        @MethodSource("protectedRoutes")
        fun `M2-15 answers 401 without a token on every route that is not public, unknown ones included`(
            method: HttpMethod,
            path: String,
        ) {
            mockMvc.request(method, URI(path)).andExpect {
                status { isUnauthorized() }
                header { string(HttpHeaders.WWW_AUTHENTICATE, "Bearer") }
                header { string(HttpHeaders.CACHE_CONTROL, NO_STORE) }
                if (method != HttpMethod.HEAD) jsonPath("$.type") { value("/problems/unauthenticated") }
            }
        }

        @ParameterizedTest(name = "{0} {1}")
        @MethodSource("publicRoutes")
        fun `M2-15 B6 answers the public routes without 401, even with an invalid Authorization header`(
            method: HttpMethod,
            path: String,
            status: Int,
        ) {
            listOf(null, "Bearer not-a-jwt", TestIdToken(signingKey = TestFirebase.otherKey).bearer()).forEach { authorization ->
                mockMvc
                    .request(method, URI(path)) {
                        authorization?.let { header(HttpHeaders.AUTHORIZATION, it) }
                        if (method == HttpMethod.POST) {
                            contentType = MediaType.APPLICATION_JSON
                            content = """{"type": "OTHER"}"""
                        }
                    }.andExpect {
                        status { isEqualTo(status) }
                        header { doesNotExist(HttpHeaders.WWW_AUTHENTICATE) }
                    }
            }
        }

        @Test
        fun `M2-15 answers 404 to an unknown route once authenticated, never cached`() {
            listOf("/api/v1/inconnue", "/api/v2/inconnue", "/inconnue", "/actuator/env", "/api/v1/me/inconnue").forEach { path ->
                mockMvc.get(path) { header(HttpHeaders.AUTHORIZATION, TestIdToken().bearer()) }.andExpect {
                    status { isNotFound() }
                    jsonPath("$.type") { value("/problems/not-found") }
                    header { string(HttpHeaders.CACHE_CONTROL, NO_STORE) }
                }
            }
        }

        @Test
        fun `M2-15 keeps 404 for an unknown route under a public prefix, without a token and without Cache-Control`() {
            val paths = listOf("/api/v1/organizations/x/y", "/api/v1/cemeteries/x/y", "/api/v1/communes/x", "/api/v1/checklists/x/y/z")
            paths.forEach { path ->
                mockMvc.get(path).andExpect {
                    status { isNotFound() }
                    header { doesNotExist(HttpHeaders.CACHE_CONTROL) }
                }
            }
        }

        @Test
        fun `M2-15 M2-21 forbids caching the account, its errors, and the routes that carry announcements`() {
            mockMvc.get("/api/v1/me") { header(HttpHeaders.AUTHORIZATION, TestIdToken().bearer()) }.andExpect {
                status { isOk() }
                header { string(HttpHeaders.CACHE_CONTROL, NO_STORE) }
            }
            // The public feed and the internal page (M2-21), their errors included: the feed without a criterion of place, and
            // the internal page without the internal token (M2-19).
            listOf(
                "/api/v1/announcements?commune=21004" to 200,
                "/api/v1/announcements" to 400,
                "/api/v1/internal/announcements/Fictif0Sid" to 404,
            ).forEach { (path, expected) ->
                mockMvc.get(path).andExpect {
                    status { isEqualTo(expected) }
                    header { string(HttpHeaders.CACHE_CONTROL, NO_STORE) }
                }
            }
            mockMvc.get("/api/v1/communes").andExpect {
                status { isOk() }
                header { string(HttpHeaders.CACHE_CONTROL, "no-cache") }
            }
        }

        @Test
        fun `M2-15 S4 no public route writes but the anonymous report, internal routes aside`() {
            // Every route of the application at the time of the test, so that a public write route added later fails here
            // (tech-lead review of M2-23). A mapping without a method condition answers every method. Spring Boot's error
            // page aside: it renders the error of a request forwarded to /error, and writes nothing.
            val publicWrites =
                context
                    .getBeansOfType(RequestMappingInfoHandlerMapping::class.java)
                    .values
                    .flatMap { it.handlerMethods.entries }
                    .filterNot { (_, method) -> method.beanType == BasicErrorController::class.java }
                    .map { (info, _) -> info }
                    .flatMap { info ->
                        val methods =
                            info.methodsCondition.methods
                                .map { it.name }
                                .ifEmpty { WRITE_METHODS }
                        info.patternValues.flatMap { pattern -> methods.filter { it in WRITE_METHODS }.map { it to pattern } }
                    }.filter { (method, pattern) ->
                        val request = MockHttpServletRequest(method, pattern.replace(PATH_VARIABLE, "x"))
                        SecurityConfiguration.PUBLIC_PATHS.matches(request) && !SecurityConfiguration.INTERNAL_PATHS.matches(request)
                    }.map { (method, pattern) -> "$method $pattern" }
                    .toSet()

            assertEquals(setOf("POST /api/v1/reports"), publicWrites)
        }

        @ParameterizedTest
        @ValueSource(
            strings = [
                "/api/v1/internal",
                "/api/v1/internal/",
                "/api/v1/internal/announcements/AbCdEfGhIj",
                "/api/v1/internal/announcements/AbCdEfGhIj/",
                "/api/v1/%69nternal/announcements/AbCdEfGhIj",
            ],
        )
        fun `P5 the internal routes and their variants are matched by the one rule of the internal routes`(path: String) {
            // Public for Spring Security, guarded by the internal token (M2-19): 404 without it, never 401, never a 200.
            mockMvc.get(URI(path)).andExpect {
                status { isNotFound() }
                header { string(HttpHeaders.CACHE_CONTROL, NO_STORE) }
            }
        }

        @ParameterizedTest
        @ValueSource(strings = ["/api/v1//internal/announcements/AbCdEfGhIj", "/api/v1/internal;x=1/announcements/AbCdEfGhIj"])
        fun `P5 the firewall refuses the variants of the internal routes that could pass one rule and not another`(path: String) {
            mockMvc.get(URI(path)).andExpect {
                status { isBadRequest() }
                jsonPath("$.type") { value("/problems/request-rejected") }
            }
        }

        companion object {
            private const val NO_STORE = "no-cache, no-store, max-age=0, must-revalidate"
            private val WRITE_METHODS = listOf("POST", "PUT", "PATCH", "DELETE")
            private val PATH_VARIABLE = Regex("\\{[^}]*}")

            @JvmStatic
            fun protectedRoutes(): List<Arguments> =
                listOf(
                    arguments(HttpMethod.GET, "/api/v1/me"),
                    arguments(HttpMethod.POST, "/api/v1/me/invitation"),
                    arguments(HttpMethod.GET, "/api/v1/admin/publishers"),
                    arguments(HttpMethod.POST, "/api/v1/admin/publishers"),
                    arguments(HttpMethod.GET, "/api/v1/publisher/announcements"),
                    arguments(HttpMethod.GET, "/api/v1/inconnue"),
                    arguments(HttpMethod.DELETE, "/api/v1/inconnue"),
                    arguments(HttpMethod.HEAD, "/api/v1/inconnue"),
                    arguments(HttpMethod.GET, "/api/v2/inconnue"),
                    arguments(HttpMethod.GET, "/inconnue"),
                    arguments(HttpMethod.GET, "/"),
                    arguments(HttpMethod.GET, "/api/v1/reports/x"),
                    arguments(HttpMethod.GET, "/api/v1/announcementsx"),
                    arguments(HttpMethod.GET, "/actuator/env"),
                    arguments(HttpMethod.GET, "/actuator/healthx"),
                    arguments(HttpMethod.GET, "/v3/api-docsx"),
                    // Paths are case-sensitive, for Spring Security as for Spring MVC: no internal route either.
                    arguments(HttpMethod.GET, "/api/v1/INTERNAL/announcements/AbCdEfGhIj"),
                )

            @JvmStatic
            fun publicRoutes(): List<Arguments> =
                listOf(
                    arguments(HttpMethod.GET, "/api/v1/communes", 200),
                    arguments(HttpMethod.GET, "/api/v1/organizations?lang=FR", 200),
                    arguments(HttpMethod.GET, "/api/v1/cemeteries?lang=FR", 200),
                    // No content is imported in the tests.
                    arguments(HttpMethod.GET, "/api/v1/checklists/BRUSSELS/BURIAL_BE?lang=FR", 404),
                    // An anonymous report stays possible: here refused for its missing target, never for its token.
                    arguments(HttpMethod.POST, "/api/v1/reports", 400),
                    arguments(HttpMethod.GET, "/api/v1/reports", 405),
                    // The public feed: here refused for its missing criterion of place, never for its token (M2-21).
                    arguments(HttpMethod.GET, "/api/v1/announcements", 400),
                    arguments(HttpMethod.GET, "/api/v1/internal/announcements/Fictif0Sid", 404),
                    arguments(HttpMethod.GET, "/v3/api-docs", 200),
                    arguments(HttpMethod.GET, "/swagger-ui.html", 302),
                    arguments(HttpMethod.GET, "/actuator/health", 200),
                    arguments(HttpMethod.GET, "/actuator/health/liveness", 200),
                )
        }
    }
