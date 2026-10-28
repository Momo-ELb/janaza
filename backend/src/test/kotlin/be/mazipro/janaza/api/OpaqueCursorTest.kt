package be.mazipro.janaza.api

import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.Base64
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

/** Opaque keyset cursors (CLAUDE.md: cursor pagination): what a client sends back, and what it must not. */
class OpaqueCursorTest {
    private val id = UUID.fromString("019a3f4e-0000-7000-8000-000000000001")
    private val at = Instant.parse("2026-11-02T08:00:00Z")

    @Test
    fun `decodes the parts it encoded`() {
        val cursor = OpaqueCursor.encode("DISTANCE", 1250.5, id)

        assertEquals(listOf("DISTANCE", "1250.5", id.toString()), OpaqueCursor.decode(cursor, 3))
    }

    @Test
    fun `is URL safe and unpadded`() {
        val cursor = OpaqueCursor.encode("PRAYER", at, id)

        assertFalse(cursor.any { it in "+/=" }, cursor)
    }

    @Test
    fun `refuses a cursor that is not its own as an invalid cursor parameter`() {
        val wrongCount = Base64.getUrlEncoder().encodeToString("a|b".toByteArray())

        listOf("not base64!", "%%%", wrongCount, "").forEach { value ->
            val exception = assertFailsWith<InvalidParameterException>(value) { OpaqueCursor.decode(value, 3) }
            assertEquals("cursor", exception.parameter)
            assertEquals("unknown or corrupted cursor", exception.errors.single().message)
        }
    }

    @Test
    fun `turns a malformed part into an invalid cursor parameter`() {
        val (instant, uuid) = OpaqueCursor.decode(OpaqueCursor.encode("yesterday", "not-a-uuid"), 2)

        assertEquals("cursor", assertFailsWith<InvalidParameterException> { OpaqueCursor.parse { Instant.parse(instant) } }.parameter)
        assertEquals("cursor", assertFailsWith<InvalidParameterException> { OpaqueCursor.parse { UUID.fromString(uuid) } }.parameter)
        assertEquals(at, OpaqueCursor.parse { Instant.parse(OpaqueCursor.decode(OpaqueCursor.encode(at), 1).single()) })
    }
}
