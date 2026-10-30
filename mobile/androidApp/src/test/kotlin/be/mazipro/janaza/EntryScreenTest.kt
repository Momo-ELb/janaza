package be.mazipro.janaza

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import be.mazipro.janaza.shared.domain.journey.Destination
import be.mazipro.janaza.shared.domain.journey.JourneyAnswers
import be.mazipro.janaza.shared.domain.journey.PlaceOfDeath
import be.mazipro.janaza.shared.domain.journey.Region
import be.mazipro.janaza.shared.ui.entry.ENTRY_CONTINUE_TAG
import be.mazipro.janaza.shared.ui.entry.EntryScreen
import be.mazipro.janaza.shared.ui.entry.EntryState
import be.mazipro.janaza.shared.ui.entry.EntryViewModel
import be.mazipro.janaza.shared.ui.theme.JanazaDimens
import be.mazipro.janaza.shared.ui.theme.JanazaTheme
import be.mazipro.janaza.testing.AR_XB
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
class EntryScreenTest {
    @get:Rule
    val compose = createRobolectricComposeRule()

    private fun setScreen(state: EntryState = EntryState()) {
        compose.setContent { JanazaTheme(darkTheme = false) { EntryScreen(state, onIntent = {}, onContinue = {}) } }
    }

    @Test
    fun `A1 the steps open once both questions are answered, with the answers`() {
        val viewModel = EntryViewModel()
        var answers: JourneyAnswers? = null
        compose.setContent {
            val state by viewModel.state.collectAsState()
            JanazaTheme(darkTheme = false) {
                EntryScreen(state = state, onIntent = viewModel::onIntent, onContinue = { answers = it })
            }
        }

        compose.onNodeWithTag(ENTRY_CONTINUE_TAG).assertIsNotEnabled()
        compose.onNodeWithText("Bruxelles").performScrollTo().performClick()
        compose.onNodeWithText("À l’hôpital").performScrollTo().performClick()
        compose.onNodeWithTag(ENTRY_CONTINUE_TAG).assertIsNotEnabled()
        compose.onNodeWithText("Rapatriement au Maroc").performScrollTo().performClick()
        compose.onNodeWithTag(ENTRY_CONTINUE_TAG).assertIsEnabled().performClick()

        assertEquals(JourneyAnswers(Region.BRUSSELS, PlaceOfDeath.HOSPITAL, Destination.REPATRIATION_MOROCCO), answers)
    }

    @Test
    fun `N2 answers are radio buttons, announced as selected or not`() {
        setScreen(EntryState(region = Region.WALLONIA))

        compose
            .onNodeWithText("Wallonie")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .assertIsSelected()
        compose.onNodeWithText("Bruxelles").assertIsNotSelected()
    }

    @Test
    fun `N2 answer rows and the continue button are large touch targets`() {
        setScreen()

        compose.onNodeWithText("Flandre").assertHeightIsAtLeast(JanazaDimens.OptionMinHeight)
        compose.onNodeWithTag(ENTRY_CONTINUE_TAG).assertHeightIsAtLeast(56.dp)
    }

    @Test
    fun `N3 in LTR the title starts on the left`() {
        setScreen()

        val title = compose.onNodeWithText("Les premières 72 heures").getBoundsInRoot()

        assertEquals(JanazaDimens.ScreenGutter, title.left)
    }

    @Test
    @Config(qualifiers = AR_XB)
    fun `N3 in RTL the title starts on the right`() {
        setScreen()

        val root = compose.onRoot().getBoundsInRoot()
        val title = compose.onNodeWithText("Les premières 72 heures").getBoundsInRoot()

        assertEquals(root.right - JanazaDimens.ScreenGutter, title.right)
    }
}
