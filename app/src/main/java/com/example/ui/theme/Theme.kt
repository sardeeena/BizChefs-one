package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val BizChefsDarkColorScheme = darkColorScheme(
    primary = ChampagneGold,
    onPrimary = ObsidianBlack,
    primaryContainer = GoldContainerDark,
    onPrimaryContainer = WarmGoldBright,
    secondary = WarmGoldBright,
    onSecondary = ObsidianBlack,
    secondaryContainer = CharcoalElevated,
    onSecondaryContainer = SoftIvory,
    tertiary = CobaltInfo,
    onTertiary = ObsidianBlack,
    tertiaryContainer = CobaltContainer,
    onTertiaryContainer = SoftIvory,
    background = ObsidianBlack,
    onBackground = SoftIvory,
    surface = CharcoalDeep,
    onSurface = SoftIvory,
    surfaceVariant = CharcoalSurface,
    onSurfaceVariant = SilverText,
    surfaceContainerLowest = ObsidianBlack,
    surfaceContainerLow = CharcoalDeep,
    surfaceContainer = CharcoalSurface,
    surfaceContainerHigh = CharcoalElevated,
    surfaceContainerHighest = CharcoalHighest,
    outline = CharcoalOutline,
    outlineVariant = GoldHairline,
    error = CrimsonError,
    onError = ObsidianBlack,
    errorContainer = CrimsonContainer,
    onErrorContainer = SoftIvory
)

private val BizChefsShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun BizChefsOneTheme(
    isArabic: Boolean = false,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = BizChefsDarkColorScheme,
        typography = bizChefsTypography(isArabic = isArabic),
        shapes = BizChefsShapes,
        content = content
    )
}
