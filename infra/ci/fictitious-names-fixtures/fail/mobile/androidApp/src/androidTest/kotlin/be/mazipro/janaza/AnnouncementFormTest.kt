// Fixture of infra/ci/check-fictitious-names.sh --self-test: the checker must report every line that holds the
// unmarked test name, and no other line. Never compiled.
package be.mazipro.janaza

class AnnouncementFormTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun c2PublishesTheNameGiven() {
        composeTestRule.onNodeWithTag("deceased-name").performTextInput("Sans Marqueur")
        composeTestRule.onNodeWithText("Nom du défunt").performTextInput("Sans Marqueur")
        composeTestRule.onNodeWithContentDescription("Naam van de overledene").performTextReplacement("Sans Marqueur")
        composeTestRule.onNodeWithTag("deceased-display").assertExists().assertTextEquals("Sans Marqueur")
    }
}
