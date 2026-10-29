package be.mazipro.janaza.api

import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletRequestWrapper
import jakarta.servlet.http.HttpServletResponse
import org.springframework.boot.web.servlet.FilterRegistrationBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.CacheControl
import org.springframework.http.HttpMethod
import org.springframework.http.ResponseEntity
import org.springframework.web.filter.ShallowEtagHeaderFilter
import java.io.InputStream

/**
 * Revalidation of the public content (ADR 0006, amendment of 2026-10-29, point 9; M2-12 spec, section 4): a strong ETag
 * computed on the body of a 200, and 304 without body when If-None-Match is current. The app revalidates its offline copy
 * at every opening and downloads only what changed (N4). Problems get neither ETag nor Cache-Control.
 */
@Configuration(proxyBeanMethods = false)
class ContentCacheConfiguration {
    @Bean
    fun contentEtags(): FilterRegistrationBean<ShallowEtagHeaderFilter> =
        FilterRegistrationBean<ShallowEtagHeaderFilter>(HeadAwareEtagFilter()).apply { addUrlPatterns(*CONTENT_URL_PATTERNS) }

    /**
     * Spring's filter tags the answers to GET only: a HEAD gets the same ETag as the GET it mirrors (and 304 on a current
     * If-None-Match), its body being computed then dropped by the servlet container.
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
            return super.isEligibleForEtag(asGet, response, responseStatusCode, inputStream)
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

/** A 200 with [body] that a client may keep but must revalidate before use (`Cache-Control: no-cache`). */
fun <T : Any> revalidated(body: T): ResponseEntity<T> = ResponseEntity.ok().cacheControl(CacheControl.noCache()).body(body)
