package be.mazipro.janaza.shared.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** WCAG 2.2 contrast ratio, (L1 + 0.05) / (L2 + 0.05), with L the relative luminance. */
private fun contrast(
    a: Color,
    b: Color,
): Double {
    val la = a.luminance().toDouble()
    val lb = b.luminance().toDouble()
    return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
}

private const val AAA_TEXT = 7.0
private const val UI_COMPONENT = 3.0

class JanazaColorsContrastTest {
    @Test
    fun `contrast formula matches WCAG on black and white`() {
        assertEquals(21.0, contrast(Color.Black, Color.White), absoluteTolerance = 0.01)
        assertEquals(1.0, contrast(Color.White, Color.White), absoluteTolerance = 0.01)
    }

    @Test
    fun `N2 every text pair of the light theme reaches AAA`() {
        assertPairs(JanazaColors.Light.journeyTextPairs(), AAA_TEXT)
    }

    @Test
    fun `N2 every text pair of the dark theme reaches AAA`() {
        assertPairs(JanazaColors.Dark.journeyTextPairs(), AAA_TEXT)
    }

    @Test
    fun `N2 borders and controls stand out from their background in both themes`() {
        assertPairs(JanazaColors.Light.journeyComponentPairs(), UI_COMPONENT)
        assertPairs(JanazaColors.Dark.journeyComponentPairs(), UI_COMPONENT)
    }

    @Test
    fun `N2 no style of the type scale is smaller than the minimum size`() {
        val typography = JanazaTypography
        val styles =
            listOf(
                typography.headlineMedium,
                typography.headlineSmall,
                typography.titleLarge,
                typography.titleMedium,
                typography.titleSmall,
                typography.bodyLarge,
                typography.bodyMedium,
                typography.bodySmall,
                typography.labelLarge,
                typography.labelMedium,
                typography.labelSmall,
            )
        styles.forEach { style ->
            assertTrue(style.fontSize.value >= MinFontSize.value, "font size ${style.fontSize} under $MinFontSize")
        }
    }

    @Test
    fun `N2 call buttons are at least 56 dp tall`() {
        assertTrue(JanazaDimens.CallButtonMinHeight.value >= 56f)
        assertTrue(JanazaDimens.OptionMinHeight.value >= JanazaDimens.MinTouchTarget.value)
    }

    private fun assertPairs(
        pairs: List<TextPair>,
        minimum: Double,
    ) {
        val failures =
            pairs
                .map { it.name to contrast(it.foreground, it.background) }
                .filter { (_, ratio) -> ratio < minimum }
        assertTrue(failures.isEmpty(), "under $minimum:1: $failures")
    }
}
