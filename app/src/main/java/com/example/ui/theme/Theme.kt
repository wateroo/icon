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

@Immutable
data class CraftExtendedPalette(
  val canvasBackground: Color,
  val cardSurface: Color,
  val segmentedTrack: Color,
  val hairline: Color,
  val topBevelHighlight: Color,
  val textPrimary: Color,
  val textSecondary: Color,
  val textTertiary: Color,
  val accent: Color,
  val accentSoft: Color,
  val brassAccent: Color,
  val brassSoft: Color,
  val success: Color,
  val successSoft: Color,
  val isDark: Boolean,
)

private val LightCraftPalette = CraftExtendedPalette(
  canvasBackground = CeramicPaper,
  cardSurface = CeramicWhite,
  segmentedTrack = CeramicTrack,
  hairline = HairlineWarm,
  topBevelHighlight = Color(0xFFFFFFFF),
  textPrimary = InkPrimary,
  textSecondary = InkSecondary,
  textTertiary = InkTertiary,
  accent = VermilionRed,
  accentSoft = VermilionTint,
  brassAccent = BrushedBrass,
  brassSoft = BrassTint,
  success = CraftEmerald,
  successSoft = CraftEmeraldTint,
  isDark = false,
)

private val DarkCraftPalette = CraftExtendedPalette(
  canvasBackground = ObsidianSlate,
  cardSurface = GunmetalCard,
  segmentedTrack = GunmetalTrack,
  hairline = HairlineDark,
  topBevelHighlight = Color(0xFF3A3F47),
  textPrimary = InkLightPrimary,
  textSecondary = InkLightSecondary,
  textTertiary = Color(0xFF72706B),
  accent = VermilionDark,
  accentSoft = VermilionDarkTint,
  brassAccent = Color(0xFFD4A459),
  brassSoft = Color(0xFF332B1E),
  success = Color(0xFF56B88A),
  successSoft = Color(0xFF1D3328),
  isDark = true,
)

val LocalCraftPalette = staticCompositionLocalOf { LightCraftPalette }

private val LightColorScheme = lightColorScheme(
  primary = VermilionRed,
  onPrimary = Color.White,
  primaryContainer = VermilionTint,
  onPrimaryContainer = VermilionRed,
  secondary = BrushedBrass,
  onSecondary = Color.White,
  secondaryContainer = BrassTint,
  onSecondaryContainer = BrushedBrass,
  background = CeramicPaper,
  onBackground = InkPrimary,
  surface = CeramicWhite,
  onSurface = InkPrimary,
  surfaceVariant = CeramicTrack,
  onSurfaceVariant = InkSecondary,
  outline = HairlineWarm,
)

private val DarkColorScheme = darkColorScheme(
  primary = VermilionDark,
  onPrimary = Color.White,
  primaryContainer = VermilionDarkTint,
  onPrimaryContainer = VermilionDark,
  secondary = Color(0xFFD4A459),
  onSecondary = ObsidianSlate,
  secondaryContainer = Color(0xFF332B1E),
  onSecondaryContainer = Color(0xFFD4A459),
  background = ObsidianSlate,
  onBackground = InkLightPrimary,
  surface = GunmetalCard,
  onSurface = InkLightPrimary,
  surfaceVariant = GunmetalTrack,
  onSurfaceVariant = InkLightSecondary,
  outline = HairlineDark,
)

val CraftShapes = Shapes(
  small = RoundedCornerShape(10.dp),
  medium = RoundedCornerShape(16.dp),
  large = RoundedCornerShape(22.dp),
)

@Composable
fun CraftIconTheme(
  darkTheme: Boolean = isSystemInDarkTheme(),
  content: @Composable () -> Unit,
) {
  val palette = if (darkTheme) DarkCraftPalette else LightCraftPalette
  val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

  CompositionLocalProvider(LocalCraftPalette provides palette) {
    MaterialTheme(
      colorScheme = colorScheme,
      typography = Typography,
      shapes = CraftShapes,
      content = content,
    )
  }
}
