package app.paceon.core.designsystem

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Monochrome brand palette. Every surface role is set explicitly: Material's defaults are tinted.
// Error stays red because colour is the only safe signal for destructive/failed states.
private val Charcoal = Color(0xFF2E2F33) // logo mark
private val Paper = Color(0xFFE6E3D8) // logo background

private val LightColors = lightColorScheme(
    primary = Charcoal,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE3E3E5),
    onPrimaryContainer = Color(0xFF1A1A1C),
    inversePrimary = Paper,
    secondary = Color(0xFF5D5E62),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE3E3E5),
    onSecondaryContainer = Color(0xFF1A1A1C),
    tertiary = Color(0xFF5D5E62),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFE3E3E5),
    onTertiaryContainer = Color(0xFF1A1A1C),
    background = Color(0xFFFBFBFB),
    onBackground = Color(0xFF1A1A1C),
    surface = Color(0xFFFBFBFB),
    onSurface = Color(0xFF1A1A1C),
    surfaceVariant = Color(0xFFE5E5E7),
    onSurfaceVariant = Color(0xFF46474B),
    surfaceTint = Charcoal,
    inverseSurface = Color(0xFF2F3033),
    inverseOnSurface = Color(0xFFF1F1F3),
    outline = Color(0xFF77787C),
    outlineVariant = Color(0xFFC7C7CA),
    surfaceBright = Color(0xFFFBFBFB),
    surfaceDim = Color(0xFFDBDBDD),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF5F5F6),
    surfaceContainer = Color(0xFFEFEFF0),
    surfaceContainerHigh = Color(0xFFE9E9EB),
    surfaceContainerHighest = Color(0xFFE3E3E5),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFEDEDEF),
    onPrimary = Color(0xFF1A1A1C),
    primaryContainer = Color(0xFF46474B),
    onPrimaryContainer = Color(0xFFEDEDEF),
    inversePrimary = Charcoal,
    secondary = Color(0xFFC7C7CA),
    onSecondary = Color(0xFF2F3033),
    secondaryContainer = Color(0xFF46474B),
    onSecondaryContainer = Color(0xFFEDEDEF),
    tertiary = Color(0xFFC7C7CA),
    onTertiary = Color(0xFF2F3033),
    tertiaryContainer = Color(0xFF46474B),
    onTertiaryContainer = Color(0xFFEDEDEF),
    background = Color(0xFF121214),
    onBackground = Color(0xFFE3E3E5),
    surface = Color(0xFF121214),
    onSurface = Color(0xFFE3E3E5),
    surfaceVariant = Color(0xFF46474B),
    onSurfaceVariant = Color(0xFFC7C7CA),
    surfaceTint = Color(0xFFEDEDEF),
    inverseSurface = Color(0xFFE3E3E5),
    inverseOnSurface = Color(0xFF2F3033),
    outline = Color(0xFF919195),
    outlineVariant = Color(0xFF46474B),
    surfaceBright = Color(0xFF38393C),
    surfaceDim = Color(0xFF121214),
    surfaceContainerLowest = Color(0xFF0D0D0F),
    surfaceContainerLow = Color(0xFF1A1A1C),
    surfaceContainer = Color(0xFF1E1E20),
    surfaceContainerHigh = Color(0xFF29292B),
    surfaceContainerHighest = Color(0xFF333436),
)

/** Follows the system light/dark setting. No dynamic colour: the monochrome identity is the brand. */
@Composable
fun PaceonTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content,
    )
}
