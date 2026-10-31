package be.mazipro.janaza.api

import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.TestIdToken
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.Arguments.arguments
import org.junit.jupiter.params.provider.MethodSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.MockMvcResultMatchersDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.request
import java.net.URI

/**
 * A URL that no route maps gets the API's own not-found problem (RFC 9457), whatever its method and path, and never
 * Spring's message ("No static resource ..."). Since M2-15 (deny by default), it needs a valid token unless it lies under
 * a public prefix. Like the other problems, it is cached only as its route allows: the public routes send no
 * Cache-Control, every other route forbids caching.
 */
class UnknownRoutesTests
    @Autowired
    constructor(
        private val mockMvc: MockMvc,
    ) : PostgisIntegrationTest() {
        @ParameterizedTest(name = "{0} {1}")
        @MethodSource("unknownRoutes")
        fun `answer the not-found problem whatever the method and the path, once authenticated`(
            method: HttpMethod,
            path: String,
        ) {
            mockMvc.request(method, URI(path)) { header(HttpHeaders.AUTHORIZATION, TOKEN) }.andExpect {
                status { isNotFound() }
                header { string("X-Content-Type-Options", "nosniff") }
                header { string(HttpHeaders.CACHE_CONTROL, NO_STORE) }
                // A HEAD response has no body.
                if (method != HttpMethod.HEAD) notFoundProblem(path)
            }
        }

        @Test
        fun `answer the not-found problem under a public prefix without a token, and let it be cached as the route allows`() {
            listOf("/api/v1/cemeteries/no/such/route", "/api/v1/organizations/x/y", "/api/v1/communes/no-such-route").forEach { path ->
                mockMvc.get(path).andExpect {
                    status { isNotFound() }
                    header { doesNotExist(HttpHeaders.CACHE_CONTROL) }
                    notFoundProblem(path)
                }
            }
        }

        @Test
        fun `answer the not-found problem whatever the client accepts`() {
            listOf("text/html", "application/xml", "*/*").forEach { accept ->
                mockMvc
                    .get("/api/v1/no-such-route") {
                        header(HttpHeaders.ACCEPT, accept)
                        header(HttpHeaders.AUTHORIZATION, TOKEN)
                    }.andExpect {
                        status { isNotFound() }
                        notFoundProblem("/api/v1/no-such-route")
                    }
            }
        }

        @Test
        fun `answer the not-found problem under the account routes once authenticated, and forbid caching it`() {
            mockMvc.get("/api/v1/me/no-such-route").andExpect { status { isUnauthorized() } }
            mockMvc.get("/api/v1/me/no-such-route") { header(HttpHeaders.AUTHORIZATION, TOKEN) }.andExpect {
                status { isNotFound() }
                notFoundProblem("/api/v1/me/no-such-route")
                header { string(HttpHeaders.CACHE_CONTROL, NO_STORE) }
            }
        }

        private fun MockMvcResultMatchersDsl.notFoundProblem(path: String) {
            content { contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON) }
            jsonPath("$.type") { value("/problems/not-found") }
            jsonPath("$.title") { value("Not found") }
            jsonPath("$.status") { value(404) }
            jsonPath("$.detail") { value("No resource exists at this URL") }
            jsonPath("$.instance") { value(path) }
            // Nothing else: no Spring message, no exception, no handler name.
            jsonPath("$.length()") { value(5) }
        }

        companion object {
            private const val NO_STORE = "no-cache, no-store, max-age=0, must-revalidate"
            private val TOKEN = "Bearer ${TestIdToken().signed()}"

            private val methods =
                listOf(
                    HttpMethod.GET,
                    HttpMethod.HEAD,
                    HttpMethod.POST,
                    HttpMethod.PUT,
                    HttpMethod.PATCH,
                    HttpMethod.DELETE,
                    HttpMethod.OPTIONS,
                )

            @JvmStatic
            fun unknownRoutes(): List<Arguments> =
                listOf("/api/v1/no-such-route", "/api/v2/no-such-route", "/no-such-route").flatMap { path ->
                    methods.map { arguments(it, path) }
                } +
                    listOf("/api/v1/meh", "/api/v1", "/api", "/", "/actuator/env").map {
                        arguments(HttpMethod.GET, it)
                    }
        }
    }
