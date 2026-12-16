package app.paceon.core.designsystem

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.paceon.core.model.AccentColor
import app.paceon.core.model.ThemeMode

/*
 * "Volt": a monochrome base with one bright accent. The accent fills primary actions, the week
 * hero and live stats (primaryContainer in both themes); lilac (tertiary) marks a second highlight.
 * Text on either is always Ink.
 * Error stays red: colour is the only safe signal for destructive or failed states.
 */
private val Ink = Color(0xFF0E0E10)
private val Snow = Color(0xFFF4F4F5)
private val Lilac = Color(0xFFC4B5FD)
private val Paper = Color(0xFFF6F5F0)

val AccentColor.color: Color
    get() = when (this) {
        AccentColor.VOLT -> Color(0xFFD4FF3A)
        AccentColor.LILAC -> Lilac
        AccentColor.MINT -> Color(0xFF7CF5C4)
        AccentColor.PEACH -> Color(0xFFFFB38A)
    }

/** Lilac highlights next to a lilac accent would blur together; then the second highlight is mint. */
private fun highlightFor(accent: AccentColor) = if (accent == AccentColor.LILAC) AccentColor.MINT.color else Lilac

private fun darkColors(accent: AccentColor): ColorScheme {
    val highlight = highlightFor(accent)
    return darkColorScheme(
        primary = accent.color,
        onPrimary = Ink,
        primaryContainer = accent.color,
        onPrimaryContainer = Ink,
        inversePrimary = Ink,
        // Selected chips, tabs and the nav indicator: a white pill.
        secondary = Snow,
        onSecondary = Ink,
        secondaryContainer = Snow,
        onSecondaryContainer = Ink,
        tertiary = highlight,
        onTertiary = Ink,
        tertiaryContainer = highlight,
        onTertiaryContainer = Ink,
        background = Ink,
        onBackground = Snow,
        surface = Ink,
        onSurface = Snow,
        surfaceVariant = Color(0xFF26262B),
        onSurfaceVariant = Color(0xFFA1A1AA),
        surfaceTint = Color.Transparent,
        inverseSurface = Snow,
        inverseOnSurface = Ink,
        error = Color(0xFFFF6B6B),
        onError = Ink,
        errorContainer = Color(0xFF4A1F1F),
        onErrorContainer = Color(0xFFFFDAD6),
        outline = Color(0xFF8A8A93),
        outlineVariant = Color(0xFF3A3A40),
        scrim = Color.Black,
        surfaceBright = Color(0xFF2E2E33),
        surfaceDim = Ink,
        surfaceContainerLowest = Color(0xFF09090B),
        surfaceContainerLow = Color(0xFF141416),
        surfaceContainer = Color(0xFF1C1C1F),
        surfaceContainerHigh = Color(0xFF26262B),
        surfaceContainerHighest = Color(0xFF2E2E33),
    )
}

private fun lightColors(accent: AccentColor): ColorScheme {
    val highlight = highlightFor(accent)
    // Accent colours are too pale for text on paper, and Material draws primary as text (text
    // buttons, links): in light mode primary is ink and the accent lives in primaryContainer.
    return lightColorScheme(
        primary = Color(0xFF111113),
        onPrimary = Color.White,
        primaryContainer = accent.color,
        onPrimaryContainer = Ink,
        inversePrimary = accent.color,
        secondary = Color(0xFF111113),
        onSecondary = Color.White,
        secondaryContainer = Color(0xFF111113),
        onSecondaryContainer = Color.White,
        tertiary = highlight,
        onTertiary = Ink,
        tertiaryContainer = highlight,
        onTertiaryContainer = Ink,
        background = Paper,
        onBackground = Color(0xFF111113),
        surface = Paper,
        onSurface = Color(0xFF111113),
        surfaceVariant = Color(0xFFEDEBE4),
        onSurfaceVariant = Color(0xFF5B5B63),
        surfaceTint = Color.Transparent,
        inverseSurface = Color(0xFF111113),
        inverseOnSurface = Snow,
        error = Color(0xFFC62828),
        onError = Color.White,
        errorContainer = Color(0xFFFFDAD6),
        onErrorContainer = Color(0xFF410002),
        outline = Color(0xFF77767D),
        outlineVariant = Color(0xFFD6D3CA),
        scrim = Color.Black,
        surfaceBright = Color.White,
        surfaceDim = Color(0xFFE4E2DA),
        surfaceContainerLowest = Color.White,
        surfaceContainerLow = Color(0xFFFBFAF7),
        surfaceContainer = Color.White,
        surfaceContainerHigh = Color(0xFFEDEBE4),
        surfaceContainerHighest = Color(0xFFE4E2DA),
    )
}

/** Space Grotesk (variable, bundled) for headlines and numbers; body text keeps the system sans. */
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
val DisplayFont = FontFamily(
    listOf(FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold).map { weight ->
        Font(R.font.space_grotesk, weight, variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)))
    },
)

private fun display(size: Int, line: Int, tracking: Double, weight: FontWeight = FontWeight.Bold) = TextStyle(
    fontFamily = DisplayFont,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = tracking.em,
)

private val PaceonTypography = Typography().let { base ->
    base.copy(
        displayLarge = display(64, 64, -0.05),
        displayMedium = display(52, 54, -0.045),
        displaySmall = display(40, 44, -0.04),
        headlineLarge = display(34, 38, -0.04),
        headlineMedium = display(28, 32, -0.035),
        headlineSmall = display(24, 28, -0.025),
        titleLarge = display(20, 26, -0.01),
        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        titleSmall = base.titleSmall.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = base.labelLarge.copy(fontWeight = FontWeight.Bold),
        labelMedium = base.labelMedium.copy(fontWeight = FontWeight.SemiBold),
        labelSmall = base.labelSmall.copy(fontWeight = FontWeight.Bold),
    )
}

/** Chunky and soft: cards 24–28 dp, sheets 32 dp; buttons and chips stay fully round (Material default). */
private val PaceonShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

/** What Material's scheme does not say. */
@Immutable
data class PaceonExtraColors(val isDark: Boolean)

private val LocalExtraColors = staticCompositionLocalOf { PaceonExtraColors(isDark = true) }

object PaceonTheme {
    val extra: PaceonExtraColors
        @Composable @ReadOnlyComposable get() = LocalExtraColors.current
}

@Composable
fun ThemeMode.isDark(): Boolean = when (this) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

@Composable
fun PaceonTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    accent: AccentColor = AccentColor.VOLT,
    content: @Composable () -> Unit,
) {
    androidx.compose.runtime.CompositionLocalProvider(LocalExtraColors provides PaceonExtraColors(darkTheme)) {
        MaterialTheme(
            colorScheme = if (darkTheme) darkColors(accent) else lightColors(accent),
            typography = PaceonTypography,
            shapes = PaceonShapes,
            content = content,
        )
    }
}
