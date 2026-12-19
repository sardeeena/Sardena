package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Immutable
data class SardenaExtendedColors(
    val gold: Color,
    val goldContainer: Color,
    val emerald: Color,
    val emeraldContainer: Color,
    val amber: Color,
    val amberContainer: Color,
    val crimson: Color,
    val crimsonContainer: Color,
    val info: Color,
    val infoContainer: Color,
    val cardElevated: Color
)

private val DarkExtendedColors = SardenaExtendedColors(
    gold = ChampagneGold,
    goldContainer = DeepGold,
    emerald = EmeraldOk,
    emeraldContainer = EmeraldContainer,
    amber = AmberWarn,
    amberContainer = AmberContainer,
    crimson = CrimsonAlert,
    crimsonContainer = CrimsonContainer,
    info = SlateInfo,
    infoContainer = SlateInfoContainer,
    cardElevated = ObsidianElevated
)

private val LightExtendedColors = SardenaExtendedColors(
    gold = LightSecondary,
    goldContainer = LightSecondaryContainer,
    emerald = Color(0xFF127A5D),
    emeraldContainer = Color(0xFFD5F3EA),
    amber = Color(0xFF9C6610),
    amberContainer = Color(0xFFFAE9CC),
    crimson = Color(0xFFB82B44),
    crimsonContainer = Color(0xFFFCDCE2),
    info = Color(0xFF1D5EA8),
    infoContainer = Color(0xFFDCEBFA),
    cardElevated = LightElevated
)

val LocalSardenaColors = staticCompositionLocalOf { DarkExtendedColors }

private val SardenaDarkColorScheme = darkColorScheme(
    primary = RoyalViolet,
    onPrimary = Color.White,
    primaryContainer = DeepPurple,
    onPrimaryContainer = SoftLavender,
    secondary = ChampagneGold,
    onSecondary = Color(0xFF1B1406),
    secondaryContainer = DeepGold,
    onSecondaryContainer = PaleGold,
    tertiary = EmeraldOk,
    onTertiary = Color(0xFF042119),
    background = ObsidianVoid,
    onBackground = TextPrimaryDark,
    surface = ObsidianSurface,
    onSurface = TextPrimaryDark,
    surfaceVariant = ObsidianCard,
    onSurfaceVariant = TextSecondaryDark,
    surfaceContainerLowest = ObsidianVoid,
    surfaceContainerLow = ObsidianSurface,
    surfaceContainer = ObsidianCard,
    surfaceContainerHigh = ObsidianElevated,
    surfaceContainerHighest = ObsidianHighest,
    outline = ObsidianOutline,
    outlineVariant = ObsidianOutlineSoft,
    error = CrimsonAlert,
    onError = Color.White,
    errorContainer = CrimsonContainer,
    onErrorContainer = Color(0xFFFFD8DF)
)

private val SardenaLightColorScheme = lightColorScheme(
    primary = LightPrimary,
    onPrimary = Color.White,
    primaryContainer = LightPrimaryContainer,
    onPrimaryContainer = Color(0xFF210E66),
    secondary = LightSecondary,
    onSecondary = Color.White,
    secondaryContainer = LightSecondaryContainer,
    onSecondaryContainer = Color(0xFF2F2000),
    tertiary = Color(0xFF127A5D),
    onTertiary = Color.White,
    background = LightBackground,
    onBackground = TextPrimaryLight,
    surface = LightSurface,
    onSurface = TextPrimaryLight,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = TextSecondaryLight,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = LightBackground,
    surfaceContainer = LightSurface,
    surfaceContainerHigh = LightSurfaceVariant,
    surfaceContainerHighest = LightElevated,
    outline = LightOutline,
    outlineVariant = Color(0xFFE5DFEE),
    error = Color(0xFFB82B44),
    onError = Color.White,
    errorContainer = Color(0xFFFCDCE2),
    onErrorContainer = Color(0xFF420814)
)

val SardenaShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

object SardenaTheme {
    val extended: SardenaExtendedColors
        @Composable get() = LocalSardenaColors.current
}

@Composable
fun SardenaOpsTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) SardenaDarkColorScheme else SardenaLightColorScheme
    val extended = if (darkTheme) DarkExtendedColors else LightExtendedColors
    CompositionLocalProvider(LocalSardenaColors provides extended) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = SardenaTypography,
            shapes = SardenaShapes,
            content = content
        )
    }
}
