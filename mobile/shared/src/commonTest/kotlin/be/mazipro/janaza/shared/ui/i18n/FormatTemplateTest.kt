package be.mazipro.janaza.shared.ui.i18n

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** The formatting of uiText(resource, args), the same as Compose Multiplatform resources (spike M3-02). */
class FormatTemplateTest {
    @Test
    fun `N3 each positional placeholder takes its argument, in any order`() {
        assertEquals(
            "Appeler maintenant : Fictif Pompes funèbres, +32 2 000 00 00",
            formatTemplate("Appeler maintenant : %1\$s, %2\$s", listOf("Fictif Pompes funèbres", "+32 2 000 00 00")),
        )
        assertEquals("3 sur 7, 3", formatTemplate("%2\$d sur %1\$d, %2\$d", listOf("7", "3")))
    }

    @Test
    fun `N3 an argument is inserted as it is, even with format characters`() {
        assertEquals("Fictif %1\$s \$1 \\", formatTemplate("%1\$s", listOf("Fictif %1\$s \$1 \\")))
    }

    @Test
    fun `N3 a text without placeholder is left unchanged`() {
        assertEquals("100 % des étapes", formatTemplate("100 % des étapes", emptyList()))
    }

    @Test
    fun `N3 a missing argument fails`() {
        assertFailsWith<IndexOutOfBoundsException> { formatTemplate("%2\$s", listOf("Fictif")) }
    }
}
