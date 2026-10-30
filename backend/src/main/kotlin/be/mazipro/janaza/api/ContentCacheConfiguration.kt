package be.mazipro.janaza.api

import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletRequestWrapper
import jakarta.servlet.http.HttpServletResponse
import org.springframework.boot.web.servlet.FilterRegistrationBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.CacheControl
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.web.filter.ShallowEtagHeaderFilter
import java.io.InputStream

/**
 * Revalidation of the public content (ADR 0006, amendment of 2026-10-29, point 9; M2-12 spec, section 4): a strong ETag
 * computed on the body of a 200, `Cache-Control: no-cache`, and 304 without body when If-None-Match is current. The app
 * revalidates its offline copy at every opening and downloads only what changed (N4).
 *
 * Both headers are written here, once the answer is known to be a success, never by the controllers: a 406 found while
 * writing the body, or any other problem, carries neither (M2-12 amendment of 2026-10-29, point 4).
 */
@Configuration(proxyBeanMethods = false)
class ContentCacheConfiguration {
    @Bean
    fun contentEtags(): FilterRegistrationBean<ShallowEtagHeaderFilter> =
        FilterRegistrationBean<ShallowEtagHeaderFilter>(HeadAwareEtagFilter()).apply { addUrlPatterns(*CONTENT_URL_PATTERNS) }

    /**
     * Spring's filter tags the successful answers to GET only: a HEAD gets the same headers as the GET it mirrors (and
     * 304 on a current If-None-Match), its body being computed then dropped by the servlet container. An answer that gets
     * an ETag gets `Cache-Control: no-cache` with it, and keeps it on the 304 derived from it.
     */
    private class HeadAwareEtagFilter : ShallowEtagHeaderFilter() {
        override fun isEligibleForEtag(
            request: HttpServletRequest,
            response: HttpServletResponse,
            responseStatusCode: Int,
            inputStream: InputStream,
        ): Boolean {
            val asGet =
                if (request.method == HttpMethod.HEAD.name()) {
                    object : HttpServletRequestWrapper(request) {
                        override fun getMethod(): String = HttpMethod.GET.name()
                    }
                } else {
                    request
                }
            val eligible = super.isEligibleForEtag(asGet, response, responseStatusCode, inputStream)
            // Spring asks this once, right before it writes the ETag: the place where the answer is known to be a success.
            if (eligible) response.setHeader(HttpHeaders.CACHE_CONTROL, CacheControl.noCache().headerValue)
            return eligible
        }
    }

    companion object {
        /** The public routes of content (servlet URL patterns): checklists, organizations, cemeteries and communes. */
        val CONTENT_URL_PATTERNS =
            arrayOf(
                "/api/v1/checklists/*",
                "/api/v1/organizations",
                "/api/v1/organizations/*",
                "/api/v1/cemeteries",
                "/api/v1/cemeteries/*",
                "/api/v1/communes",
            )

        /** Documentation of the ETag header of a 200. */
        const val ETAG_DESCRIPTION = "Strong entity tag of the body: send it back in If-None-Match to revalidate"

        /** Documentation of the Cache-Control header of a 200. */
        const val CACHE_CONTROL_DESCRIPTION = "no-cache: a copy may be kept, and is revalidated with If-None-Match before use"

        /** Documentation of the If-None-Match request header. */
        const val IF_NONE_MATCH_DESCRIPTION = "ETag of the copy the client keeps: 304 without body when it is still current"

        /** Documentation of a 304. */
        const val NOT_MODIFIED_DESCRIPTION = "Not modified: the ETag sent in If-None-Match is still current. No body."
    }
}
