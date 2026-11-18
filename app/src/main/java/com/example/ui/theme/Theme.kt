package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val DarkColorScheme = darkColorScheme(
    primary = EmeraldMint,
    onPrimary = DarkOnPrimary,
    primaryContainer = HunterGreen,
    onPrimaryContainer = SoftSage,
    secondary = WarmGoldDark,
    onSecondary = DarkBronze,
    secondaryContainer = Color(0xFF4A3508),
    onSecondaryContainer = BrassLight,
    tertiary = Color(0xFFF0987D),
    onTertiary = DeepTerracotta,
    tertiaryContainer = Color(0xFF5D2512),
    onTertiaryContainer = TerracottaLight,
    background = DarkEspressoBackground,
    onBackground = CreamInk,
    surface = DarkCardSurface,
    onSurface = CreamInk,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = MutedSageInk,
    outline = DarkOutline,
    outlineVariant = Color(0xFF2B332E)
)

private val LightColorScheme = lightColorScheme(
    primary = HunterGreen,
    onPrimary = Color.White,
    primaryContainer = SoftSage,
    onPrimaryContainer = DeepForest,
    secondary = AntiqueBrass,
    onSecondary = Color.White,
    secondaryContainer = BrassLight,
    onSecondaryContainer = DarkBronze,
    tertiary = Terracotta,
    onTertiary = Color.White,
    tertiaryContainer = TerracottaLight,
    onTertiaryContainer = DeepTerracotta,
    background = ParchmentBackground,
    onBackground = InkCharcoal,
    surface = WarmPaperSurface,
    onSurface = InkCharcoal,
    surfaceVariant = WarmSandVariant,
    onSurfaceVariant = WarmSlate,
    outline = HairlineOutline,
    outlineVariant = Color(0xFFE7DFD3)
)

val AppShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun ThriftTectiveTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = AppTypography,
        shapes = AppShapes,
        content = content
    )
}
