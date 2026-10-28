package be.mazipro.janaza.security

import be.mazipro.janaza.TEST_NOW
import be.mazipro.janaza.TestFirebase
import org.junit.jupiter.api.Test
import org.springframework.security.oauth2.jwt.Jwt
import java.time.Clock
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The claim rules of Firebase ID tokens, at [TEST_NOW], with 60 seconds of clock skew. */
class FirebaseTokenValidatorTest {
    private val validator = FirebaseTokenValidator(TestFirebase.PROJECT_ID, Clock.fixed(TEST_NOW, ZoneOffset.UTC))

    @Test
    fun `accepts the claims of a Firebase ID token`() {
        assertNull(rejection())
        assertFalse(validator.validate(jwt()).hasErrors())
    }

    @Test
    fun `requires an expiry in the future, within 60 seconds`() {
        assertNull(rejection { expiresAt(TEST_NOW.minusSeconds(59)) })
        assertEquals(TokenRejection.EXPIRED, rejection { expiresAt(TEST_NOW.minusSeconds(60)) })
        assertEquals(TokenRejection.EXPIRED, rejection { claims { it.remove("exp") } })
    }

    @Test
    fun `requires an issue time in the past, within 60 seconds`() {
        assertNull(rejection { issuedAt(TEST_NOW.plusSeconds(60)) })
        assertEquals(TokenRejection.ISSUED_IN_FUTURE, rejection { issuedAt(TEST_NOW.plusSeconds(61)) })
        assertEquals(TokenRejection.ISSUED_IN_FUTURE, rejection { claims { it.remove("iat") } })
    }

    @Test
    fun `requires an authentication time in the past, within 60 seconds`() {
        assertNull(rejection { claim("auth_time", TEST_NOW.plusSeconds(60).epochSecond) })
        assertEquals(TokenRejection.AUTHENTICATED_IN_FUTURE, rejection { claim("auth_time", TEST_NOW.plusSeconds(61).epochSecond) })
        assertEquals(TokenRejection.AUTHENTICATED_IN_FUTURE, rejection { claims { it.remove("auth_time") } })
        assertEquals(TokenRejection.AUTHENTICATED_IN_FUTURE, rejection { claim("auth_time", "yesterday") })
    }

    @Test
    fun `requires the project as the only audience`() {
        assertEquals(TokenRejection.AUDIENCE, rejection { audience(listOf("other-project")) })
        assertEquals(TokenRejection.AUDIENCE, rejection { audience(listOf(TestFirebase.PROJECT_ID, "other-project")) })
        assertEquals(TokenRejection.AUDIENCE, rejection { claims { it.remove("aud") } })
    }

    @Test
    fun `requires the project's Firebase issuer`() {
        assertEquals(TokenRejection.ISSUER, rejection { issuer("https://securetoken.google.com/other-project") })
        assertEquals(TokenRejection.ISSUER, rejection { issuer("${TestFirebase.ISSUER}/") })
        assertEquals(TokenRejection.ISSUER, rejection { issuer("https://accounts.google.com") })
    }

    @Test
    fun `requires a UID of 1 to 128 characters as subject`() {
        assertNull(rejection { subject("u".repeat(128)) })
        assertEquals(TokenRejection.SUBJECT, rejection { subject("u".repeat(129)) })
        assertEquals(TokenRejection.SUBJECT, rejection { subject("") })
        assertEquals(TokenRejection.SUBJECT, rejection { subject("uid\u0000") })
        assertEquals(TokenRejection.SUBJECT, rejection { claims { it.remove("sub") } })
    }

    @Test
    fun `refuses an anonymous sign-in`() {
        assertEquals(TokenRejection.ANONYMOUS, rejection { claim("firebase", mapOf("sign_in_provider" to "anonymous")) })
        assertNull(rejection { claim("firebase", mapOf("sign_in_provider" to "google.com")) })
        assertNull(rejection { claim("firebase", "not an object") })
    }

    @Test
    fun `reports the broken rule as a token rejection error`() {
        val result = validator.validate(jwt { expiresAt(TEST_NOW.minusSeconds(300)) })

        assertTrue(result.hasErrors())
        assertEquals(TokenRejection.EXPIRED, (result.errors.single() as TokenRejectionError).reason)
        assertEquals("invalid_token", result.errors.single().errorCode)
    }

    private fun rejection(customize: Jwt.Builder.() -> Unit = {}): TokenRejection? = validator.rejection(jwt(customize))

    private fun jwt(customize: Jwt.Builder.() -> Unit = {}): Jwt =
        Jwt
            .withTokenValue("token")
            .header("alg", "RS256")
            .issuer(TestFirebase.ISSUER)
            .audience(listOf(TestFirebase.PROJECT_ID))
            .subject("test-uid")
            .issuedAt(TEST_NOW.minusSeconds(600))
            .expiresAt(TEST_NOW.plusSeconds(3000))
            .claim("auth_time", TEST_NOW.minusSeconds(1200).epochSecond)
            .apply(customize)
            .build()
}
