package be.mazipro.janaza.security

import be.mazipro.janaza.api.ForbiddenException
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.springframework.security.access.AccessDeniedException
import org.springframework.security.authorization.AuthorizationDecision
import org.springframework.security.authorization.AuthorizationManager
import org.springframework.security.authorization.AuthorizationResult
import org.springframework.security.core.Authentication
import org.springframework.security.web.access.AccessDeniedHandler
import org.springframework.security.web.access.intercept.RequestAuthorizationContext
import org.springframework.web.servlet.HandlerExceptionResolver
import java.util.function.Supplier

/**
 * Grants a route to the accounts that hold a role in the database (ADR 0003, point 3; M2-15 spec, section 4.1), read on
 * every request by [hasRole]: a role removed in the database takes effect at the next request, whatever the token
 * still says. The custom claims of the token are never read. A request without a valid token is denied too, and
 * Spring Security answers it as unauthenticated (401); an authenticated one without the role gets the 403 of
 * [AccessDeniedProblemHandler].
 */
class DatabaseRoleAuthorizationManager(
    private val hasRole: (FirebaseUid) -> Boolean,
) : AuthorizationManager<RequestAuthorizationContext> {
    override fun authorize(
        authentication: Supplier<out Authentication?>,
        context: RequestAuthorizationContext,
    ): AuthorizationResult {
        val uid = (authentication.get() as? FirebaseAuthentication)?.principal
        return AuthorizationDecision(uid != null && hasRole(uid))
    }
}

/**
 * Answers an authenticated request to a route whose role the account does not hold: 403 /problems/forbidden with a fixed
 * detail, rendered by the ApiExceptionHandler through [exceptionResolver]. The security log says that it happened, never
 * who nor which route: a path may hold an id.
 */
class AccessDeniedProblemHandler(
    private val exceptionResolver: HandlerExceptionResolver,
) : AccessDeniedHandler {
    override fun handle(
        request: HttpServletRequest,
        response: HttpServletResponse,
        accessDeniedException: AccessDeniedException,
    ) {
        log.info("Security event: access denied, the account does not hold the role of the route")
        exceptionResolver.resolveException(request, response, null, ForbiddenException())
    }

    private companion object {
        val log = LoggerFactory.getLogger(AccessDeniedProblemHandler::class.java)
    }
}
