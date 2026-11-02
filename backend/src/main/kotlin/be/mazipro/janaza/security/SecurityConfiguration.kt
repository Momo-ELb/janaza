package be.mazipro.janaza.security

import be.mazipro.janaza.account.AccountRepository
import be.mazipro.janaza.api.RejectedRequestException
import be.mazipro.janaza.publisher.PublisherRepository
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
import org.springframework.security.web.access.intercept.AuthorizationFilter
import org.springframework.security.web.firewall.RequestRejectedHandler
import org.springframework.security.web.header.HeaderWriterFilter
import org.springframework.security.web.header.writers.CacheControlHeadersWriter
import org.springframework.security.web.header.writers.DelegatingRequestMatcherHeaderWriter
import org.springframework.security.web.header.writers.StaticHeadersWriter
import org.springframework.security.web.savedrequest.NullRequestCache
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher
import org.springframework.security.web.util.matcher.NegatedRequestMatcher
import org.springframework.security.web.util.matcher.OrRequestMatcher
import org.springframework.security.web.util.matcher.RequestMatcher
import org.springframework.web.servlet.HandlerExceptionResolver
import java.time.Clock

/**
 * Spring Security as a JWT resource server for Firebase ID tokens (StageKamp ADR 0006), deny by default (M2-15 spec,
 * section 4.1):
 * - the public routes ([PUBLIC_PATHS]) need no token and ignore the Authorization header, so an expired token never breaks
 *   a public read and a report stays anonymous;
 * - every other route, the unknown ones included, needs a valid Firebase ID token. The admin routes also need
 *   `account.is_admin`, and the publisher routes an active publisher row, both read in the database on every request,
 *   never from the token (ADR 0003, point 3);
 * - stateless: no HTTP session, no CSRF protection (no cookie is used), no CORS (the mobile app does not need it).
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
     * the same security headers as any other response (`nosniff`, `DENY`, `Cache-Control` outside the public routes...).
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
        accounts: AccountRepository,
        publishers: PublisherRepository,
        internalToken: InternalToken,
        clock: Clock,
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
        // Neither check creates an account: a role needs an account that exists.
        val admins = DatabaseRoleAuthorizationManager { uid -> accounts.isAdmin(uid) }
        val activePublishers = DatabaseRoleAuthorizationManager { uid -> publishers.hasActive(uid, clock.instant()) }
        http {
            authorizeHttpRequests {
                authorize(PUBLIC_PATHS, permitAll)
                authorize(ADMIN_PATHS, admins)
                authorize(PUBLISHER_PATHS, activePublishers)
                authorize(anyRequest, authenticated)
            }
            addFilterAt<BearerTokenAuthenticationFilter>(bearerTokenFilter)
            // P5: the internal token is checked before the authorization, on the very matcher of the permitAll rule.
            addFilterBefore<AuthorizationFilter>(InternalRouteFilter(INTERNAL_PATHS, internalToken, exceptionResolver))
            exceptionHandling {
                authenticationEntryPoint = failures
                accessDeniedHandler = AccessDeniedProblemHandler(exceptionResolver)
            }
            sessionManagement { sessionCreationPolicy = SessionCreationPolicy.STATELESS }
            csrf { disable() }
            logout { disable() }
            requestCache { requestCache = NullRequestCache() }
            headers {
                // Nothing outside the public routes may be kept by a cache, errors included. The content routes keep their
                // ETag and no-cache (ContentCacheConfiguration).
                cacheControl { disable() }
                addHeaderWriter(DelegatingRequestMatcherHeaderWriter(NO_STORE_PATHS, CacheControlHeadersWriter()))
                // ADR 0005, point 4: no answer of the API is indexed, the refusals of the firewall included
                // (requestRejectedHandler runs this chain's header writers).
                addHeaderWriter(StaticHeadersWriter(ROBOTS_HEADER, "noindex"))
            }
        }
        return http.build()
    }

    companion object {
        private val paths = PathPatternRequestMatcher.withDefaults()

        /** The header that keeps every answer of the API out of the search engines (ADR 0005, point 4; M2-21 spec, section 9). */
        const val ROBOTS_HEADER = "X-Robots-Tag"

        /**
         * The internal routes (M2-18 to M2-21): public for Spring Security, guarded by [InternalRouteFilter], the filter of
         * the internal token, instead of a Firebase ID token. The only matcher of them (privacy review of the sprint 3 specs,
         * P5): the permitAll rule below and that filter use this same object, so that no variant of a path passes one and
         * not the other.
         */
        val INTERNAL_PATHS: RequestMatcher = paths.matcher("/api/v1/internal/**")

        /** The public feed of the announcements (M2-21). */
        private val ANNOUNCEMENT_FEED: RequestMatcher = paths.matcher("/api/v1/announcements")

        /**
         * The routes open without a token (M2-15 spec, section 4.1), with any method: the controller answers 405 if need
         * be. The only list of them: the filter chain and the token resolver both read it.
         */
        val PUBLIC_PATHS: RequestMatcher =
            OrRequestMatcher(
                listOf(
                    "/api/v1/checklists/**",
                    "/api/v1/organizations/**",
                    "/api/v1/cemeteries/**",
                    "/api/v1/communes/**",
                    // Anonymous reports (M2-14).
                    "/api/v1/reports",
                    "/v3/api-docs",
                    "/v3/api-docs/**",
                    "/swagger-ui.html",
                    "/swagger-ui/**",
                    "/actuator/health",
                    "/actuator/health/**",
                    "/error",
                ).map { paths.matcher(it) } + listOf(ANNOUNCEMENT_FEED, INTERNAL_PATHS),
            )

        /** The routes of the team: an authenticated account with `is_admin` in the database. */
        val ADMIN_PATHS: RequestMatcher = paths.matcher("/api/v1/admin/**")

        /** The routes of the publisher portal: an authenticated account with at least one active publisher row. */
        val PUBLISHER_PATHS: RequestMatcher = paths.matcher("/api/v1/publisher/**")

        /**
         * The routes whose answers no cache may keep (`Cache-Control: no-store`): every route that is not public, and the
         * public routes that carry announcements (M2-21 spec, section 9: the feed and the internal page).
         */
        val NO_STORE_PATHS: RequestMatcher = OrRequestMatcher(NegatedRequestMatcher(PUBLIC_PATHS), ANNOUNCEMENT_FEED, INTERNAL_PATHS)
    }
}

/**
 * Reads the bearer token of every route but the public ones ([SecurityConfiguration.PUBLIC_PATHS]), from the
 * Authorization header only (not from the query or the body).
 */
class AccountBearerTokenResolver : BearerTokenResolver {
    private val headerResolver = DefaultBearerTokenResolver()

    override fun resolve(request: HttpServletRequest): String? =
        if (SecurityConfiguration.PUBLIC_PATHS.matches(request)) null else headerResolver.resolve(request)
}
