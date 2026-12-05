package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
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
import com.example.domain.model.ThemeMode

@Immutable
data class BizChefsColors(
    val isDark: Boolean,
    val background: Color,
    val card: Color,
    val elevated: Color,
    val border: Color,
    val gold: Color,
    val goldBright: Color,
    val goldDeep: Color,
    val goldContainer: Color,
    val goldHairline: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val emerald: Color,
    val emeraldContainer: Color,
    val cobalt: Color,
    val cobaltContainer: Color,
    val amber: Color,
    val amberContainer: Color,
    val violet: Color,
    val violetContainer: Color,
    val crimson: Color,
    val crimsonContainer: Color,
    val navBarBackground: Color
)

private val LightExtendedColors = BizChefsColors(
    isDark = false,
    background = LightBackground,
    card = LightCardSurface,
    elevated = LightSurfaceElevated,
    border = LightBorderSubtle,
    gold = BrandGold,
    goldBright = BrandGoldBright,
    goldDeep = BrandGoldDeep,
    goldContainer = LightGoldContainer,
    goldHairline = LightGoldHairline,
    textPrimary = LightTextPrimary,
    textSecondary = LightTextSecondary,
    textMuted = LightTextMuted,
    emerald = EmeraldLight,
    emeraldContainer = EmeraldContainerLight,
    cobalt = CobaltLight,
    cobaltContainer = CobaltContainerLight,
    amber = AmberLight,
    amberContainer = AmberContainerLight,
    violet = VioletLight,
    violetContainer = VioletContainerLight,
    crimson = CrimsonLight,
    crimsonContainer = CrimsonContainerLight,
    navBarBackground = LightCardSurface
)

private val DarkExtendedColors = BizChefsColors(
    isDark = true,
    background = DarkBackground,
    card = DarkCardSurface,
    elevated = DarkSurfaceElevated,
    border = DarkBorderSubtle,
    gold = BrandGold,
    goldBright = BrandGoldBright,
    goldDeep = BrandGoldDeep,
    goldContainer = DarkGoldContainer,
    goldHairline = DarkGoldHairline,
    textPrimary = DarkTextPrimary,
    textSecondary = DarkTextSecondary,
    textMuted = DarkTextMuted,
    emerald = EmeraldDark,
    emeraldContainer = EmeraldContainerDark,
    cobalt = CobaltDark,
    cobaltContainer = CobaltContainerDark,
    amber = AmberDark,
    amberContainer = AmberContainerDark,
    violet = VioletDark,
    violetContainer = VioletContainerDark,
    crimson = CrimsonDark,
    crimsonContainer = CrimsonContainerDark,
    navBarBackground = DarkCardSurface
)

val LocalBizChefsColors = staticCompositionLocalOf { LightExtendedColors }

val MaterialTheme.bizChefs: BizChefsColors
    @Composable
    get() = LocalBizChefsColors.current

private val BizChefsLightColorScheme = lightColorScheme(
    primary = BrandGold,
    onPrimary = BrandGoldInk,
    primaryContainer = LightGoldContainer,
    onPrimaryContainer = BrandGoldDeep,
    secondary = CobaltLight,
    onSecondary = Color.White,
    secondaryContainer = LightSurfaceElevated,
    onSecondaryContainer = LightTextPrimary,
    tertiary = VioletLight,
    onTertiary = Color.White,
    tertiaryContainer = VioletContainerLight,
    onTertiaryContainer = LightTextPrimary,
    background = LightBackground,
    onBackground = LightTextPrimary,
    surface = LightCardSurface,
    onSurface = LightTextPrimary,
    surfaceVariant = LightSurfaceElevated,
    onSurfaceVariant = LightTextSecondary,
    surfaceContainerLowest = LightCardSurface,
    surfaceContainerLow = LightBackground,
    surfaceContainer = LightCardSurface,
    surfaceContainerHigh = LightSurfaceElevated,
    surfaceContainerHighest = LightSurfaceHighest,
    outline = LightBorderSubtle,
    outlineVariant = LightGoldHairline,
    error = CrimsonLight,
    onError = Color.White,
    errorContainer = CrimsonContainerLight,
    onErrorContainer = CrimsonLight
)

private val BizChefsDarkColorScheme = darkColorScheme(
    primary = BrandGold,
    onPrimary = BrandGoldInk,
    primaryContainer = DarkGoldContainer,
    onPrimaryContainer = BrandGoldBright,
    secondary = CobaltDark,
    onSecondary = DarkBackground,
    secondaryContainer = DarkSurfaceElevated,
    onSecondaryContainer = DarkTextPrimary,
    tertiary = VioletDark,
    onTertiary = DarkBackground,
    tertiaryContainer = VioletContainerDark,
    onTertiaryContainer = DarkTextPrimary,
    background = DarkBackground,
    onBackground = DarkTextPrimary,
    surface = DarkCardSurface,
    onSurface = DarkTextPrimary,
    surfaceVariant = DarkSurfaceElevated,
    onSurfaceVariant = DarkTextSecondary,
    surfaceContainerLowest = DarkBackground,
    surfaceContainerLow = DarkCardSurface,
    surfaceContainer = DarkCardSurface,
    surfaceContainerHigh = DarkSurfaceElevated,
    surfaceContainerHighest = DarkSurfaceHighest,
    outline = DarkBorderSubtle,
    outlineVariant = DarkGoldHairline,
    error = CrimsonDark,
    onError = DarkBackground,
    errorContainer = CrimsonContainerDark,
    onErrorContainer = DarkTextPrimary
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
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    isArabic: Boolean = false,
    content: @Composable () -> Unit
) {
    val isDark = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val colorScheme = if (isDark) BizChefsDarkColorScheme else BizChefsLightColorScheme
    val extendedColors = if (isDark) DarkExtendedColors else LightExtendedColors

    CompositionLocalProvider(LocalBizChefsColors provides extendedColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = bizChefsTypography(isArabic = isArabic),
            shapes = BizChefsShapes,
            content = content
        )
    }
}
