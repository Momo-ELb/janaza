package be.mazipro.janaza.report

import be.mazipro.janaza.api.RequestBodyLimitFilter
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.web.servlet.FilterRegistrationBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.web.servlet.HandlerExceptionResolver

@Configuration(proxyBeanMethods = false)
class ReportWebConfiguration {
    /** The anonymous report endpoint reads at most [MAX_BODY_BYTES] of body, whatever the client sends. */
    @Bean
    fun reportBodyLimit(
        @Qualifier("handlerExceptionResolver") exceptionResolver: HandlerExceptionResolver,
    ): FilterRegistrationBean<RequestBodyLimitFilter> =
        FilterRegistrationBean(RequestBodyLimitFilter(MAX_BODY_BYTES, exceptionResolver)).apply {
            addUrlPatterns(REPORTS_PATH)
        }

    companion object {
        const val REPORTS_PATH = "/api/v1/reports"

        /** 4 KiB. A complete report is at most about 2.2 KB: a UUID, a type and 500 four-byte characters in UTF-8. */
        const val MAX_BODY_BYTES = 4096
    }
}
