package be.mazipro.janaza.shared.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Composable

private val JanazaShapes =
    Shapes(
        small = RoundedCornerShape(JanazaDimens.SpaceS),
        medium = RoundedCornerShape(JanazaDimens.CornerRadius),
        large = RoundedCornerShape(JanazaDimens.CornerRadius),
    )

/** Theme of the app: light or dark from the system, fixed AAA palette (no dynamic colour), large type scale. */
@Composable
fun JanazaTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) JanazaColors.Dark else JanazaColors.Light,
        typography = JanazaTypography,
        shapes = JanazaShapes,
        content = content,
    )
}
