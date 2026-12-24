package be.janaza.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import be.janaza.app.R

/** Atkinson Hyperlegible Next : dessinée pour rester lisible avec une vue faible ou fatiguée. */
@OptIn(ExperimentalTextApi::class)
private fun atkinson(weight: FontWeight) =
    Font(
        resId = R.font.atkinson_hyperlegible_next,
        weight = weight,
        variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)),
    )

private val Atkinson =
    FontFamily(
        atkinson(FontWeight.Normal),
        atkinson(FontWeight.SemiBold),
        atkinson(FontWeight.Bold),
    )

private fun style(
    size: Int,
    line: Int,
    weight: FontWeight,
) = TextStyle(fontFamily = Atkinson, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight)

/** Rien sous 16 sp. */
val JanazaTypography =
    Typography(
        displaySmall = style(32, 38, FontWeight.Bold),
        headlineLarge = style(30, 36, FontWeight.Bold),
        headlineMedium = style(28, 34, FontWeight.Bold),
        headlineSmall = style(24, 30, FontWeight.Bold),
        titleLarge = style(22, 28, FontWeight.Bold),
        titleMedium = style(19, 25, FontWeight.SemiBold),
        titleSmall = style(17, 23, FontWeight.SemiBold),
        bodyLarge = style(19, 28, FontWeight.Normal),
        bodyMedium = style(17, 25, FontWeight.Normal),
        bodySmall = style(16, 23, FontWeight.Normal),
        labelLarge = style(19, 24, FontWeight.Bold),
        labelMedium = style(17, 22, FontWeight.SemiBold),
        labelSmall = style(16, 20, FontWeight.SemiBold),
    )

private val JanazaShapes =
    Shapes(
        small = RoundedCornerShape(12.dp),
        medium = RoundedCornerShape(18.dp),
        large = RoundedCornerShape(24.dp),
        extraLarge = RoundedCornerShape(28.dp),
    )

val LocalHeroColors = staticCompositionLocalOf { LightHero }

@Composable
fun JanazaTheme(
    dark: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalHeroColors provides if (dark) DarkHero else LightHero) {
        MaterialTheme(
            colorScheme = if (dark) DarkColors else LightColors,
            typography = JanazaTypography,
            shapes = JanazaShapes,
            content = content,
        )
    }
}
