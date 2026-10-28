package be.mazipro.janaza.security

import be.mazipro.janaza.MutableClock
import be.mazipro.janaza.TEST_NOW
import be.mazipro.janaza.TestFirebase
import be.mazipro.janaza.TestIdToken
import com.nimbusds.jose.JOSEObjectType
import com.nimbusds.jose.JWSAlgorithm
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.Arguments.arguments
import org.junit.jupiter.params.provider.MethodSource
import java.net.ConnectException
import java.time.Clock
import java.time.Duration
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull

/** Signature and claims of Firebase ID tokens, with the real Nimbus processor and the test-only key. */
class FirebaseJwtDecoderTest {
    private val clock = Clock.fixed(TEST_NOW, ZoneOffset.UTC)

    @Test
    fun `decodes a valid Firebase ID token`() {
        val jwt = decoder().decode(TestIdToken().signed())

        assertEquals("test-uid-fictif", jwt.subject)
        assertEquals(listOf(TestFirebase.PROJECT_ID), jwt.audience)
    }

    @ParameterizedTest(name = "{0}: {2}")
    @MethodSource("refusedTokens")
    fun `refuses a token with its reason and nothing else`(
        reason: TokenRejection,
        token: String,
        case: String,
    ) {
        val exception = assertFailsWith<RejectedTokenException>(case) { decoder().decode(token) }

        assertEquals(reason, exception.reason, case)
        assertNull(exception.cause, "the libraries' messages may quote the token")
        assertFalse(token in exception.toString())
    }

    @Test
    fun `accepts a token without typ, as Spring's check does`() {
        assertEquals("test-uid-fictif", decoder().decode(TestIdToken(type = null).signed()).subject)
    }

    @Test
    fun `cannot verify a token with an unknown key while the key list cannot be downloaded`() {
        val clock = MutableClock(TEST_NOW)
        val responses =
            ArrayDeque<() -> KeyListResponse>().apply {
                add { KeyListResponse(200, TestFirebase.keyList(), "max-age=60") }
                add { throw ConnectException("Connection refused") }
            }
        val decoder =
            FirebaseJwtDecoder(
                GoogleX509JwkSource({ responses.removeFirst()() }, clock),
                FirebaseTokenValidator(TestFirebase.PROJECT_ID, clock),
            )
        decoder.decode(TestIdToken().signed())
        clock.now = TEST_NOW.plusSeconds(60)
        decoder.decode(TestIdToken().signed())

        assertFailsWith<TokenVerificationUnavailableException> { decoder.decode(TestIdToken(keyId = "new-key").signed()) }
    }

    @Test
    fun `cannot verify any token while Google's keys are unavailable`() {
        val decoder = decoder { throw ConnectException("Connection refused") }

        assertFailsWith<TokenVerificationUnavailableException> { decoder.decode(TestIdToken().signed()) }
    }

    private fun decoder(fetcher: KeyListFetcher = KeyListFetcher { KeyListResponse(200, TestFirebase.keyList(), "max-age=3600") }) =
        FirebaseJwtDecoder(GoogleX509JwkSource(fetcher, clock), FirebaseTokenValidator(TestFirebase.PROJECT_ID, clock))

    companion object {
        private val HOUR = Duration.ofHours(1)
        private val FIVE_MINUTES = Duration.ofMinutes(5)

        /** Every rejection of section 4 of StageKamp's M1-08 spec, and a few more. */
        @JvmStatic
        fun refusedTokens(): List<Arguments> =
            listOf(
                arguments(TokenRejection.MALFORMED, "not-a-jwt", "not a JWT"),
                arguments(TokenRejection.MALFORMED, "e30.e30.e30", "empty JSON header"),
                arguments(TokenRejection.MALFORMED, TestIdToken(expiresAt = TEST_NOW - HOUR).signed(), "expiry before the issue time"),
                arguments(TokenRejection.ALGORITHM, TestIdToken().unsigned(), "alg none"),
                arguments(TokenRejection.ALGORITHM, TestIdToken().signedWithPublicKeyAsHmacSecret(), "HS256 signed with the public key"),
                arguments(
                    TokenRejection.ALGORITHM,
                    TestIdToken(algorithm = JWSAlgorithm.RS512).signed(),
                    "RS512 signed with the published key",
                ),
                arguments(
                    TokenRejection.ALGORITHM,
                    TestIdToken(algorithm = JWSAlgorithm.PS256).signed(),
                    "PS256 signed with the published key",
                ),
                arguments(TokenRejection.UNKNOWN_KEY, TestIdToken(keyId = "unknown-key").signed(), "unknown kid"),
                arguments(TokenRejection.UNKNOWN_KEY, TestIdToken(keyId = null).signed(), "no kid"),
                arguments(TokenRejection.SIGNATURE, TestIdToken().withAlteredSignature(), "altered signature"),
                arguments(TokenRejection.SIGNATURE, TestIdToken(signingKey = TestFirebase.otherKey).signed(), "another key, same kid"),
                arguments(TokenRejection.EXPIRED, TestIdToken(issuedAt = TEST_NOW - HOUR - FIVE_MINUTES).signed(), "expired"),
                arguments(TokenRejection.ISSUED_IN_FUTURE, TestIdToken(issuedAt = TEST_NOW + FIVE_MINUTES).signed(), "iat in the future"),
                arguments(
                    TokenRejection.AUTHENTICATED_IN_FUTURE,
                    TestIdToken(authTime = TEST_NOW + FIVE_MINUTES).signed(),
                    "auth_time in the future",
                ),
                arguments(TokenRejection.AUTHENTICATED_IN_FUTURE, TestIdToken(authTime = null).signed(), "no auth_time"),
                arguments(TokenRejection.AUDIENCE, TestIdToken(audiences = listOf("other-project")).signed(), "wrong audience"),
                arguments(
                    TokenRejection.ISSUER,
                    TestIdToken(issuer = "https://securetoken.google.com/other-project").signed(),
                    "wrong issuer",
                ),
                arguments(TokenRejection.EXPIRED, TestIdToken(without = setOf("exp")).signed(), "no exp"),
                arguments(TokenRejection.ISSUED_IN_FUTURE, TestIdToken(without = setOf("iat")).signed(), "no iat"),
                arguments(TokenRejection.AUDIENCE, TestIdToken(without = setOf("aud")).signed(), "no aud"),
                arguments(TokenRejection.ISSUER, TestIdToken(without = setOf("iss")).signed(), "no iss"),
                arguments(TokenRejection.SUBJECT, TestIdToken(without = setOf("sub")).signed(), "no sub"),
                arguments(TokenRejection.SUBJECT, TestIdToken(uid = "").signed(), "empty sub"),
                arguments(TokenRejection.ANONYMOUS, TestIdToken(signInProvider = "anonymous").signed(), "anonymous sign-in"),
                arguments(TokenRejection.TYPE, TestIdToken(type = JOSEObjectType("at+jwt")).signed(), "typ at+jwt"),
                arguments(TokenRejection.SUBJECT, TestIdToken(uid = "u".repeat(129)).signed(), "sub of 129 characters"),
            )
    }
}
