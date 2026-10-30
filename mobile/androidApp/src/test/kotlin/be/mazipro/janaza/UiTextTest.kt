package be.mazipro.janaza

import androidx.compose.runtime.CompositionLocalProvider
import be.mazipro.janaza.shared.resources.Res
import be.mazipro.janaza.shared.resources.step_call_now_description
import be.mazipro.janaza.shared.ui.i18n.Bidi
import be.mazipro.janaza.shared.ui.i18n.LocalTextTransform
import be.mazipro.janaza.shared.ui.i18n.uiText
import be.mazipro.janaza.shared.ui.step.FICTITIOUS_PHONE_NUMBER
import be.mazipro.janaza.testing.PseudoLocales
import be.mazipro.janaza.testing.createRobolectricComposeRule
import org.jetbrains.compose.resources.stringResource
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** uiText(resource, args): the pseudo-locale transforms the template, never the data inserted in it (ADR 0008). */
@RunWith(RobolectricTestRunner::class)
class UiTextTest {
    @get:Rule
    val compose = createRobolectricComposeRule()

    private val contact = "Fictif Pompes funèbres"
    private val number = Bidi.ltr(FICTITIOUS_PHONE_NUMBER)

    @Test
    fun `N3 the ar-XB fallback transforms the template, then the arguments go in unchanged`() {
        var template = ""
        var text = ""
        compose.setContent {
            template = stringResource(Res.string.step_call_now_description)
            CompositionLocalProvider(LocalTextTransform provides PseudoLocales.ArXbFallback) {
                text = uiText(Res.string.step_call_now_description, contact, number)
            }
        }
        compose.waitForIdle()

        val expected =
            PseudoLocales.ArXbFallback
                .transform(template)
                .replace("%1\$s", contact)
                .replace("%2\$s", number)
        assertEquals(expected, text)
        // Transformed after formatting, the words of the name would be split by RTL marks and lengthen the filler.
        assertTrue(contact in text && number in text, text)
    }

    @Test
    fun `N3 without a transform uiText formats like Compose Multiplatform`() {
        var reference = ""
        var text = ""
        compose.setContent {
            reference = stringResource(Res.string.step_call_now_description, contact, number)
            text = uiText(Res.string.step_call_now_description, contact, number)
        }
        compose.waitForIdle()

        assertEquals(reference, text)
    }
}
