// Fixture of infra/ci/check-fictitious-names.sh --self-test: every deceased name below is acceptable, and the other
// literals (labels, messages) are not deceased names. Never compiled.
package be.mazipro.janaza

class AnnouncementFormTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val deceasedName = "Fictif Mobile"

    @Test
    fun c2PublishesTheNameGiven() {
        composeTestRule.onNodeWithTag("deceased-name").performTextInput(deceasedName)
        composeTestRule.onNodeWithText("Nom du défunt").performTextInput("Fictif Saisi")
        composeTestRule.onNodeWithText("Genre du défunt").performClick()
        composeTestRule.onNodeWithTag("deceased-name-error").assertTextEquals("Le nom ne doit pas contenir de chiffres")
        composeTestRule.onNodeWithTag("deceased-display").assertTextEquals("un frère de la communauté")
    }
}
