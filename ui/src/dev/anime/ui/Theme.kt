package dev.anime.ui

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal object Palette {
    val Background = Color.Black
    val Surface = Color(0xFF0E0E0E)
    val Raised = Color(0xFF1A1A1A)
    val Strong = Color(0xFF2B2B2B)
    val Line = Color(0xFF242424)
    val Ink = Color(0xFFFAFAFA)
    val Soft = Color(0xFFC4C4C4)
    val Muted = Color(0xFF969696)
    val Danger = Color(0xFFFF8080)
    val DangerSurface = Color(0xFF331414)
}

internal object Shapes {
    val Pill = CircleShape
    val Image = RoundedCornerShape(10.dp)
    val Card = RoundedCornerShape(14.dp)
    val Panel = RoundedCornerShape(20.dp)
}

internal val LocalWide = staticCompositionLocalOf { false }

internal val LocalKeyboardUse = compositionLocalOf { false }

internal val WideBreakpoint = 760.dp
private val ContentMaxWidth = 1320.dp

@Composable
internal fun gutter(available: Dp): Dp =
    if (LocalWide.current) ((available - ContentMaxWidth) / 2).coerceAtLeast(32.dp) else 16.dp

private val Colors = darkColorScheme(
    primary = Palette.Ink,
    onPrimary = Color.Black,
    primaryContainer = Palette.Strong,
    onPrimaryContainer = Palette.Ink,
    secondary = Palette.Soft,
    onSecondary = Color.Black,
    background = Palette.Background,
    onBackground = Palette.Ink,
    surface = Palette.Surface,
    onSurface = Palette.Ink,
    surfaceVariant = Palette.Raised,
    onSurfaceVariant = Palette.Soft,
    surfaceContainer = Palette.Raised,
    surfaceContainerHigh = Palette.Raised,
    surfaceContainerHighest = Palette.Strong,
    outline = Palette.Strong,
    outlineVariant = Palette.Line,
    error = Palette.Danger,
    onError = Color.Black,
)

private fun typography(family: FontFamily): Typography {
    fun style(size: Double, line: Double, weight: FontWeight, tracking: Double = 0.0) = TextStyle(
        fontFamily = family,
        fontSize = size.sp,
        lineHeight = line.sp,
        fontWeight = weight,
        letterSpacing = tracking.sp,
    )
    return Typography(
        displayMedium = style(44.0, 50.0, FontWeight.Bold, -1.2),
        displaySmall = style(28.0, 34.0, FontWeight.Bold, -0.6),
        headlineMedium = style(26.0, 32.0, FontWeight.Bold, -0.5),
        titleLarge = style(19.0, 25.0, FontWeight.SemiBold, -0.2),
        titleMedium = style(15.0, 20.0, FontWeight.SemiBold, -0.1),
        titleSmall = style(14.0, 19.0, FontWeight.Medium),
        bodyLarge = style(15.0, 23.0, FontWeight.Normal),
        bodyMedium = style(14.0, 21.0, FontWeight.Normal),
        bodySmall = style(13.0, 18.0, FontWeight.Normal),
        labelLarge = style(14.0, 18.0, FontWeight.SemiBold),
        labelMedium = style(12.0, 16.0, FontWeight.Medium),
        labelSmall = style(11.0, 14.0, FontWeight.SemiBold),
    )
}

internal val type: Typography
    @Composable get() = MaterialTheme.typography

@Composable
internal fun AnimeTheme(family: FontFamily, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Colors, typography = remember(family) { typography(family) }, content = content)
}
