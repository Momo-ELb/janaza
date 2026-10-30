package be.mazipro.janaza.content

import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The detection of rule `personal-data` (a), ported from StageKamp's extraction/Contacts.kt: numbers, not dates. */
class ContactDetectionTests {
    @ParameterizedTest
    @ValueSource(
        strings = [
            "Appeler le 02 515 69 09 pour un rendez-vous",
            "Appeler le 02/515.69.09",
            "Appeler le (02) 515 69 09",
            "Appeler le +32 2 515 69 09",
            "Appeler le +32 (0)2 515 69 09",
            "Appeler le 0032 2 515 69 09",
            "Appeler le 0475 12 34 56",
            "Appeler le +32 475 12 34 56",
            "Appeler le +33 1 23 45 67 89",
            "Écrire à fictif@example.org",
            "Écrire à fictif (at) example (dot) org",
            "Écrire à fictif [arobase] example [point] org",
        ],
    )
    fun `N7 finds a phone number or an e-mail address in a text`(text: String) {
        assertTrue(containsPhoneOrEmail(text), text)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "Ordonnance du 29/11/2018, art. 21",
            "Arrêté du 20/12/2018, en vigueur le 18/01/2019",
            "Le 02.02.27 à 09.00, au cimetière",
            "Concession de 50 ans pour 3 corps",
            "Rue Montoyer 4, 1000 Bruxelles",
            "Vérifié le 2026-10-28",
            "Voir https://www.example.org/page/0225156909",
            "De 08:30 à 12:00",
            "Code REFNIS 21001",
        ],
    )
    fun `N7 does not take a date, an hour, an address or a URL for a phone number`(text: String) {
        assertFalse(containsPhoneOrEmail(text), text)
    }
}
