package be.mazipro.janaza.testing

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onRoot
import be.mazipro.janaza.shared.ui.i18n.LocalTextTransform
import be.mazipro.janaza.shared.ui.i18n.TextTransform
import be.mazipro.janaza.shared.ui.theme.JanazaTheme
import com.github.takahirom.roborazzi.captureRoboImage

/** Small phone, 360 x 800 dp: the narrowest common width, the hardest case for large type. xhdpi keeps images small. */
const val PHONE = "w360dp-h800dp-xhdpi"

/** Robolectric qualifier added to [PHONE] for the RTL pseudo-locale (ADR 0008, point 7). */
const val AR_XB = "+ar-rXB"

/** Where the reference images live (committed), relative to the androidApp module. */
const val SCREENSHOT_DIR = "screenshots"

/** Sets [content] in the app theme; with [pseudoRtl], every UI text goes through the ar-XB fallback. */
fun ComposeContentTestRule.setJourneyContent(
    dark: Boolean,
    pseudoRtl: Boolean,
    content: @Composable () -> Unit,
) {
    setContent {
        val transform = if (pseudoRtl) PseudoLocales.ArXbFallback else TextTransform { it }
        CompositionLocalProvider(LocalTextTransform provides transform) {
            JanazaTheme(darkTheme = dark, content = content)
        }
    }
}

/** Compares the screen with SCREENSHOT_DIR/[name].png (records it with ./gradlew recordRoborazziDebug). */
fun ComposeContentTestRule.captureScreen(name: String) {
    onRoot().captureRoboImage("$SCREENSHOT_DIR/$name.png")
}
