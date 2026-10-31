package be.mazipro.janaza.publisher

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Duration
import java.util.HexFormat
import java.util.Locale

/** A new invitation code: the form read to the person, shown once, and the only form stored, its hash. */
class IssuedCode(
    val display: String,
    val hash: String,
) {
    override fun toString(): String = "IssuedCode(<redacted>)"
}

/**
 * The one-time code that links an account to a publisher row (M2-15 spec, section 2.1): 12 characters of Crockford's
 * alphabet drawn from a [SecureRandom], 60 bits, read over the phone as `XXXX-XXXX-XXXX` during the verification call.
 * Only its SHA-256 is stored; the code itself is never stored nor logged.
 */
object InvitationCode {
    /** Crockford's base 32: no I, L, O nor U, which a person on the phone could take for another character. */
    const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    const val LENGTH = 12
    val VALIDITY: Duration = Duration.ofHours(72)

    private const val GROUP = 4
    private val random = SecureRandom()

    fun issue(): IssuedCode {
        val canonical = String(CharArray(LENGTH) { ALPHABET[random.nextInt(ALPHABET.length)] })
        return IssuedCode(canonical.chunked(GROUP).joinToString("-"), hash(canonical))
    }

    /**
     * The code as typed, in its canonical form, or null when it cannot be a code: upper case, without hyphens nor spaces,
     * I and L read as 1, O read as 0 (Crockford's decoding).
     */
    fun normalize(typed: String): String? {
        val canonical =
            typed
                .uppercase(Locale.ROOT)
                .filterNot { it == '-' || it.isWhitespace() }
                .map {
                    when (it) {
                        'I', 'L' -> '1'
                        'O' -> '0'
                        else -> it
                    }
                }.joinToString("")
        return canonical.takeIf { it.length == LENGTH && it.all { char -> char in ALPHABET } }
    }

    /** SHA-256 of a canonical code, in lower-case hexadecimal (publisher.invitation_code_hash). */
    fun hash(canonical: String): String =
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(StandardCharsets.US_ASCII)))
}
