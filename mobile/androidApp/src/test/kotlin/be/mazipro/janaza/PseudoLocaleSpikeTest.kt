package be.mazipro.janaza

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.LayoutDirection
import be.mazipro.janaza.shared.resources.Res
import be.mazipro.janaza.shared.resources.entry_title
import be.mazipro.janaza.shared.ui.step.FICTITIOUS_PHONE_NUMBER
import be.mazipro.janaza.shared.ui.step.PhoneNumberText
import be.mazipro.janaza.shared.ui.theme.JanazaTheme
import be.mazipro.janaza.testing.PseudoLocales
import be.mazipro.janaza.testing.createRobolectricComposeRule
import org.jetbrains.compose.resources.stringResource
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/**
 * Spike M3-02 (docs/specs/M3-02-spike-rtl.md): what the Android pseudo-locales reach in a Compose Multiplatform app.
 * If CMP one day pseudo-localises its resources, the "does not reach" tests fail: drop the fallback then.
 */
@RunWith(RobolectricTestRunner::class)
class PseudoLocaleSpikeTest {
    @get:Rule
    val compose = createRobolectricComposeRule()

    private val frenchTitle = "Les premières 72 heures"

    @Test
    @Config(qualifiers = "ar-rXB")
    fun `N3 ar-XB lays Compose out right to left`() {
        var direction: LayoutDirection? = null
        compose.setContent { direction = LocalLayoutDirection.current }
        compose.waitForIdle()

        assertEquals(LayoutDirection.Rtl, direction)
    }

    @Test
    @Config(qualifiers = "ar-rXB")
    fun `ADR 0008 ar-XB transforms Android resources, as the fallback does`() {
        val label = RuntimeEnvironment.getApplication().getString(R.string.app_name)

        assertEquals("‏‮Janaza‬‏ ‏‮BE‬‏", label)
        assertEquals(label, PseudoLocales.bidi("Janaza BE"))
    }

    @Test
    @Config(qualifiers = "en-rXA")
    fun `ADR 0008 en-XA transforms Android resources, lengthened as the fallback does`() {
        val label = RuntimeEnvironment.getApplication().getString(R.string.app_name)

        assertEquals("[Ĵåñåžå βÉ one two]", label)
        assertEquals("Janaza BE one two", PseudoLocales.expand("Janaza BE"))
    }

    @Test
    @Config(qualifiers = "ar-rXB")
    fun `ADR 0008 ar-XB does not reach Compose Multiplatform resources`() {
        assertEquals(frenchTitle, composeResourceText())
    }

    @Test
    @Config(qualifiers = "en-rXA")
    fun `ADR 0008 en-XA does not reach Compose Multiplatform resources`() {
        assertEquals(frenchTitle, composeResourceText())
    }

    @Test
    @Config(qualifiers = "ar-rXB")
    fun `ADR 0008 a phone number stays left to right in an RTL layout, a bare one does not`() {
        compose.setContent {
            JanazaTheme(darkTheme = false) {
                Column {
                    PhoneNumberText(FICTITIOUS_PHONE_NUMBER, Modifier.testTag("isolated"))
                    Text(FICTITIOUS_PHONE_NUMBER, Modifier.testTag("bare"))
                    Text(PseudoLocales.ArXbFallback.transform("Appeler maintenant"), Modifier.testTag("label"))
                }
            }
        }

        assertEquals(ResolvedTextDirection.Ltr, paragraphDirection("isolated"))
        // Without its own direction, a number in an RTL layout takes the RTL paragraph direction:
        // "+32 2 000 00 00" would read "00 00 000 2 +32".
        assertEquals(ResolvedTextDirection.Rtl, paragraphDirection("bare"))
        assertEquals(ResolvedTextDirection.Rtl, paragraphDirection("label"))
    }

    private fun composeResourceText(): String {
        var text = ""
        compose.setContent { text = stringResource(Res.string.entry_title) }
        compose.waitForIdle()
        return text
    }

    private fun paragraphDirection(tag: String): ResolvedTextDirection {
        val layouts = mutableListOf<TextLayoutResult>()
        val node = compose.onNodeWithTag(tag).fetchSemanticsNode()
        node.config
            .getOrNull(SemanticsActions.GetTextLayoutResult)
            ?.action
            ?.invoke(layouts)
        return layouts.single().getParagraphDirection(0)
    }
}
