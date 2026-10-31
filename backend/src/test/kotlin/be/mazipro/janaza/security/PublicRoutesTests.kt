package be.mazipro.janaza.security

import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.TEST_NOW
import be.mazipro.janaza.TestFirebase
import be.mazipro.janaza.TestIdToken
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.MockMvcResultMatchersDsl
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request
import org.springframework.transaction.annotation.Transactional
import java.net.URI
import java.time.Duration
import kotlin.test.assertEquals

/**
 * The public routes ignore the Authorization header (StageKamp ADR 0006; M2-15 spec, section 4.1): an expired token never
 * breaks a public read. Rolled back: an authenticated GET /api/v1/me creates an account.
 */
@Transactional
class PublicRoutesTests
    @Autowired
    constructor(
        private val mockMvc: MockMvc,
    ) : PostgisIntegrationTest() {
        @ParameterizedTest
        @MethodSource("authorizations")
        fun `answer as usual whatever the Authorization header`(authorization: String) {
            listOf("/actuator/health", "/v3/api-docs").forEach { path ->
                mockMvc.get(path) { header(HttpHeaders.AUTHORIZATION, authorization) }.andExpect { status { isOk() } }
            }
            // A public route of the API answers as usual (M2-13), and an unknown one under a public prefix is not found,
            // never unauthenticated.
            mockMvc.get("/api/v1/communes") { header(HttpHeaders.AUTHORIZATION, authorization) }.andExpect { status { isOk() } }
            mockMvc.get("/api/v1/cemeteries/no/such/route") { header(HttpHeaders.AUTHORIZATION, authorization) }.andExpect {
                status { isNotFound() }
                content { contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON) }
                jsonPath("$.type") { value("/problems/not-found") }
            }
        }

        @Test
        fun `keep their caching headers, unlike the account routes`() {
            mockMvc.get("/v3/api-docs").andExpect {
                status { isOk() }
                header { doesNotExist(HttpHeaders.CACHE_CONTROL) }
                header { string("X-Content-Type-Options", "nosniff") }
            }
            mockMvc.get("/api/v1/me") { header(HttpHeaders.AUTHORIZATION, "Bearer ${TestIdToken().signed()}") }.andExpect {
                header { string(HttpHeaders.CACHE_CONTROL, NO_STORE) }
            }
        }

        @Test
        fun `answer 400 problem details to the URLs that the firewall refuses, with the security headers of a public route`() {
            assertRejected(mockMvc.get(URI("/api/v1/cemeteries;jsessionid=abc"))) {
                // The path parameter aside, a public route: no Cache-Control, like any of its responses.
                header { doesNotExist(HttpHeaders.CACHE_CONTROL) }
            }
        }

        @ParameterizedTest
        @ValueSource(strings = ["/api//v1/cemeteries", "/api/./v1/cemeteries", "/api/v1/%2e%2e/cemeteries"])
        fun `answer 400 problem details to the URLs that the firewall refuses, never cached when they name no public route`(path: String) {
            // M2-15: deny by default, so a path that matches no public route is answered as a protected one.
            assertRejected(mockMvc.get(URI(path))) { header { string(HttpHeaders.CACHE_CONTROL, NO_STORE) } }
        }

        @Test
        fun `answer 400 problem details to the root URL written with two slashes, with the security headers`() {
            // java.net.URI reads "//" as an empty authority: the request URI is set as the client sends it.
            assertRejected(mockMvc.get("/") { with { it.apply { requestURI = "//" } } }) {
                header { string(HttpHeaders.CACHE_CONTROL, NO_STORE) }
                // The same path, written as a URI reference (RFC 3986, section 5.2.4).
                jsonPath("$.instance") { value("/.//") }
            }
        }

        @ParameterizedTest
        @ValueSource(strings = ["/api/v1/me;x=y", "/api/v1/me/%2E%2E", "/api/v1/me//devices"])
        fun `answer the account URLs that the firewall refuses without letting them be cached`(path: String) {
            assertRejected(mockMvc.get(URI(path))) {
                header { string(HttpHeaders.CACHE_CONTROL, NO_STORE) }
                header { string(HttpHeaders.PRAGMA, "no-cache") }
                header { string(HttpHeaders.EXPIRES, "0") }
            }
        }

        @Test
        fun `answer 400 problem details to an unknown HTTP method, with the security headers`() {
            assertRejected(mockMvc.request(HttpMethod.valueOf("FOO"), URI("/api/v1/cemeteries")))
        }

        @Test
        fun `send the same headers on a refused request as on an accepted one`() {
            val token = "Bearer ${TestIdToken().signed()}"
            mapOf(
                mockMvc.get("/api/v1/cemeteries/no-such-route") to mockMvc.get(URI("/api/v1/cemeteries/no-such-route;x=y")),
                mockMvc.get("/api/v1/no-such-route") { header(HttpHeaders.AUTHORIZATION, token) } to
                    mockMvc.get(URI("/api/v1/no-such-route;x=y")),
                mockMvc.get("/api/v1/me/no-such-route") { header(HttpHeaders.AUTHORIZATION, token) } to
                    mockMvc.get(URI("/api/v1/me/no-such-route;x=y")),
            ).forEach { (accepted, refused) ->
                assertEquals(headers(accepted.andReturn().response), headers(refused.andReturn().response))
            }
        }

        /** The response headers but the length of the body. */
        private fun headers(response: MockHttpServletResponse): Map<String, List<String>> =
            (response.headerNames - HttpHeaders.CONTENT_LENGTH).associateWith { response.getHeaderValues(it).map(Any::toString) }

        private fun assertRejected(
            result: ResultActionsDsl,
            more: MockMvcResultMatchersDsl.() -> Unit = {},
        ) {
            result.andExpect {
                status { isBadRequest() }
                content { contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON) }
                jsonPath("$.type") { value("/problems/request-rejected") }
                jsonPath("$.title") { value("Request rejected") }
                jsonPath("$.status") { value(400) }
                header { string("X-Content-Type-Options", "nosniff") }
                header { string("X-Frame-Options", "DENY") }
                header { string("X-XSS-Protection", "0") }
                more()
            }
        }

        @Test
        fun `publish no login, logout or OAuth metadata endpoint`() {
            val token = "Bearer ${TestIdToken().signed()}"
            mockMvc
                .get(
                    "/.well-known/oauth-protected-resource",
                ) { header(HttpHeaders.AUTHORIZATION, token) }
                .andExpect { status { isNotFound() } }
            mockMvc.get("/login") { header(HttpHeaders.AUTHORIZATION, token) }.andExpect { status { isNotFound() } }
            mockMvc.post("/logout") { header(HttpHeaders.AUTHORIZATION, token) }.andExpect { status { isNotFound() } }
        }

        companion object {
            private const val NO_STORE = "no-cache, no-store, max-age=0, must-revalidate"

            @JvmStatic
            fun authorizations(): List<String> =
                listOf(
                    "Bearer not-a-jwt",
                    "Bearer ",
                    "Bearer ${TestIdToken(issuedAt = TEST_NOW - Duration.ofHours(2)).signed()}",
                    "Bearer ${TestIdToken(signingKey = TestFirebase.otherKey).signed()}",
                    "Bearer ${TestIdToken().signed()}",
                    "Basic dXNlcjpwYXNzd29yZA==",
                )
        }
    }
