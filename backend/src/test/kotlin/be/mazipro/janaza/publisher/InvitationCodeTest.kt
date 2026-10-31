package be.mazipro.janaza.publisher

import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The invitation codes (M2-15 spec, section 2.1): Crockford's base 32, 60 bits, SHA-256 only. */
class InvitationCodeTest {
    @Test
    fun `D2 issues 12 characters of Crockford's alphabet, read as XXXX-XXXX-XXXX, with the hash of the canonical form`() {
        val codes = List(1000) { InvitationCode.issue() }

        codes.forEach { code ->
            assertTrue(Regex("^[0-9A-HJKMNP-TV-Z]{4}-[0-9A-HJKMNP-TV-Z]{4}-[0-9A-HJKMNP-TV-Z]{4}$").matches(code.display), code.display)
            assertEquals(InvitationCode.hash(code.display.replace("-", "")), code.hash)
            assertTrue(Regex("^[0-9a-f]{64}$").matches(code.hash))
        }
        assertEquals(codes.size, codes.map { it.display }.toSet().size, "drawn at random")
        // Every character of the alphabet comes out, and none other.
        assertEquals(InvitationCode.ALPHABET.toSet(), codes.flatMap { it.display.replace("-", "").toList() }.toSet())
    }

    @Test
    fun `D2 hashes with SHA-256 in lower-case hexadecimal`() {
        // As printed by `printf AAAAAAAAAAAA | sha256sum`.
        assertEquals("0592cedeabbf836d8d1c7456417c7653ac208f71e904d3d0ab37faf711021aff", InvitationCode.hash("AAAAAAAAAAAA"))
    }

    @ParameterizedTest
    @ValueSource(strings = ["K7QM-3XPD-9RTW", "k7qm3xpd9rtw", " K7QM 3XPD 9RTW ", "K7QM\t3XPD\n9RTW", "k7Qm--3xPd--9rTw"])
    fun `D2 reads the code whatever its case, hyphens and spaces`(typed: String) {
        assertEquals("K7QM3XPD9RTW", InvitationCode.normalize(typed))
    }

    @Test
    fun `D2 reads I and L as 1, and O as 0, in both cases`() {
        assertEquals("A0B1C1D0E0F1", InvitationCode.normalize("aOb1-cLdo-e0fi"))
        assertEquals("A0B1C1D0E0F1", InvitationCode.normalize("AoBlCIDOE0FL"))
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "K7QM-3XPD", "K7QM-3XPD-9RTWX", "K7QM-3XPD-9RTU", "K7QM_3XPD_9RTW", "K7QM-3XPD-9RT€", "K7QM-3XPD-9RTß"])
    fun `D2 refuses what cannot be a code`(typed: String) {
        assertNull(InvitationCode.normalize(typed))
    }

    @Test
    fun `P2 never shows an issued code in its toString`() {
        val code = InvitationCode.issue()

        assertFalse(code.display in code.toString() || code.hash in code.toString(), code.toString())
    }
}
