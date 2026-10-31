package be.mazipro.janaza.security

import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.TEST_NOW
import be.mazipro.janaza.TestFirebase
import be.mazipro.janaza.TestIdToken
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.nimbusds.jose.JOSEObjectType
import com.nimbusds.jose.JWSAlgorithm
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.Arguments.arguments
import org.junit.jupiter.params.provider.MethodSource
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.logging.LogLevel
import org.springframework.boot.logging.LoggingSystem
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.patch
import org.springframework.transaction.annotation.Transactional
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Firebase ID tokens on the account routes (StageKamp M1-08 spec, section 4), checked by the real decoder against the
 * test-only key served in Google's X.509 format. The clock is fixed on 2026-11-02T08:00:00Z.
 *
 * A request that passes authentication gets its account (GET /api/v1/me, M2-15), one that does not gets the 401. Rolled
 * back: the account created by GET /api/v1/me goes with the test.
 */
@Transactional
@ExtendWith(OutputCaptureExtension::class)
class FirebaseAuthenticationTests
    @Autowired
    constructor(
        private val mockMvc: MockMvc,
        private val loggingSystem: LoggingSystem,
    ) : PostgisIntegrationTest() {
        @Test
        fun `lets a valid Firebase ID token through`() {
            me("Bearer ${TestIdToken().signed()}").andExpect {
                status { isOk() }
                content { contentTypeCompatibleWith(MediaType.APPLICATION_JSON) }
            }
        }

        @ParameterizedTest(name = "{0}: {2}")
        @MethodSource("refusedAuthorizations")
        fun `refuses a request with the same 401 whatever the reason, and logs only the reason`(
            reason: TokenRejection,
            authorization: String?,
            case: String,
            output: CapturedOutput,
        ) {
            val withoutToken = body(me(null))

            val body =
                body(
                    me(authorization).andExpect {
                        status { isUnauthorized() }
                        content { contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON) }
                        header { string(HttpHeaders.WWW_AUTHENTICATE, "Bearer") }
                        jsonPath("$.type") { value("/problems/unauthenticated") }
                        jsonPath("$.title") { value("Unauthenticated") }
                        jsonPath("$.status") { value(401) }
                    },
                )

            assertEquals(withoutToken, body, "$case: the answer must not tell why")
            assertTrue("Security event: bearer token rejected ($reason)" in output.out, "$case: ${output.out}")
        }

        @Test
        fun `protects every route under api v1 me, unknown ones included`() {
            listOf("/api/v1/me/", "/api/v1/me/devices", "/api/v1/me/unknown").forEach { path ->
                mockMvc.get(path).andExpect { status { isUnauthorized() } }
            }
            mockMvc.get("/api/v1/me/unknown") { header(HttpHeaders.AUTHORIZATION, "Bearer ${TestIdToken().signed()}") }.andExpect {
                status { isNotFound() }
            }
        }

        @Test
        fun `answers 401 whatever the client accepts`() {
            listOf("text/html", "image/png", "application/xml").forEach { accept ->
                mockMvc.get("/api/v1/me") { header(HttpHeaders.ACCEPT, accept) }.andExpect {
                    status { isUnauthorized() }
                    header { string(HttpHeaders.WWW_AUTHENTICATE, "Bearer") }
                }
            }
        }

        @Test
        fun `checks the token before reading the body`() {
            mockMvc
                .patch("/api/v1/me") {
                    contentType = MediaType.APPLICATION_JSON
                    content = """{"language": "FR", "junk": "${"x".repeat(5000)}"}"""
                }.andExpect { status { isUnauthorized() } }
        }

        @Test
        fun `keeps Spring Security's logs at INFO at most`() {
            assertEquals(LogLevel.INFO, loggingSystem.getLoggerConfiguration("org.springframework.security")?.configuredLevel)
        }

        @Test
        fun `writes neither tokens, nor UIDs, nor identity claims to the logs, even at trace level`(output: CapturedOutput) {
            val loggers = listOf("org.springframework.security", "org.springframework.web", "be.mazipro.janaza")
            loggers.forEach { loggingSystem.setLogLevel(it, LogLevel.TRACE) }
            val events = ListAppender<ILoggingEvent>().apply { start() }
            val root = LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME) as Logger
            root.addAppender(events)
            val uid = "uid-that-must-not-be-logged"
            val tokens =
                listOf(
                    TestIdToken(uid = uid).signed(),
                    TestIdToken(uid = uid, issuedAt = TEST_NOW - Duration.ofHours(2)).signed(),
                    TestIdToken(uid = uid, signingKey = TestFirebase.otherKey).signed(),
                    TestIdToken(uid = uid, audiences = listOf("other-project")).signed(),
                    TestIdToken(uid = uid).withAlteredSignature(),
                )
            try {
                val valid = "Bearer ${tokens.first()}"
                me(valid).andExpect { status { isOk() } }
                mockMvc
                    .patch("/api/v1/me") {
                        header(HttpHeaders.AUTHORIZATION, valid)
                        contentType = MediaType.APPLICATION_JSON
                        content = """{"language": "FR"}"""
                    }.andExpect { status { isMethodNotAllowed() } }
                mockMvc.get("/actuator/health") { header(HttpHeaders.AUTHORIZATION, valid) }.andExpect { status { isOk() } }
                tokens.drop(1).forEach { token -> me("Bearer $token").andExpect { status { isUnauthorized() } } }
            } finally {
                root.detachAppender(events)
                loggers.forEach { loggingSystem.setLogLevel(it, null) }
            }
            // The tokens carry the identity that the logs must not contain.
            val claims = TestIdToken(uid = uid).claims().toString()
            assertTrue(TestIdToken.EMAIL in claims && TestIdToken.NAME in claims, claims)
            // Nothing in the MDC or the key-value pairs either, which structured logs (ECS) write out.
            val context = events.list.flatMap { event -> event.mdcPropertyMap.values + event.keyValuePairs.orEmpty().map { "${it.value}" } }
            listOf(uid, TestIdToken.EMAIL, TestIdToken.NAME).forEach { assertFalse(context.any { value -> it in value }, "$it in the MDC") }
            assertTrue(events.list.isNotEmpty())

            val logs = output.all
            assertTrue("bearer token rejected (EXPIRED)" in logs && "bearer token rejected (SIGNATURE)" in logs, "the refusals are logged")
            tokens.flatMap { it.split('.') }.filter { it.isNotEmpty() }.toSet().forEach { part ->
                assertFalse(part in logs, "a part of a token is in the logs: $part")
            }
            listOf(uid, TestIdToken.EMAIL, TestIdToken.NAME).forEach { assertFalse(it in logs, "$it is in the logs") }
        }

        private fun me(authorization: String?): ResultActionsDsl =
            mockMvc.get("/api/v1/me") { authorization?.let { header(HttpHeaders.AUTHORIZATION, it) } }

        private fun body(result: ResultActionsDsl): String = result.andReturn().response.contentAsString

        companion object {
            private val HOUR = Duration.ofHours(1)
            private val FIVE_MINUTES = Duration.ofMinutes(5)

            /** Section 4 of StageKamp's M1-08 spec: every refused token, and a few malformed headers. */
            @JvmStatic
            fun refusedAuthorizations(): List<Arguments> =
                listOf(
                    arguments(TokenRejection.MISSING, null, "no Authorization header"),
                    arguments(TokenRejection.MISSING, "Basic dXNlcjpwYXNzd29yZA==", "another scheme"),
                    arguments(TokenRejection.MALFORMED, "Bearer ", "empty bearer token"),
                    arguments(TokenRejection.MALFORMED, "Bearer not a token", "bearer token with spaces"),
                    arguments(TokenRejection.MALFORMED, "Bearer not-a-jwt", "not a JWT"),
                    bearer(TokenRejection.EXPIRED, TestIdToken(issuedAt = TEST_NOW - HOUR - FIVE_MINUTES).signed(), "expired"),
                    bearer(TokenRejection.AUDIENCE, TestIdToken(audiences = listOf("other-project")).signed(), "wrong audience"),
                    bearer(
                        TokenRejection.ISSUER,
                        TestIdToken(issuer = "https://securetoken.google.com/other-project").signed(),
                        "wrong issuer",
                    ),
                    bearer(TokenRejection.ALGORITHM, TestIdToken().unsigned(), "alg none"),
                    bearer(TokenRejection.ALGORITHM, TestIdToken().signedWithPublicKeyAsHmacSecret(), "HS256 signed with the public key"),
                    bearer(TokenRejection.ALGORITHM, TestIdToken(algorithm = JWSAlgorithm.RS512).signed(), "RS512 with the published key"),
                    bearer(TokenRejection.ALGORITHM, TestIdToken(algorithm = JWSAlgorithm.PS256).signed(), "PS256 with the published key"),
                    bearer(TokenRejection.UNKNOWN_KEY, TestIdToken(keyId = "unknown-key").signed(), "unknown kid"),
                    bearer(TokenRejection.UNKNOWN_KEY, TestIdToken(keyId = null).signed(), "no kid, signed with the published key"),
                    bearer(TokenRejection.SIGNATURE, TestIdToken().withAlteredSignature(), "altered signature"),
                    bearer(TokenRejection.SIGNATURE, TestIdToken(signingKey = TestFirebase.otherKey).signed(), "another key, known kid"),
                    bearer(TokenRejection.EXPIRED, TestIdToken(without = setOf("exp")).signed(), "no exp"),
                    bearer(TokenRejection.ISSUED_IN_FUTURE, TestIdToken(without = setOf("iat")).signed(), "no iat"),
                    bearer(TokenRejection.AUTHENTICATED_IN_FUTURE, TestIdToken(authTime = null).signed(), "no auth_time"),
                    bearer(TokenRejection.AUDIENCE, TestIdToken(without = setOf("aud")).signed(), "no aud"),
                    bearer(TokenRejection.ISSUER, TestIdToken(without = setOf("iss")).signed(), "no iss"),
                    bearer(TokenRejection.SUBJECT, TestIdToken(without = setOf("sub")).signed(), "no sub"),
                    bearer(TokenRejection.SUBJECT, TestIdToken(uid = "").signed(), "empty sub"),
                    bearer(TokenRejection.ANONYMOUS, TestIdToken(signInProvider = "anonymous").signed(), "anonymous sign-in"),
                    bearer(TokenRejection.TYPE, TestIdToken(type = JOSEObjectType("at+jwt")).signed(), "typ at+jwt"),
                    bearer(TokenRejection.SUBJECT, TestIdToken(uid = "u".repeat(129)).signed(), "sub of 129 characters"),
                    bearer(TokenRejection.ISSUED_IN_FUTURE, TestIdToken(issuedAt = TEST_NOW + FIVE_MINUTES).signed(), "iat in the future"),
                    bearer(
                        TokenRejection.AUTHENTICATED_IN_FUTURE,
                        TestIdToken(authTime = TEST_NOW + FIVE_MINUTES).signed(),
                        "auth_time in the future",
                    ),
                )

            private fun bearer(
                reason: TokenRejection,
                token: String,
                case: String,
            ): Arguments = arguments(reason, "Bearer $token", case)
        }
    }
