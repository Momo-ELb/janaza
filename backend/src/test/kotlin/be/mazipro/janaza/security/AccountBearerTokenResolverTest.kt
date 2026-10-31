package be.mazipro.janaza.security

import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.security.oauth2.core.OAuth2AuthenticationException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The bearer token is read on every route but the public ones (StageKamp ADR 0006; M2-15 spec, section 4.1). */
class AccountBearerTokenResolverTest {
    private val resolver = AccountBearerTokenResolver()

    @Test
    fun `reads the Authorization header of every route that is not public, unknown ones included`() {
        listOf(
            "/api/v1/me",
            "/api/v1/me/invitation",
            "/api/v1/admin/publishers",
            "/api/v1/publisher/announcements",
            "/api/v1/meh",
            "/api/v1/reports/x",
            "/api/v1/INTERNAL/x",
            "/no-such-route",
            "/actuator/env",
        ).forEach { path ->
            assertEquals("abc.def.ghi", resolver.resolve(request(path, "Bearer abc.def.ghi")), path)
        }
    }

    @Test
    fun `ignores the Authorization header of the public routes`() {
        listOf(
            "/api/v1/cemeteries",
            "/api/v1/cemeteries/cimetiere-fictif",
            "/api/v1/organizations",
            "/api/v1/communes",
            "/api/v1/checklists/BRUSSELS/BURIAL_BE",
            "/api/v1/reports",
            "/api/v1/announcements",
            "/api/v1/internal/announcements/Fictif0Sid",
            "/actuator/health",
            "/actuator/health/readiness",
            "/v3/api-docs",
            "/swagger-ui/index.html",
            "/error",
        ).forEach { path ->
            assertNull(resolver.resolve(request(path, "Bearer not a token")), path)
        }
    }

    @Test
    fun `P5 matches the internal routes with one matcher, zero segments after them included`() {
        val internal = listOf("/api/v1/internal", "/api/v1/internal/", "/api/v1/internal/x", "/api/v1/internal/announcements/AbCdEfGhIj/")
        internal.forEach { path ->
            assertTrue(SecurityConfiguration.INTERNAL_PATHS.matches(MockHttpServletRequest("GET", path)), path)
            assertTrue(SecurityConfiguration.PUBLIC_PATHS.matches(MockHttpServletRequest("GET", path)), path)
        }
        listOf("/api/v1/internalx", "/api/v1/INTERNAL/x", "/api/v2/internal/x").forEach { path ->
            assertFalse(SecurityConfiguration.INTERNAL_PATHS.matches(MockHttpServletRequest("GET", path)), path)
        }
    }

    @Test
    fun `refuses a malformed bearer header on the account routes`() {
        assertFailsWith<OAuth2AuthenticationException> { resolver.resolve(request("/api/v1/me", "Bearer not a token")) }
        assertFailsWith<OAuth2AuthenticationException> { resolver.resolve(request("/api/v1/me", "Bearer ")) }
    }

    @Test
    fun `reads neither other schemes nor the query string`() {
        assertNull(resolver.resolve(request("/api/v1/me", "Basic dXNlcjpwYXNz")))
        assertNull(resolver.resolve(request("/api/v1/me", null).apply { addParameter("access_token", "abc.def.ghi") }))
    }

    private fun request(
        path: String,
        authorization: String?,
    ) = MockHttpServletRequest("GET", path).apply { authorization?.let { addHeader(HttpHeaders.AUTHORIZATION, it) } }
}
