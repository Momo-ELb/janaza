package be.mazipro.janaza.report

import be.mazipro.janaza.api.TooManyRequestsException
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.web.filter.OncePerRequestFilter
import org.springframework.web.servlet.HandlerExceptionResolver

/**
 * Counts every request on the report endpoint against the global limit, before anything reads it (M2-14 amendment of
 * 2026-10-29, point 5): a malformed JSON, an unknown type, a body too large (413) or in another format (415) costs a
 * token like a valid report, so that a flood of broken requests stops here too. Beyond the limit, the 429 problem detail
 * is rendered by the API's exception handler through [exceptionResolver].
 */
class ReportGlobalLimitFilter(
    private val rateLimiter: ReportRateLimiter,
    private val exceptionResolver: HandlerExceptionResolver,
) : OncePerRequestFilter() {
    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        try {
            rateLimiter.acquireGlobal()
        } catch (exception: TooManyRequestsException) {
            exceptionResolver.resolveException(request, response, null, exception)
            return
        }
        filterChain.doFilter(request, response)
    }
}
