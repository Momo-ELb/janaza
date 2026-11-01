package be.mazipro.janaza.security

import be.mazipro.janaza.api.ApiExceptionHandler
import be.mazipro.janaza.api.NotFoundException
import be.mazipro.janaza.api.RequestBodyLimitFilter
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.web.servlet.FilterRegistrationBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.security.web.util.matcher.RequestMatcher
import org.springframework.web.filter.OncePerRequestFilter
import org.springframework.web.servlet.HandlerExceptionResolver
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * JANAZA_INTERNAL_TOKEN as written (M2-18 and M2-19 spec, section 7.1), checked by [InternalToken.check]. [toString] never
 * shows it: a binding error or a log of the properties would.
 */
@ConfigurationProperties("janaza")
class InternalTokenProperties(
    val internalToken: String? = null,
) {
    override fun toString(): String = "InternalTokenProperties(internalToken=<redacted>)"
}

/**
 * The secret that the public pages (Astro) send in [HEADER] to read the internal routes (ADR 0005, point 2; M2-18 and
 * M2-19 spec, section 7.1). Required, [MIN_LENGTH] visible ASCII characters at least: the backend does not start without
 * it. Compared in constant time; never logged, never in a message.
 */
class InternalToken private constructor(
    private val bytes: ByteArray,
) {
    /** True when [header], the value of [HEADER], is the token: a comparison in constant time of the bytes. */
    fun matches(header: String?): Boolean = header != null && MessageDigest.isEqual(bytes, header.toByteArray(StandardCharsets.UTF_8))

    override fun toString(): String = "InternalToken(<redacted>)"

    companion object {
        const val HEADER = "X-Janaza-Internal-Token"
        const val MIN_LENGTH = 32
        private val FORMAT = Regex("^[\\x21-\\x7E]{$MIN_LENGTH,}$")

        /** The token of [value], or the reason the backend cannot start: the message never quotes the value. */
        fun check(value: String?): InternalToken {
            require(value != null && FORMAT.matches(value)) {
                "janaza.internal-token (JANAZA_INTERNAL_TOKEN) is required: at least $MIN_LENGTH visible ASCII characters"
            }
            return InternalToken(value.toByteArray(StandardCharsets.UTF_8))
        }
    }
}

/**
 * Guards the internal routes ([SecurityConfiguration.INTERNAL_PATHS]) inside Spring Security's chain, before the
 * authorization (privacy review of the sprint 3 specs, P5): the same matcher as their permitAll rule, so that what the
 * chain lets through as an internal route is exactly what this filter guards. Without the internal token, or with a wrong
 * one, the answer is the 404 of an unknown route, without WWW-Authenticate: nothing tells that the route exists. The
 * header is never logged.
 */
class InternalRouteFilter(
    private val paths: RequestMatcher,
    private val token: InternalToken,
    private val exceptionResolver: HandlerExceptionResolver,
) : OncePerRequestFilter() {
    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        if (paths.matches(request) && !token.matches(request.getHeader(InternalToken.HEADER))) {
            exceptionResolver.resolveException(request, response, null, NotFoundException(ApiExceptionHandler.UNKNOWN_ROUTE_DETAIL))
            return
        }
        filterChain.doFilter(request, response)
    }
}

/** The internal token, checked when the application starts. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(InternalTokenProperties::class)
class InternalTokenConfiguration {
    @Bean
    fun internalToken(properties: InternalTokenProperties): InternalToken = InternalToken.check(properties.internalToken)
}

/** The body limit of the internal routes. */
@Configuration(proxyBeanMethods = false)
class InternalRouteConfiguration {
    /**
     * The internal routes read at most [MAX_BODY_BYTES] of body (M2-18 and M2-19 spec, section 7.1). After Spring
     * Security's chain: a request without the internal token gets the 404 before its body is read.
     */
    @Bean
    fun internalBodyLimit(
        @Qualifier("handlerExceptionResolver") exceptionResolver: HandlerExceptionResolver,
    ): FilterRegistrationBean<RequestBodyLimitFilter> =
        FilterRegistrationBean(RequestBodyLimitFilter(MAX_BODY_BYTES, exceptionResolver)).apply {
            setName("internalBodyLimitFilter")
            addUrlPatterns("/api/v1/internal/*")
        }

    companion object {
        /** 1 KiB: the body of an internal route is a token of 22 characters. */
        const val MAX_BODY_BYTES = 1024
    }
}
