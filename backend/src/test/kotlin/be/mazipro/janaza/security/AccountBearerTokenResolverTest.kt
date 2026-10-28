package be.mazipro.janaza.security

import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.security.oauth2.core.OAuth2AuthenticationException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/** The bearer token is read on the account routes only (StageKamp ADR 0006). */
class AccountBearerTokenResolverTest {
    private val resolver = AccountBearerTokenResolver()

    @Test
    fun `reads the Authorization header of the account routes`() {
        listOf("/api/v1/me", "/api/v1/me/devices", "/api/v1/me/subscriptions/x").forEach { path ->
            assertEquals("abc.def.ghi", resolver.resolve(request(path, "Bearer abc.def.ghi")), path)
        }
    }

    @Test
    fun `ignores the Authorization header everywhere else`() {
        listOf("/api/v1/cemeteries", "/api/v1/reports", "/api/v1/meh", "/api/v1/announcements", "/actuator/health").forEach { path ->
            assertNull(resolver.resolve(request(path, "Bearer not a token")), path)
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
