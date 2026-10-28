package be.mazipro.janaza.security

import org.springframework.security.authentication.AbstractAuthenticationToken

/**
 * The Firebase UID of an authenticated request, the external key of its account (StageKamp ADR 0003). Its toString hides the
 * value, so that a UID never reaches a log, even through a debug message that prints the authentication.
 */
class FirebaseUid(
    val value: String,
) {
    override fun equals(other: Any?): Boolean = other is FirebaseUid && other.value == value

    override fun hashCode(): Int = value.hashCode()

    override fun toString(): String = "FirebaseUid(redacted)"
}

/** A request authenticated by a verified Firebase ID token. The token itself is not kept. */
class FirebaseAuthentication(
    private val uid: FirebaseUid,
) : AbstractAuthenticationToken(emptyList()) {
    init {
        isAuthenticated = true
    }

    override fun getPrincipal(): FirebaseUid = uid

    override fun getCredentials(): Any? = null

    override fun equals(other: Any?): Boolean = other is FirebaseAuthentication && other.uid == uid

    override fun hashCode(): Int = uid.hashCode()
}
