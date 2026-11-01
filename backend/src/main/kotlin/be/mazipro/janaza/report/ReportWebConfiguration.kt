package be.mazipro.janaza.report

import be.mazipro.janaza.api.RequestBodyLimitFilter
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.web.servlet.FilterRegistrationBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.Ordered
import org.springframework.web.servlet.HandlerExceptionResolver

/**
 * The two filters of the anonymous report endpoint, after Spring Security's chain: the global limits first, so that every
 * request counts, then the body limit.
 */
@Configuration(proxyBeanMethods = false)
class ReportWebConfiguration {
    /**
     * Every request on the endpoint takes a token of the global limit of its bucket, whatever it holds (M2-14 amendment,
     * point 5; S4).
     */
    @Bean
    fun reportGlobalLimit(
        rateLimiter: ReportRateLimiter,
        buckets: ReportBuckets,
        @Qualifier("handlerExceptionResolver") exceptionResolver: HandlerExceptionResolver,
    ): FilterRegistrationBean<ReportGlobalLimitFilter> =
        FilterRegistrationBean(ReportGlobalLimitFilter(rateLimiter, buckets, exceptionResolver)).apply {
            addUrlPatterns(REPORTS_PATH)
            order = GLOBAL_LIMIT_ORDER
        }

    /** The anonymous report endpoint reads at most [MAX_BODY_BYTES] of body, whatever the client sends. */
    @Bean
    fun reportBodyLimit(
        @Qualifier("handlerExceptionResolver") exceptionResolver: HandlerExceptionResolver,
    ): FilterRegistrationBean<RequestBodyLimitFilter> =
        FilterRegistrationBean(RequestBodyLimitFilter(MAX_BODY_BYTES, exceptionResolver)).apply {
            addUrlPatterns(REPORTS_PATH)
            order = GLOBAL_LIMIT_ORDER + 1
        }

    companion object {
        const val REPORTS_PATH = "/api/v1/reports"

        /** 4 KiB. A complete report is at most about 2.2 KB: a short id, a type and 500 four-byte characters in UTF-8. */
        const val MAX_BODY_BYTES = 4096

        /** After Spring Security's chain (order -100), before the filters left at the lowest precedence. */
        private const val GLOBAL_LIMIT_ORDER = Ordered.LOWEST_PRECEDENCE - 10
    }
}
