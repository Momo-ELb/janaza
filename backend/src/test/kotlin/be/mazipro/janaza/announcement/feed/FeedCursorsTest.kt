package be.mazipro.janaza.announcement.feed

import be.mazipro.janaza.api.InvalidParameterException
import be.mazipro.janaza.api.ParameterError
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.util.Base64
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals

/**
 * The encrypted cursor of the public feed (privacy review of the sprint 3 specs, P1; M2-21 spec, section 3): only the
 * instance that encrypted it reads it back; nobody reads the short id of the announcement in it, nor forges one. The short
 * id breaks the ties, never the UUID v7 (privacy review of M2-23, M2).
 */
class FeedCursorsTest {
    private val cursors = FeedCursors()

    @Test
    fun `P1 M2 a cursor goes back to its search and keys, and never shows the short id of the announcement`() {
        val encoded = cursors.encode(CURSOR)

        assertEquals(CURSOR, cursors.decode(encoded))
        val bytes = Base64.getUrlDecoder().decode(encoded)
        assertFalse(SHORT_ID in String(bytes, Charsets.ISO_8859_1))
        assertFalse(SHORT_ID in encoded)
        assertFalse(SHORT_ID in CURSOR.toString(), "nor in a log")
        // A new nonce each time: two cursors of one position do not even compare.
        assertNotEquals(encoded, cursors.encode(CURSOR))
    }

    @Test
    fun `M2 a cursor whose short id is not one, even encrypted by this instance, is unknown or corrupted`() {
        listOf("Short", "AbCdEfGhI!", "AbCdEf|hIj", "AbCdEfGhIjK").forEach { shortId ->
            assertInvalid(cursors.encode(CURSOR.copy(shortId = shortId)))
        }
    }

    @Test
    fun `P1 a cursor of another instance, as after a restart, is unknown or corrupted`() {
        val before = FeedCursors().encode(CURSOR)

        assertInvalid(before)
    }

    @Test
    fun `P1 a cursor changed by one byte, cut, malformed, too long or forged is unknown or corrupted`() {
        val bytes = Base64.getUrlDecoder().decode(cursors.encode(CURSOR))
        val encoder = Base64.getUrlEncoder().withoutPadding()

        bytes.indices.forEach { index ->
            val changed = bytes.copyOf().also { it[index] = (it[index].toInt() xor 1).toByte() }
            assertInvalid(encoder.encodeToString(changed))
        }
        listOf(
            encoder.encodeToString(bytes.copyOf(bytes.size - 1)),
            encoder.encodeToString(bytes.copyOf(20)),
            "not base64url!",
            "",
            "A".repeat(600),
            // A readable cursor of OpaqueCursor's kind is refused too.
            encoder.encodeToString("c:21004|2026-12-03|2|$SHORT_ID".toByteArray()),
        ).forEach(::assertInvalid)
    }

    private fun assertInvalid(value: String) {
        val refused = assertFailsWith<InvalidParameterException>(value) { cursors.decode(value) }
        assertEquals(listOf(ParameterError("cursor", "unknown or corrupted cursor")), refused.errors)
    }

    private companion object {
        const val SHORT_ID = "AbCdEfGhIj"
        val CURSOR = FeedCursor("c:21004", LocalDate.of(2026, 12, 3), 2, SHORT_ID)
    }
}
