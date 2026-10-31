package be.mazipro.janaza.security

import be.mazipro.janaza.api.ServiceUnavailableException
import be.mazipro.janaza.api.UnauthenticatedException
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.springframework.security.authentication.AuthenticationServiceException
import org.springframework.security.authentication.InsufficientAuthenticationException
import org.springframework.security.core.AuthenticationException
import org.springframework.security.web.AuthenticationEntryPoint
import org.springframework.security.web.authentication.AuthenticationFailureHandler
import org.springframework.web.servlet.HandlerExceptionResolver

/**
 * Answers the requests to the routes that need a token (every route but the public ones, M2-15 spec, section 4.1) that are
 * not authenticated (StageKamp ADR 0006):
 * - no token, or a token that is not a valid Firebase ID token: 401 problem details with `WWW-Authenticate: Bearer`,
 *   the same whatever the reason. The reason goes to the security log instead: its category only, never the token
 *   or the UID;
 * - Google's keys unavailable, so the token could not be checked: 503 problem details, logged as a warning.
 *
 * The problem details are rendered by the ApiExceptionHandler, through [exceptionResolver].
 */
class BearerTokenFailureHandler(
    private val exceptionResolver: HandlerExceptionResolver,
) : AuthenticationEntryPoint,
    AuthenticationFailureHandler {
    /** No token, or a refused one. */
    override fun commence(
        request: HttpServletRequest,
        response: HttpServletResponse,
        authException: AuthenticationException,
    ) {
        log.info("Security event: bearer token rejected ({})", rejection(authException))
        exceptionResolver.resolveException(request, response, null, UnauthenticatedException())
    }

    /** A token that the decoder refused or could not check. */
    override fun onAuthenticationFailure(
        request: HttpServletRequest,
        response: HttpServletResponse,
        exception: AuthenticationException,
    ) {
        if (exception !is AuthenticationServiceException) return commence(request, response, exception)
        log.warn("Security event: bearer token not checked, Firebase public keys are unavailable")
        exceptionResolver.resolveException(
            request,
            response,
            null,
            ServiceUnavailableException(RETRY_AFTER_SECONDS, "The sign-in service is temporarily unavailable, retry later"),
        )
    }

    private fun rejection(exception: AuthenticationException): TokenRejection =
        (exception.cause as? RejectedTokenException)?.reason
            ?: if (exception is InsufficientAuthenticationException) TokenRejection.MISSING else TokenRejection.MALFORMED

    private companion object {
        /** The next download of Google's keys is due within this time. */
        val RETRY_AFTER_SECONDS = GoogleX509JwkSource.MIN_FETCH_INTERVAL.toSeconds()
        val log = LoggerFactory.getLogger(BearerTokenFailureHandler::class.java)
    }
}
