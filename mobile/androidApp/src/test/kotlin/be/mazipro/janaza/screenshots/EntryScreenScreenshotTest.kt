package be.mazipro.janaza.screenshots

import be.mazipro.janaza.shared.domain.journey.Destination
import be.mazipro.janaza.shared.domain.journey.PlaceOfDeath
import be.mazipro.janaza.shared.domain.journey.Region
import be.mazipro.janaza.shared.ui.entry.EntryScreen
import be.mazipro.janaza.shared.ui.entry.EntryState
import be.mazipro.janaza.testing.AR_XB
import be.mazipro.janaza.testing.PHONE
import be.mazipro.janaza.testing.captureScreen
import be.mazipro.janaza.testing.createRobolectricComposeRule
import be.mazipro.janaza.testing.setJourneyContent
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A1 entry screen in FR (LTR) and ar-XB (RTL), at 100 % and 200 % font scale, light and dark (N2, N3, ADR 0008). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class EntryScreenScreenshotTest {
    @get:Rule
    val compose = createRobolectricComposeRule()

    /** Both questions answered: selected and unselected rows, and the enabled button with its arrow. */
    private val answered = EntryState(Region.BRUSSELS, PlaceOfDeath.HOSPITAL, Destination.REPATRIATION_MOROCCO)

    private fun capture(
        name: String,
        dark: Boolean,
        rtl: Boolean = false,
    ) {
        compose.setJourneyContent(dark = dark, pseudoRtl = rtl) {
            EntryScreen(state = answered, onIntent = {}, onContinue = {})
        }
        compose.captureScreen("A1-entry_$name")
    }

    @Test
    fun `A1 entry in French, light`() = capture("fr_light", dark = false)

    @Test
    fun `A1 entry in French, dark`() = capture("fr_dark", dark = true)

    @Test
    @Config(qualifiers = AR_XB)
    fun `N3 entry in ar-XB right to left, light`() = capture("ar-XB_rtl_light", dark = false, rtl = true)

    @Test
    @Config(qualifiers = AR_XB)
    fun `N3 entry in ar-XB right to left, dark`() = capture("ar-XB_rtl_dark", dark = true, rtl = true)

    @Test
    @Config(fontScale = 2f)
    fun `N2 entry in French at 200 percent, light`() = capture("fr_font200_light", dark = false)

    @Test
    @Config(fontScale = 2f)
    fun `N2 entry in French at 200 percent, dark`() = capture("fr_font200_dark", dark = true)

    @Test
    @Config(qualifiers = AR_XB, fontScale = 2f)
    fun `N2 N3 entry in ar-XB at 200 percent, light`() = capture("ar-XB_rtl_font200_light", dark = false, rtl = true)

    @Test
    @Config(qualifiers = AR_XB, fontScale = 2f)
    fun `N2 N3 entry in ar-XB at 200 percent, dark`() = capture("ar-XB_rtl_font200_dark", dark = true, rtl = true)
}
