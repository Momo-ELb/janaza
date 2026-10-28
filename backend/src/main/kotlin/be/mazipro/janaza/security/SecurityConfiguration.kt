package be.mazipro.janaza.security

import be.mazipro.janaza.api.RejectedRequestException
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.security.authentication.ProviderManager
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.invoke
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationProvider
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationConverter
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.firewall.RequestRejectedHandler
import org.springframework.security.web.header.HeaderWriterFilter
import org.springframework.security.web.header.writers.CacheControlHeadersWriter
import org.springframework.security.web.header.writers.DelegatingRequestMatcherHeaderWriter
import org.springframework.security.web.savedrequest.NullRequestCache
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher
import org.springframework.security.web.util.matcher.RequestMatcher
import org.springframework.web.servlet.HandlerExceptionResolver
import java.time.Clock

/**
 * Spring Security as a JWT resource server for Firebase ID tokens (StageKamp ADR 0006).
 * - Only the account routes ([ACCOUNT_PATHS]) need a token, and only they read the Authorization header: the public
 *   routes ignore it, so an expired token never breaks a public read and reports stay anonymous. Task M2-15 (accounts,
 *   publisher and admin roles in the database) widens these routes; a role is never read from the token alone.
 * - Stateless: no HTTP session, no CSRF protection (no cookie is used), no CORS (the mobile app does not need it).
 *
 * The bearer token filter is wired by hand rather than with `oauth2ResourceServer { }`, which in Spring Security 7 also
 * publishes an OAuth 2.0 protected resource metadata endpoint that the API does not want, and rethrows the failures to
 * reach Google's keys instead of letting them be answered with a problem detail.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(FirebaseProperties::class)
class SecurityConfiguration {
    @Bean
    fun firebaseKeyListFetcher(properties: FirebaseProperties): HttpKeyListFetcher = HttpKeyListFetcher(properties.publicKeysUrl)

    @Bean
    fun firebaseKeySource(
        fetcher: KeyListFetcher,
        clock: Clock,
    ): GoogleX509JwkSource = GoogleX509JwkSource(fetcher, clock)

    @Bean
    fun firebaseJwtDecoder(
        keySource: GoogleX509JwkSource,
        properties: FirebaseProperties,
        clock: Clock,
    ): FirebaseJwtDecoder = FirebaseJwtDecoder(keySource, FirebaseTokenValidator(properties.projectId, clock))

    /**
     * Requests that the firewall refuses (`;`, `//` or `/./` in the path, an encoded `..`, an unknown method...) get a 400
     * problem detail like any other invalid request. The firewall's message is not returned.
     *
     * The firewall refuses them before [securityFilterChain] runs, so its header writer is run here: the problem carries
     * the same security headers as any other response (`nosniff`, `DENY`, `Cache-Control` on the account routes...).
     */
    @Bean
    fun requestRejectedHandler(
        securityFilterChain: SecurityFilterChain,
        @Qualifier("handlerExceptionResolver") exceptionResolver: HandlerExceptionResolver,
    ): RequestRejectedHandler {
        val securityHeaders = securityFilterChain.filters.filterIsInstance<HeaderWriterFilter>().single()
        return RequestRejectedHandler { request, response, _ ->
            securityHeaders.doFilter(request, response) { headerRequest, headerResponse ->
                headerRequest as HttpServletRequest
                headerResponse as HttpServletResponse
                exceptionResolver.resolveException(headerRequest, headerResponse, null, RejectedRequestException())
                    ?: headerResponse.sendError(HttpServletResponse.SC_BAD_REQUEST)
            }
        }
    }

    @Bean
    fun securityFilterChain(
        http: HttpSecurity,
        decoder: JwtDecoder,
        @Qualifier("handlerExceptionResolver") exceptionResolver: HandlerExceptionResolver,
    ): SecurityFilterChain {
        val failures = BearerTokenFailureHandler(exceptionResolver)
        val bearerTokenFilter =
            BearerTokenAuthenticationFilter(
                ProviderManager(
                    JwtAuthenticationProvider(decoder).apply {
                        // The validator has checked the subject, the Firebase UID.
                        setJwtAuthenticationConverter { jwt -> FirebaseAuthentication(FirebaseUid(checkNotNull(jwt.subject))) }
                    },
                ),
                BearerTokenAuthenticationConverter().apply { setBearerTokenResolver(AccountBearerTokenResolver()) },
            ).apply {
                setAuthenticationEntryPoint(failures)
                setAuthenticationFailureHandler(failures)
            }
        http {
            authorizeHttpRequests {
                authorize(ACCOUNT_PATHS, authenticated)
                authorize(anyRequest, permitAll)
            }
            addFilterAt<BearerTokenAuthenticationFilter>(bearerTokenFilter)
            exceptionHandling { authenticationEntryPoint = failures }
            sessionManagement { sessionCreationPolicy = SessionCreationPolicy.STATELESS }
            csrf { disable() }
            logout { disable() }
            requestCache { requestCache = NullRequestCache() }
            headers {
                // Account data must not be cached; the public routes keep their caching as it was.
                cacheControl { disable() }
                addHeaderWriter(DelegatingRequestMatcherHeaderWriter(ACCOUNT_PATHS, CacheControlHeadersWriter()))
            }
        }
        return http.build()
    }

    companion object {
        /** The account routes, the only ones that need a Firebase ID token. */
        val ACCOUNT_PATHS: RequestMatcher = PathPatternRequestMatcher.withDefaults().matcher("/api/v1/me/**")
    }
}

/** Reads the bearer token of the account routes only, from the Authorization header only (not from the query or the body). */
class AccountBearerTokenResolver : BearerTokenResolver {
    private val headerResolver = DefaultBearerTokenResolver()

    override fun resolve(request: HttpServletRequest): String? =
        if (SecurityConfiguration.ACCOUNT_PATHS.matches(request)) headerResolver.resolve(request) else null
}
