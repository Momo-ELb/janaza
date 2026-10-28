package be.mazipro.janaza.security

import org.springframework.security.oauth2.core.OAuth2Error
import org.springframework.security.oauth2.core.OAuth2ErrorCodes
import org.springframework.security.oauth2.core.OAuth2TokenValidator
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.jwt.JwtClaimNames
import java.time.Clock
import java.time.Duration
import java.time.Instant

/** Why a bearer token was refused. Logged as a security event, never sent to the client (StageKamp ADR 0006). */
enum class TokenRejection(
    val description: String,
) {
    MISSING("no bearer token"),
    MALFORMED("not a well-formed bearer token"),
    ALGORITHM("not signed with RS256"),
    UNKNOWN_KEY("signed with a key that is not one of Firebase's"),
    SIGNATURE("invalid signature"),
    EXPIRED("expired, or without exp"),
    ISSUED_IN_FUTURE("issued in the future, or without iat"),
    AUTHENTICATED_IN_FUTURE("authenticated in the future, or without auth_time"),
    AUDIENCE("not issued for this Firebase project"),
    ISSUER("not issued by Firebase for this project"),
    SUBJECT("missing or invalid subject"),
    ANONYMOUS("anonymous sign-in"),
    TYPE("typ header other than JWT"),
}

/** A broken claim rule, with its [reason]. */
class TokenRejectionError(
    val reason: TokenRejection,
) : OAuth2Error(OAuth2ErrorCodes.INVALID_TOKEN, reason.description, null)

/**
 * The claim rules of Firebase ID tokens ("Verify ID tokens" in Firebase's documentation, StageKamp ADR 0006), with [CLOCK_SKEW]
 * of tolerance on the times:
 * - exp in the future, iat and auth_time in the past, all three required (Spring's JwtTimestampValidator accepts a
 *   token without exp, so it is not used);
 * - aud is the project ID, alone, and iss is https://securetoken.google.com/<project ID>;
 * - sub, the Firebase UID, is not empty and has at most [MAX_UID_LENGTH] characters;
 * - the user did not sign in anonymously (firebase.sign_in_provider): an account needs a real identity.
 *
 * The header rules (RS256, a kid among Google's keys) are checked with the signature, by the decoder.
 */
class FirebaseTokenValidator(
    private val projectId: String,
    private val clock: Clock,
) : OAuth2TokenValidator<Jwt> {
    private val issuer = "${FirebaseProperties.ISSUER_PREFIX}$projectId"

    override fun validate(token: Jwt): OAuth2TokenValidatorResult =
        rejection(token)?.let { OAuth2TokenValidatorResult.failure(TokenRejectionError(it)) } ?: OAuth2TokenValidatorResult.success()

    /** The first rule that [token] breaks, or null when it follows them all. */
    fun rejection(token: Jwt): TokenRejection? {
        val now = clock.instant()
        return when {
            token.expiresAt.let { it == null || !now.isBefore(it + CLOCK_SKEW) } -> TokenRejection.EXPIRED
            isInFuture(token.issuedAt, now) -> TokenRejection.ISSUED_IN_FUTURE
            isInFuture(authTime(token), now) -> TokenRejection.AUTHENTICATED_IN_FUTURE
            token.audience != listOf(projectId) -> TokenRejection.AUDIENCE
            token.getClaimAsString(JwtClaimNames.ISS) != issuer -> TokenRejection.ISSUER
            !isValidUid(token.subject) -> TokenRejection.SUBJECT
            isAnonymous(token) -> TokenRejection.ANONYMOUS
            else -> null
        }
    }

    /** A missing time is treated as in the future: the rule requires it. */
    private fun isInFuture(
        time: Instant?,
        now: Instant,
    ): Boolean = time == null || time.isAfter(now + CLOCK_SKEW)

    private fun authTime(token: Jwt): Instant? =
        try {
            token.getClaimAsInstant(AUTH_TIME)
        } catch (_: IllegalArgumentException) {
            null
        }

    private fun isAnonymous(token: Jwt): Boolean = (token.claims[FIREBASE] as? Map<*, *>)?.get(SIGN_IN_PROVIDER) == ANONYMOUS_PROVIDER

    // The database cannot store NUL in text, and the length is checked in UTF-16 units like Firebase does.
    private fun isValidUid(uid: String?): Boolean = !uid.isNullOrEmpty() && uid.length <= MAX_UID_LENGTH && '\u0000' !in uid

    companion object {
        val CLOCK_SKEW: Duration = Duration.ofSeconds(60)
        const val MAX_UID_LENGTH = 128
        const val AUTH_TIME = "auth_time"
        private const val FIREBASE = "firebase"
        private const val SIGN_IN_PROVIDER = "sign_in_provider"
        private const val ANONYMOUS_PROVIDER = "anonymous"
    }
}
