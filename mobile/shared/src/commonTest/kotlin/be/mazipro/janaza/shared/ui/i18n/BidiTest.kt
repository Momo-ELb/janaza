package be.mazipro.janaza.shared.ui.i18n

import kotlin.test.Test
import kotlin.test.assertEquals

class BidiTest {
    @Test
    fun `N3 a phone number is isolated left to right`() {
        assertEquals("⁦+32 2 000 00 00⁩", Bidi.ltr("+32 2 000 00 00"))
    }

    @Test
    fun `N3 a Latin name is isolated with its own direction`() {
        assertEquals("⁨Rue de l’Exemple⁩", Bidi.firstStrong("Rue de l’Exemple"))
    }
}
