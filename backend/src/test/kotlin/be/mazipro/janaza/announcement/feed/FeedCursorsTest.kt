package be.mazipro.janaza.announcement.feed

import be.mazipro.janaza.api.InvalidParameterException
import be.mazipro.janaza.api.ParameterError
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer
import java.time.LocalDate
import java.util.Base64
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals

/**
 * The encrypted cursor of the public feed (privacy review of the sprint 3 specs, P1; M2-21 spec, section 3): only the
 * instance that encrypted it reads it back; nobody reads the id of the announcement in it, nor forges one.
 */
class FeedCursorsTest {
    private val cursors = FeedCursors()

    @Test
    fun `P1 a cursor goes back to its search and keys, and never holds the id of the announcement`() {
        val encoded = cursors.encode(CURSOR)

        assertEquals(CURSOR, cursors.decode(encoded))
        val bytes = Base64.getUrlDecoder().decode(encoded)
        assertFalse(ID.toString() in String(bytes, Charsets.ISO_8859_1))
        assertFalse(ID.toString().replace("-", "") in String(bytes, Charsets.ISO_8859_1))
        assertFalse(contains(bytes, uuidBytes(ID)), "the 16 bytes of the id")
        // A new nonce each time: two cursors of one position do not even compare.
        assertNotEquals(encoded, cursors.encode(CURSOR))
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
            encoder.encodeToString("c:21004|2026-12-03|2|$ID".toByteArray()),
        ).forEach(::assertInvalid)
    }

    private fun assertInvalid(value: String) {
        val refused = assertFailsWith<InvalidParameterException>(value) { cursors.decode(value) }
        assertEquals(listOf(ParameterError("cursor", "unknown or corrupted cursor")), refused.errors)
    }

    private fun uuidBytes(id: UUID): ByteArray =
        ByteBuffer
            .allocate(UUID_BYTES)
            .putLong(id.mostSignificantBits)
            .putLong(id.leastSignificantBits)
            .array()

    private fun contains(
        haystack: ByteArray,
        needle: ByteArray,
    ): Boolean = (0..haystack.size - needle.size).any { start -> needle.indices.all { haystack[start + it] == needle[it] } }

    private companion object {
        const val UUID_BYTES = 16
        val ID: UUID = UUID.fromString("0192f0c4-0000-7000-8000-000000000001")
        val CURSOR = FeedCursor("c:21004", LocalDate.of(2026, 12, 3), 2, ID)
    }
}
