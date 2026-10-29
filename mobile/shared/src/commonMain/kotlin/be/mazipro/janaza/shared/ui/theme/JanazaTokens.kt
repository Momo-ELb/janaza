package be.mazipro.janaza.shared.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * Design tokens of Janaza BE, in one place (N2).
 *
 * - Colours: every text colour of the 72-hour journey reaches WCAG AAA (7:1) on the background it is used on, in light
 *   and dark themes (JanazaColorsContrastTest). No dynamic colour: the wallpaper must not lower the contrast.
 * - Type: large by default (body 20 sp) and always in sp, so the system font scale applies up to 200 %.
 * - Dimensions: touch targets of 48 dp at least, call buttons of 56 dp at least.
 */

/** Colour schemes. Text pairs: on* colour on its container, see [JourneyTextPairs]. */
object JanazaColors {
    val Light: ColorScheme =
        lightColorScheme(
            primary = Color(0xFF0B4D3B),
            onPrimary = Color(0xFFFFFFFF),
            primaryContainer = Color(0xFFD3EBDF),
            onPrimaryContainer = Color(0xFF00281D),
            secondary = Color(0xFF4A4536),
            onSecondary = Color(0xFFFFFFFF),
            secondaryContainer = Color(0xFFEAE3D3),
            onSecondaryContainer = Color(0xFF2B261B),
            background = Color(0xFFFAF8F5),
            onBackground = Color(0xFF1B1C1A),
            surface = Color(0xFFFFFFFF),
            onSurface = Color(0xFF1B1C1A),
            surfaceVariant = Color(0xFFF1EEE8),
            onSurfaceVariant = Color(0xFF3E423F),
            surfaceContainer = Color(0xFFF1EEE8),
            surfaceContainerHigh = Color(0xFFECE9E3),
            outline = Color(0xFF5C625E),
            outlineVariant = Color(0xFF8A8F8B),
            error = Color(0xFF8C1D18),
            onError = Color(0xFFFFFFFF),
        )

    val Dark: ColorScheme =
        darkColorScheme(
            primary = Color(0xFF92D6BE),
            onPrimary = Color(0xFF00241A),
            primaryContainer = Color(0xFF0E4A39),
            onPrimaryContainer = Color(0xFFC8F0DF),
            secondary = Color(0xFFD6CDB8),
            onSecondary = Color(0xFF2B261B),
            secondaryContainer = Color(0xFF3A3529),
            onSecondaryContainer = Color(0xFFEDE4D0),
            background = Color(0xFF111413),
            onBackground = Color(0xFFE3E6E3),
            surface = Color(0xFF1A1E1C),
            onSurface = Color(0xFFE3E6E3),
            surfaceVariant = Color(0xFF252A27),
            onSurfaceVariant = Color(0xFFC9CEC9),
            surfaceContainer = Color(0xFF252A27),
            surfaceContainerHigh = Color(0xFF2C312E),
            outline = Color(0xFF8E948F),
            outlineVariant = Color(0xFF5C625E),
            error = Color(0xFFFFB4AB),
            onError = Color(0xFF561E19),
        )
}

/** A text colour and the background it is drawn on in the 72-hour journey. */
data class TextPair(
    val name: String,
    val foreground: Color,
    val background: Color,
)

/** Every text/background pair the journey screens use; each must reach 7:1 (WCAG AAA). */
fun ColorScheme.journeyTextPairs(): List<TextPair> =
    listOf(
        TextPair("onBackground/background", onBackground, background),
        TextPair("onSurface/surface", onSurface, surface),
        TextPair("onSurfaceVariant/surface", onSurfaceVariant, surface),
        TextPair("onSurfaceVariant/surfaceVariant", onSurfaceVariant, surfaceVariant),
        TextPair("onSurface/surfaceContainer", onSurface, surfaceContainer),
        TextPair("onPrimary/primary", onPrimary, primary),
        TextPair("onPrimaryContainer/primaryContainer", onPrimaryContainer, primaryContainer),
        TextPair("onSecondaryContainer/secondaryContainer", onSecondaryContainer, secondaryContainer),
        TextPair("onError/error", onError, error),
    )

/** Non-text pairs (borders, radio buttons, icons): WCAG asks 3:1 for user-interface components. */
fun ColorScheme.journeyComponentPairs(): List<TextPair> =
    listOf(
        TextPair("outline/surface", outline, surface),
        TextPair("outline/background", outline, background),
        TextPair("primary/surface", primary, surface),
        TextPair("primary/primaryContainer", primary, primaryContainer),
    )

/**
 * Type scale, large by default (N2): body text at 20 sp, nothing under 16 sp. Line height about 1.4 times the size for
 * reading in a hurry. The system font scale multiplies these sizes (non-linearly from Android 14).
 */
val JanazaTypography: Typography =
    Typography(
        headlineMedium = TextStyle(fontSize = 30.sp, lineHeight = 38.sp, fontWeight = FontWeight.SemiBold),
        headlineSmall = TextStyle(fontSize = 26.sp, lineHeight = 34.sp, fontWeight = FontWeight.SemiBold),
        titleLarge = TextStyle(fontSize = 24.sp, lineHeight = 32.sp, fontWeight = FontWeight.SemiBold),
        titleMedium = TextStyle(fontSize = 22.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold),
        titleSmall = TextStyle(fontSize = 18.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold),
        bodyLarge = TextStyle(fontSize = 20.sp, lineHeight = 28.sp, fontWeight = FontWeight.Normal),
        bodyMedium = TextStyle(fontSize = 18.sp, lineHeight = 26.sp, fontWeight = FontWeight.Normal),
        bodySmall = TextStyle(fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Normal),
        labelLarge = TextStyle(fontSize = 20.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
        labelMedium = TextStyle(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold),
        labelSmall = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
    )

/** Smallest font size allowed anywhere in the app, before the system font scale. */
val MinFontSize = 16.sp

/** Spacing scale (4 dp base) and component sizes. */
object JanazaDimens {
    val SpaceXs = 4.dp
    val SpaceS = 8.dp
    val SpaceM = 16.dp
    val SpaceL = 24.dp
    val SpaceXl = 32.dp

    /** Side margin of every screen: content stays in reach of the thumb on a 360 dp phone. */
    val ScreenGutter = 16.dp

    /** Material minimum for anything tappable. */
    val MinTouchTarget = 48.dp

    /** N2: "Appeler maintenant" and every call button. */
    val CallButtonMinHeight = 56.dp

    /** Answer rows of the entry screen: large, easy to hit with one hand. */
    val OptionMinHeight = 64.dp

    val CornerRadius = 16.dp
    val BorderWidth = 1.dp
    val SelectedBorderWidth = 3.dp
    val IconSize = 28.dp
}
