package be.janaza.app.testing

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import be.janaza.app.R
import be.janaza.app.ui.contacts.CONTACTS_LIST
import be.janaza.app.ui.guide.GUIDE_LIST

/**
 * Se sert de l'app comme une personne : par les textes affichés. Les scénarios de `spec` (JVM) et de `e2e`
 * (émulateur) partagent ces gestes.
 */
class AppRobot(
    private val rule: ComposeTestRule,
    private val context: Context,
) {
    fun string(
        @StringRes id: Int,
        vararg args: Any,
    ): String = context.getString(id, *args)

    fun sees(text: String) {
        waitFor(hasText(text, substring = true))
        rule.onAllNodes(hasText(text, substring = true))[0].assertExists()
    }

    fun sees(
        @StringRes id: Int,
        vararg args: Any,
    ) = sees(string(id, *args))

    fun doesNotSee(text: String) {
        rule.waitForIdle()
        rule.onNode(hasText(text, substring = true)).assertDoesNotExist()
    }

    fun tap(text: String) {
        val target = hasText(text, substring = true) and hasClickAction()
        waitFor(target)
        rule.onAllNodes(target)[0].performClick()
        rule.waitForIdle()
    }

    fun tap(
        @StringRes id: Int,
    ) = tap(string(id))

    /** Quand un autre bouton contient le même texte. */
    fun tapExactly(
        @StringRes id: Int,
    ) {
        val target = hasText(string(id)) and hasClickAction()
        waitFor(target)
        rule.onNode(target).performClick()
        rule.waitForIdle()
    }

    fun isTicked(text: String) =
        waitFor(
            hasText(text, substring = true) and
                SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On),
        )

    /** Pour un écran plus long que le téléphone. */
    fun scrollAndTap(text: String) {
        val target = hasText(text, substring = true) and hasClickAction()
        waitFor(target)
        rule.onAllNodes(target)[0].performScrollTo().performClick()
        rule.waitForIdle()
    }

    fun tapIcon(
        @StringRes description: Int,
    ) {
        val target = hasContentDescription(string(description), substring = true)
        waitFor(target)
        rule.onAllNodes(target)[0].performClick()
        rule.waitForIdle()
    }

    fun openStep(title: String) {
        val row = hasText(title, substring = true) and SemanticsMatcher.keyIsDefined(SemanticsProperties.StateDescription)
        waitFor(hasTestTag(GUIDE_LIST))
        rule.onNodeWithTag(GUIDE_LIST).performScrollToNode(row)
        rule.onNode(row).performClick()
        rule.waitForIdle()
    }

    fun scrollGuideTo(text: String) = scrollTo(GUIDE_LIST, text)

    fun scrollContactsTo(text: String) = scrollTo(CONTACTS_LIST, text)

    fun type(
        @StringRes label: Int,
        value: String,
    ) {
        val field = hasText(string(label)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText)
        waitFor(field)
        rule.onNode(field).performTextInput(value)
        rule.waitForIdle()
    }

    /** Répond aux trois questions de départ avec les textes des réponses. */
    fun answer(
        @StringRes place: Int,
        @StringRes region: Int,
        @StringRes burial: Int,
    ) {
        sees(R.string.start_place_title)
        tap(place)
        sees(R.string.start_region_title)
        tap(region)
        sees(R.string.start_burial_title)
        scrollAndTap(string(burial))
        waitFor(hasTestTag(GUIDE_LIST))
    }

    private fun scrollTo(
        list: String,
        text: String,
    ) {
        waitFor(hasTestTag(list))
        rule.onNodeWithTag(list).performScrollToNode(hasText(text, substring = true))
        rule.onAllNodes(hasText(text, substring = true))[0].assertIsDisplayed()
    }

    private fun waitFor(matcher: SemanticsMatcher) {
        rule.waitUntil(TIMEOUT_MILLIS) { rule.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
    }

    private companion object {
        const val TIMEOUT_MILLIS = 10_000L
    }
}
