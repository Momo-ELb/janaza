package be.mazipro.janaza

import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import be.mazipro.janaza.shared.ui.step.FICTITIOUS_PHONE_NUMBER
import be.mazipro.janaza.shared.ui.step.StepCard
import be.mazipro.janaza.shared.ui.step.StepScreen
import be.mazipro.janaza.shared.ui.step.StepTags
import be.mazipro.janaza.shared.ui.step.fictitiousStep
import be.mazipro.janaza.shared.ui.theme.JanazaTheme
import be.mazipro.janaza.testing.PHONE
import be.mazipro.janaza.testing.createRobolectricComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PHONE)
class StepCardTest {
    @get:Rule
    val compose = createRobolectricComposeRule()

    private var dialled: String? = null

    private fun setCard() {
        compose.setContent {
            JanazaTheme(darkTheme = false) { StepCard(step = fictitiousStep(), onCall = { dialled = it }) }
        }
    }

    @Test
    fun `N2 A5 the call button is at least 56 dp tall`() {
        setCard()

        compose.onNodeWithTag(StepTags.CALL_BUTTON).assertHeightIsAtLeast(56.dp)
    }

    @Test
    @Config(fontScale = 2f)
    fun `N2 at 200 percent the call button keeps 56 dp and shows the number`() {
        compose.setContent {
            JanazaTheme(darkTheme = false) { StepScreen(step = fictitiousStep(), onBack = {}, onCall = {}) }
        }

        compose.onNodeWithTag(StepTags.CALL_BUTTON).performScrollTo().assertHeightIsAtLeast(56.dp)
        compose.onNodeWithTag(StepTags.PHONE_NUMBER, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `A5 the call button dials the number of the step`() {
        setCard()

        compose.onNodeWithTag(StepTags.CALL_BUTTON).performClick()

        assertEquals(FICTITIOUS_PHONE_NUMBER, dialled)
    }

    @Test
    fun `N2 TalkBack names who is called and the number, isolated left to right`() {
        setCard()

        compose
            .onNodeWithTag(StepTags.CALL_BUTTON)
            .assertContentDescriptionEquals("Appeler maintenant : Service fictif, ⁦$FICTITIOUS_PHONE_NUMBER⁩")
    }

    @Test
    fun `N2 the back arrow has a TalkBack label`() {
        compose.setContent {
            JanazaTheme(darkTheme = false) { StepScreen(step = fictitiousStep(), onBack = {}, onCall = {}) }
        }

        compose.onNodeWithContentDescription("Retour").assertHasClickAction()
    }
}
