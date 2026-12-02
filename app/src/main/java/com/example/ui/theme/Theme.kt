package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val RadarDarkColorScheme = darkColorScheme(
    primary = NeonPitchGreen,
    onPrimary = ObsidianBlack,
    primaryContainer = DeepEmeraldContainer,
    onPrimaryContainer = NeonPitchGreen,
    secondary = ElectricCyan,
    onSecondary = ObsidianBlack,
    secondaryContainer = DeepCyanContainer,
    onSecondaryContainer = ElectricCyan,
    tertiary = AmberAlert,
    onTertiary = ObsidianBlack,
    tertiaryContainer = DeepAmberContainer,
    onTertiaryContainer = AmberAlert,
    error = CrimsonAlert,
    onError = ObsidianBlack,
    errorContainer = DeepCrimsonContainer,
    onErrorContainer = CrimsonAlert,
    background = ObsidianBlack,
    onBackground = CrispWhite,
    surface = PitchSurface,
    onSurface = CrispWhite,
    surfaceVariant = TacticalCard,
    onSurfaceVariant = SlateText,
    surfaceContainerLowest = ObsidianBlack,
    surfaceContainerLow = PitchSurface,
    surfaceContainer = TacticalCard,
    surfaceContainerHigh = ElevatedCard,
    surfaceContainerHighest = ColorTokens.HighestSurface,
    outline = SubtleBorder,
    outlineVariant = MutedSlate
)

private object ColorTokens {
    val HighestSurface = androidx.compose.ui.graphics.Color(0xFF212E40)
}

val RadarShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun FootballRadarTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = RadarDarkColorScheme,
        typography = RadarTypography,
        shapes = RadarShapes,
        content = content
    )
}
