package io.github.geonhee15.audedit.ui.theme

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

object Palette {
    val Background = Color(0xFF0D0E14)
    val Surface = Color(0xFF161821)
    val SurfaceHigh = Color(0xFF1F2231)
    val SurfaceHigher = Color(0xFF2A2E42)
    val Outline = Color(0xFF2B2F43)
    val Text = Color(0xFFF3F4F9)
    val TextDim = Color(0xFF9CA2B8)
    val TextFaint = Color(0xFF666C84)
    val Violet = Color(0xFF8B5CF6)
    val Indigo = Color(0xFF6366F1)
    val Cyan = Color(0xFF22D3EE)
    val Pink = Color(0xFFF472B6)
    val Red = Color(0xFFF87171)
    val Green = Color(0xFF34D399)
    val Amber = Color(0xFFFBBF24)

    val AccentBrush = Brush.linearGradient(listOf(Violet, Indigo, Cyan))
    val WarmBrush = Brush.linearGradient(listOf(Pink, Violet))
}

/** One colour per layer, cycled. */
val TrackColors = listOf(
    Color(0xFF8B5CF6),
    Color(0xFF22D3EE),
    Color(0xFFF472B6),
    Color(0xFFFBBF24),
    Color(0xFF34D399),
    Color(0xFF60A5FA),
    Color(0xFFFB923C),
    Color(0xFFA3E635),
)

fun trackColor(index: Int): Color = TrackColors[((index % TrackColors.size) + TrackColors.size) % TrackColors.size]

private val Colors = darkColorScheme(
    primary = Palette.Violet,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF3B2A7A),
    onPrimaryContainer = Color(0xFFE9E1FF),
    secondary = Palette.Cyan,
    onSecondary = Color(0xFF00252C),
    secondaryContainer = Color(0xFF123F49),
    onSecondaryContainer = Color(0xFFCFF6FD),
    tertiary = Palette.Pink,
    onTertiary = Color(0xFF3A0A22),
    background = Palette.Background,
    onBackground = Palette.Text,
    surface = Palette.Surface,
    onSurface = Palette.Text,
    surfaceVariant = Palette.SurfaceHigh,
    onSurfaceVariant = Palette.TextDim,
    surfaceContainerLowest = Palette.Background,
    surfaceContainerLow = Palette.Surface,
    surfaceContainer = Palette.Surface,
    surfaceContainerHigh = Palette.SurfaceHigh,
    surfaceContainerHighest = Palette.SurfaceHigher,
    outline = Palette.Outline,
    outlineVariant = Palette.Outline,
    error = Palette.Red,
    onError = Color(0xFF3B0A0A),
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun AudEditTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Colors, shapes = AppShapes) {
        // Text and icons outside a Surface would otherwise fall back to black.
        CompositionLocalProvider(LocalContentColor provides Palette.Text, content = content)
    }
}
