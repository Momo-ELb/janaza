package be.mazipro.janaza.announcement.rules

import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The name of the deceased as the API accepts it (N5; ADR 0003, point 4; M2-17 spec, section 5.3). Fictitious names only. */
class DeceasedNamesTest {
    @Test
    fun `N5 normalizes to NFC, turns every Unicode space into one space and trims the spaces only`() {
        assertEquals("Fictif Élodie", DeceasedNames.normalize("Fictif E\u0301lodie"))
        assertEquals("Fictif Exemple Test", DeceasedNames.normalize("\u00A0 Fictif\u2007\u202F Exemple\u3000Test  "))
        // A tab or a line feed is not a space: it stays, and the format refuses it, rather than being removed silently.
        assertEquals("\tFictif Exemple", DeceasedNames.normalize("\tFictif Exemple "))
        assertFalse(DeceasedNames.isValid(DeceasedNames.normalize("\tFictif Exemple")))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "Fi",
            "Fictif",
            "Fictif Exemple",
            "Fictif M. O'Neil d\u2019Ath",
            "Fictif van der Berg-Exemple",
            "Fictif İbrahim Öztürk-Çağlar",
            "Fictif \u0645\u064F\u062D\u064E\u0645\u0651\u064E\u062F",
            "Fictif \u0688\u0627\u0631",
        ],
    )
    fun `N5 accepts letters of any script, spaces, apostrophes, hyphens, periods and Arabic diacritics`(name: String) {
        assertTrue(DeceasedNames.isValid(name), name)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "F",
            "Fictif Exemple 1950",
            "Fictif \u0661\u0669\u0665\u0660",
            "Fictif \u0967\u096F",
            "Fictif \u2167",
            "Fictif Exemple, cancer",
            "Fictif Exemple \uD83D\uDE4F",
            "Fictif \u200FExemple",
            "Fictif \u200DExemple",
            "Fictif E\u0301",
            // Arabic marks that glibc's [[:alpha:]] refuses: noon ghunna, small high rounded zero, and a rounded high stop
            // with filled centre after a small low meem (accepted).
            "Fictif \u0628\u0658",
            "Fictif \u0628\u06df",
            "Fictif \u0628\u06ed\u06ec",
            "-Fictif",
            " Fictif",
            "Fictif\u0000",
            "Fictif \uD800",
        ],
    )
    fun `N5 refuses a digit of any script, a comma, an emoji, a format character, another mark, or no letter first`(name: String) {
        assertFalse(DeceasedNames.isValid(name), name.length.toString())
    }

    @Test
    fun `N5 counts 2 to 80 code points, as char_length in the database`() {
        assertTrue(DeceasedNames.isValid("Fictif " + "a".repeat(73)))
        assertFalse(DeceasedNames.isValid("Fictif " + "a".repeat(74)))
        // Letters outside the BMP count one code point each, two UTF-16 units: 80 code points, 153 units.
        val outsideBmp = String(Character.toChars(0x1D400))
        assertTrue(DeceasedNames.isValid("Fictif " + outsideBmp.repeat(73)))
        assertFalse(DeceasedNames.isValid("Fictif " + outsideBmp.repeat(74)))
        assertEquals(
            "must be 2 to 80 letters, spaces, apostrophes, hyphens or periods, starting with a letter",
            DeceasedNames.FORMAT_MESSAGE,
        )
    }

    @Test
    fun `E1 the test mode accepts Fictif alone and the names that start with Fictif and a space`() {
        assertTrue(DeceasedNames.isFictitious("Fictif"))
        assertTrue(DeceasedNames.isFictitious("Fictif Exemple"))
        assertFalse(DeceasedNames.isFictitious("Fictifx Exemple"))
        assertFalse(DeceasedNames.isFictitious(listOf("Exemple", "Fictif").joinToString(" ")))
        assertFalse(DeceasedNames.isFictitious("fictif Exemple"))
    }
}
