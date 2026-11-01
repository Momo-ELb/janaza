package be.mazipro.janaza.announcement.lifecycle

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.HexFormat

/**
 * The secret of the family's withdrawal link (C6; ADR 0003, R7): 16 bytes of a [SecureRandom], 128 bits, written in
 * base64url without padding (22 characters). Shown once in the answer to the publication; only its SHA-256 is stored,
 * and neither is ever logged.
 */
class WithdrawalToken private constructor(
    val token: String,
    val hash: String,
) {
    override fun toString(): String = "WithdrawalToken(<redacted>)"

    companion object {
        const val BYTES = 16
        private val random = SecureRandom()

        fun issue(): WithdrawalToken {
            val bytes = ByteArray(BYTES).also(random::nextBytes)
            val token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
            return WithdrawalToken(token, hash(token))
        }

        /** SHA-256 of a token as sent (its 22 ASCII characters), in lower-case hexadecimal (withdrawal_token_hash). */
        fun hash(token: String): String =
            HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.toByteArray(StandardCharsets.US_ASCII)))
    }
}
