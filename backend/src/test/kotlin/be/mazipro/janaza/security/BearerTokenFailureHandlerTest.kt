package be.mazipro.janaza.security

import be.mazipro.janaza.TEST_NOW
import be.mazipro.janaza.TestFirebase
import be.mazipro.janaza.TestIdToken
import be.mazipro.janaza.api.ApiExceptionHandler
import be.mazipro.janaza.api.ServiceUnavailableException
import be.mazipro.janaza.api.UnauthenticatedException
import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.authentication.AuthenticationServiceException
import org.springframework.security.authentication.InsufficientAuthenticationException
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthenticationToken
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationProvider
import org.springframework.web.servlet.HandlerExceptionResolver
import org.springframework.web.servlet.ModelAndView
import java.net.ConnectException
import java.time.Clock
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

/** What the client gets when a request to an account route is not authenticated. */
class BearerTokenFailureHandlerTest {
    private val rendered = mutableListOf<Exception>()
    private val handler =
        BearerTokenFailureHandler(
            HandlerExceptionResolver { _, _, _, exception ->
                rendered += exception
                ModelAndView()
            },
        )

    @Test
    fun `answers 401 whatever the reason`() {
        listOf(
            InsufficientAuthenticationException("anonymous"),
            InvalidBearerTokenException("rejected", RejectedTokenException(TokenRejection.EXPIRED)),
            InvalidBearerTokenException("Bearer token is malformed"),
        ).forEach { handler.onAuthenticationFailure(MockHttpServletRequest(), MockHttpServletResponse(), it) }

        assertEquals(3, rendered.size)
        rendered.forEach { assertIs<UnauthenticatedException>(it) }
    }

    @Test
    fun `answers 503 with Retry-After when Google's keys are unavailable`() {
        val clock = Clock.fixed(TEST_NOW, ZoneOffset.UTC)
        val decoder =
            FirebaseJwtDecoder(
                GoogleX509JwkSource({ throw ConnectException("Connection refused") }, clock),
                FirebaseTokenValidator(TestFirebase.PROJECT_ID, clock),
            )
        // As the bearer token filter sees it: the provider turns the decoder's failure into a service exception.
        val failure =
            assertFailsWith<AuthenticationServiceException> {
                JwtAuthenticationProvider(decoder).authenticate(BearerTokenAuthenticationToken(TestIdToken().signed()))
            }

        handler.onAuthenticationFailure(MockHttpServletRequest(), MockHttpServletResponse(), failure)

        val exception = assertIs<ServiceUnavailableException>(rendered.single())
        val response = ApiExceptionHandler().handleServiceUnavailable(exception)
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, response.statusCode)
        assertEquals("60", response.headers.getFirst(HttpHeaders.RETRY_AFTER))
        assertEquals("/problems/service-unavailable", response.body?.type.toString())
    }
}
