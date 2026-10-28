package be.mazipro.janaza.security

import com.nimbusds.jose.Header
import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jwt.JWTParser
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm
import org.springframework.security.oauth2.jwt.BadJwtException
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.oauth2.jwt.JwtException
import org.springframework.security.oauth2.jwt.JwtTypeValidator
import org.springframework.security.oauth2.jwt.JwtValidationException
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder
import java.text.ParseException

/** A bearer token that is not a valid Firebase ID token of this project, for [reason]. */
class RejectedTokenException(
    val reason: TokenRejection,
) : BadJwtException("Bearer token rejected: ${reason.description}")

/** Google's keys could not be obtained: no token can be verified for now. Not the client's fault (503). */
class TokenVerificationUnavailableException : JwtException("Firebase public keys are unavailable")

/**
 * Verifies Firebase ID tokens (StageKamp ADR 0006): an RS256 signature by one of the keys of [keySource], then the typ header
 * (Spring's check: JWT or absent) and the claims ([FirebaseTokenValidator]).
 *
 * A refused token raises [RejectedTokenException], whose only content is the reason: neither the token nor the messages
 * of the JWT libraries, which may quote it, so that no log line, even at debug level, can contain a part of a token.
 */
class FirebaseJwtDecoder(
    private val keySource: GoogleX509JwkSource,
    validator: FirebaseTokenValidator,
) : JwtDecoder {
    private val delegate: NimbusJwtDecoder =
        NimbusJwtDecoder
            .withJwkSource(keySource)
            .jwsAlgorithm(SignatureAlgorithm.RS256)
            .build()
            .apply { setJwtValidator(DelegatingOAuth2TokenValidator(JwtTypeValidator.jwt(), validator)) }

    // The causes are dropped on purpose: their messages may quote the token.
    @Suppress("SwallowedException")
    override fun decode(token: String): Jwt =
        try {
            delegate.decode(token)
        } catch (exception: JwtValidationException) {
            // The type validator is the only one whose errors are not token rejection errors.
            val reason = exception.errors.firstNotNullOfOrNull { (it as? TokenRejectionError)?.reason }
            throw RejectedTokenException(reason ?: TokenRejection.TYPE)
        } catch (exception: BadJwtException) {
            throw RejectedTokenException(rejection(token, exception))
        } catch (exception: JwtException) {
            throw TokenVerificationUnavailableException()
        }

    /** Why the signature check refused [token]. */
    private fun rejection(
        token: String,
        failure: BadJwtException,
    ): TokenRejection {
        // Unparsable JSON, or claims that Spring cannot hold (an expiry before the issue time).
        val malformed = generateSequence<Throwable>(failure) { it.cause }.any { it is ParseException || it is IllegalArgumentException }
        val header = if (malformed) null else header(token)
        return when {
            header == null -> TokenRejection.MALFORMED
            header !is JWSHeader || header.algorithm != JWSAlgorithm.RS256 -> TokenRejection.ALGORITHM
            !keySource.hasKey(header.keyID) -> TokenRejection.UNKNOWN_KEY
            else -> TokenRejection.SIGNATURE
        }
    }

    private fun header(token: String): Header? =
        try {
            JWTParser.parse(token).header
        } catch (_: ParseException) {
            null
        }
}
