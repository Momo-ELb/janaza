package be.janaza.app.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/** Bleu de nuit et couleur d'aube. Chaque paire texte/fond atteint 7:1 (voir ThemeContrastTest). */
val LightColors =
    lightColorScheme(
        primary = Color(0xFF1E3A66),
        onPrimary = Color.White,
        primaryContainer = Color(0xFFDCE6F7),
        onPrimaryContainer = Color(0xFF12284A),
        secondary = Color(0xFF3E4A5E),
        onSecondary = Color.White,
        secondaryContainer = Color(0xFFDCE6F7),
        onSecondaryContainer = Color(0xFF12284A),
        tertiary = Color(0xFFFFD2B3),
        onTertiary = Color(0xFF3B1704),
        tertiaryContainer = Color(0xFFFFE7D6),
        onTertiaryContainer = Color(0xFF5A2408),
        background = Color(0xFFF4F6FA),
        onBackground = Color(0xFF111827),
        surface = Color.White,
        onSurface = Color(0xFF111827),
        surfaceVariant = Color(0xFFE8ECF4),
        onSurfaceVariant = Color(0xFF3E4A5E),
        surfaceContainerLowest = Color.White,
        surfaceContainerLow = Color.White,
        surfaceContainer = Color.White,
        surfaceContainerHigh = Color.White,
        surfaceContainerHighest = Color(0xFFE8ECF4),
        inverseSurface = Color(0xFF1E2737),
        inverseOnSurface = Color(0xFFF4F6FA),
        outline = Color(0xFF77839A),
        outlineVariant = Color(0xFFD5DCE8),
        error = Color(0xFF8C1D18),
        onError = Color.White,
    )

val DarkColors =
    darkColorScheme(
        primary = Color(0xFFA9C6FA),
        onPrimary = Color(0xFF0B2244),
        primaryContainer = Color(0xFF22375C),
        onPrimaryContainer = Color(0xFFD9E5FD),
        secondary = Color(0xFFC4CDDE),
        onSecondary = Color(0xFF161D2B),
        secondaryContainer = Color(0xFF22375C),
        onSecondaryContainer = Color(0xFFD9E5FD),
        tertiary = Color(0xFFFFD2B3),
        onTertiary = Color(0xFF3B1704),
        tertiaryContainer = Color(0xFF4A2A17),
        onTertiaryContainer = Color(0xFFFFDCC6),
        background = Color(0xFF0C111B),
        onBackground = Color(0xFFE8ECF5),
        surface = Color(0xFF161D2B),
        onSurface = Color(0xFFE8ECF5),
        surfaceVariant = Color(0xFF232C3D),
        onSurfaceVariant = Color(0xFFC4CDDE),
        surfaceContainerLowest = Color(0xFF0C111B),
        surfaceContainerLow = Color(0xFF161D2B),
        surfaceContainer = Color(0xFF161D2B),
        surfaceContainerHigh = Color(0xFF1C2536),
        surfaceContainerHighest = Color(0xFF232C3D),
        inverseSurface = Color(0xFFE8ECF5),
        inverseOnSurface = Color(0xFF161D2B),
        outline = Color(0xFF8E9BB3),
        outlineVariant = Color(0xFF2A3447),
        error = Color(0xFFFFB4AB),
        onError = Color(0xFF410E0B),
    )

/** La grande carte de l'étape en cours, qui reste bleue la nuit. */
@Immutable
data class HeroColors(
    val container: Color,
    val content: Color,
    val muted: Color,
    val accent: Color,
    val onAccent: Color,
)

val LightHero =
    HeroColors(
        container = Color(0xFF1E3A66),
        content = Color.White,
        muted = Color(0xFFDCE6F7),
        accent = Color(0xFFFFD2B3),
        onAccent = Color(0xFF3B1704),
    )

val DarkHero = LightHero.copy(container = Color(0xFF22375C))
