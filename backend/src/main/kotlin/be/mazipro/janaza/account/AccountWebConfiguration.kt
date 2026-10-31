package be.mazipro.janaza.account

import be.mazipro.janaza.api.RequestBodyLimitFilter
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.web.servlet.FilterRegistrationBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.web.servlet.HandlerExceptionResolver

@Configuration(proxyBeanMethods = false)
class AccountWebConfiguration {
    /**
     * The account, publisher and admin routes read at most [MAX_BODY_BYTES] of body, whatever the client sends (M2-15 spec,
     * section 5). The filter runs after Spring Security: a request without a valid token, or without the role of its
     * route, is refused before its body is read.
     */
    @Bean
    fun authenticatedBodyLimit(
        @Qualifier("handlerExceptionResolver") exceptionResolver: HandlerExceptionResolver,
    ): FilterRegistrationBean<RequestBodyLimitFilter> =
        FilterRegistrationBean(RequestBodyLimitFilter(MAX_BODY_BYTES, exceptionResolver)).apply {
            // Each registration needs its own name: the report endpoint registers the same filter class.
            setName("authenticatedBodyLimitFilter")
            addUrlPatterns(ACCOUNT_PATH, "$ACCOUNT_PATH/*", "/api/v1/publisher/*", "/api/v1/admin/*")
        }

    companion object {
        const val ACCOUNT_PATH = "/api/v1/me"

        /** 4 KiB. The largest body of M2-15 is a new publisher: five fields, about 700 bytes at most in UTF-8. */
        const val MAX_BODY_BYTES = 4096
    }
}
