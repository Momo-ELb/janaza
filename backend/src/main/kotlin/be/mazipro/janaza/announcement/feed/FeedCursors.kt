package be.mazipro.janaza.announcement.feed

import be.mazipro.janaza.api.OpaqueCursor
import org.springframework.stereotype.Component
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The position of the last item of a page of the public feed (M2-21 spec, section 3): the [search] it belongs to (its kind
 * and its criterion, [FeedCriterion.search]), then the sort keys, the prayer date, the rank of the prayer in the day and
 * the short id of the announcement, which only breaks ties (privacy review of M2-23, M2).
 */
data class FeedCursor(
    val search: String,
    val prayerDate: LocalDate,
    val prayerRank: Int,
    val shortId: String,
) {
    // The short id opens the page of the announcement (ADR 0005).
    override fun toString(): String = "FeedCursor(search=$search, prayerDate=$prayerDate, prayerRank=$prayerRank)"
}

/**
 * The cursors of the public feed, encrypted (privacy review of the sprint 3 specs, P1): a readable cursor would give the
 * short id of an announcement, the bearer link of its page (ADR 0005), to anyone who reads the feed. AES-GCM with a
 * 256-bit key drawn from a [SecureRandom] when the application starts and kept in memory only, a new 96-bit nonce per
 * cursor, then base64url. Nobody can read a cursor
 * nor forge one; after a restart, or from another instance during a deployment, a cursor no longer decrypts and gets the
 * 400 of any invalid cursor, so that the client starts again from the first page.
 *
 * The cursors of the publisher and admin lists stay those of [OpaqueCursor]: their readers hold an account.
 */
@Component
class FeedCursors {
    private val key: SecretKey = KeyGenerator.getInstance(ALGORITHM).apply { init(KEY_BITS, random) }.generateKey()

    /** [cursor], encrypted then encoded in base64url without padding. */
    fun encode(cursor: FeedCursor): String {
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val plain = listOf(cursor.search, cursor.prayerDate, cursor.prayerRank, cursor.shortId).joinToString(SEPARATOR)
        val sealed = cipher(Cipher.ENCRYPT_MODE, nonce).doFinal(plain.toByteArray(StandardCharsets.UTF_8))
        return ENCODER.encodeToString(
            ByteBuffer
                .allocate(nonce.size + sealed.size)
                .put(nonce)
                .put(sealed)
                .array(),
        )
    }

    /** The cursor of [value], or the 400 "unknown or corrupted cursor" of any value this instance did not encrypt. */
    fun decode(value: String): FeedCursor {
        if (value.length > MAX_LENGTH) OpaqueCursor.invalid()
        return try {
            val bytes = Base64.getUrlDecoder().decode(value)
            if (bytes.size < NONCE_BYTES + TAG_BYTES) OpaqueCursor.invalid()
            val plain = cipher(Cipher.DECRYPT_MODE, bytes.copyOfRange(0, NONCE_BYTES)).doFinal(bytes, NONCE_BYTES, bytes.size - NONCE_BYTES)
            val parts = String(plain, StandardCharsets.UTF_8).split(SEPARATOR)
            if (parts.size != PARTS || !SHORT_ID.matches(parts.last())) OpaqueCursor.invalid()
            FeedCursor(parts[0], LocalDate.parse(parts[1]), parts[2].toInt(), parts.last())
        } catch (_: GeneralSecurityException) {
            OpaqueCursor.invalid()
        } catch (_: IllegalArgumentException) {
            OpaqueCursor.invalid()
        } catch (_: DateTimeParseException) {
            OpaqueCursor.invalid()
        }
    }

    private fun cipher(
        mode: Int,
        nonce: ByteArray,
    ): Cipher =
        Cipher.getInstance(TRANSFORMATION).apply {
            init(mode, key, GCMParameterSpec(TAG_BYTES * Byte.SIZE_BITS, nonce))
            // Binds a cursor to its purpose: a ciphertext of another use of the same key, if one ever existed, never decrypts.
            updateAAD(PURPOSE)
        }
}

private const val ALGORITHM = "AES"
private const val TRANSFORMATION = "AES/GCM/NoPadding"
private const val KEY_BITS = 256
private const val NONCE_BYTES = 12
private const val TAG_BYTES = 16
private const val SEPARATOR = "|"
private const val PARTS = 4
private val SHORT_ID = Regex("^[0-9A-Za-z]{10}$")

/** Far more than a cursor needs (about 120 characters): anything longer is refused before it is decoded. */
private const val MAX_LENGTH = 512

private val PURPOSE = "janaza/announcement-feed-cursor/v1".toByteArray(StandardCharsets.US_ASCII)
private val ENCODER = Base64.getUrlEncoder().withoutPadding()
private val random = SecureRandom()
