package be.janaza.app.spec

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import be.janaza.app.MainActivity
import be.janaza.app.R
import be.janaza.app.testing.AppRobot
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Ce que TalkBack lit et ce que le doigt peut toucher, écran par écran. */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
class AccessibilitySpec {
    @get:Rule(order = 0)
    val hilt = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private val robot by lazy { AppRobot(compose, compose.activity) }

    @Test
    fun `every control has a spoken label and is at least 48 dp`() {
        robot.sees(R.string.start_place_title)
        checkScreen("question")
        robot.answer(R.string.place_home, R.string.region_brussels, R.string.burial_belgium)
        checkScreen("guide")
        robot.openStep("Déclarer le décès")
        checkScreen("étape")
        robot.tapIcon(R.string.back)
        robot.tap(R.string.nav_documents)
        checkScreen("documents")
        robot.tap(R.string.nav_contacts)
        checkScreen("contacts")
        robot.scrollContactsTo("Cimetière multiconfessionnel")
        robot.tap("Cimetière multiconfessionnel")
        checkScreen("contact")
        robot.tapIcon(R.string.back)
        robot.tap(R.string.nav_guide)
        robot.tapIcon(R.string.settings)
        checkScreen("réglages")
    }

    private fun checkScreen(name: String) {
        compose.waitForIdle()
        val controls = compose.onAllNodes(CLICKABLE).fetchSemanticsNodes()
        assertTrue("$name : aucun élément à toucher", controls.isNotEmpty())
        controls.forEach { node ->
            assertTrue("$name : élément sans texte lu, ${node.config}", node.spokenText().isNotBlank())
            val minimum = with(compose.density) { 48.dp.toPx() } - 1
            val touch = node.touchBoundsInRoot
            val visible = node.boundsInRoot
            // Un élément coupé par le bord de l'écran défile : on ne mesure que ceux affichés en entier.
            if (visible.height >= node.size.height && visible.width >= node.size.width) {
                assertTrue("$name : « ${node.spokenText()} » trop petit, $touch", touch.height >= minimum && touch.width >= minimum)
            }
        }
        val headings = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).fetchSemanticsNodes()
        assertTrue("$name : aucun titre pour naviguer", headings.isNotEmpty())
    }

    private fun SemanticsNode.spokenText(): String =
        config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString(" ") +
            config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString(" ") { it.text } +
            config
                .getOrNull(SemanticsProperties.EditableText)
                ?.text
                .orEmpty()

    private companion object {
        val CLICKABLE = SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)
    }
}
