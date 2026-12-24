package be.janaza.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min

/** Lisible de nuit, avec des yeux fatigués : 7:1 pour tout texte (WCAG AAA), 3:1 pour les traits et les icônes. */
class ThemeContrastTest {
    @Test
    fun `light theme`() = check(LightColors, LightHero)

    @Test
    fun `dark theme`() = check(DarkColors, DarkHero)

    private fun check(
        colors: ColorScheme,
        hero: HeroColors,
    ) {
        with(colors) {
            text("texte sur le fond", onBackground, background)
            text("texte sur une carte", onSurface, surface)
            text("texte secondaire sur le fond", onSurfaceVariant, background)
            text("texte secondaire sur une carte", onSurfaceVariant, surface)
            text("bouton principal", onPrimary, primary)
            text("bouton doux", onPrimaryContainer, primaryContainer)
            text("texte de la réponse choisie", onSurfaceVariant, primaryContainer)
            text("lien sur le fond", primary, background)
            text("lien sur une carte", primary, surface)
            text("avertissement", onTertiaryContainer, tertiaryContainer)
            text("bouton d'effacement", error, background)
            text("message en bas d'écran", inverseOnSurface, inverseSurface)
            line("contour sur le fond", outline, background)
            line("contour sur une carte", outline, surface)
        }
        with(hero) {
            text("carte de l'étape", content, container)
            text("carte de l'étape, texte doux", muted, container)
            text("carte de l'étape, repère", accent, container)
            text("carte de l'étape, bouton", onAccent, accent)
        }
    }

    private fun text(
        name: String,
        content: Color,
        background: Color,
    ) = atLeast(7f, name, content, background)

    private fun line(
        name: String,
        content: Color,
        background: Color,
    ) = atLeast(3f, name, content, background)

    private fun atLeast(
        minimum: Float,
        name: String,
        content: Color,
        background: Color,
    ) {
        val first = content.luminance() + 0.05f
        val second = background.luminance() + 0.05f
        val ratio = max(first, second) / min(first, second)
        assertTrue("$name : %.2f, minimum $minimum".format(ratio), ratio >= minimum)
    }
}
