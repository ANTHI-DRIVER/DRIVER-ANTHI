package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkCockpitScheme = darkColorScheme(
  primary = EmeraldPrimary,
  onPrimary = EmeraldOnPrimary,
  primaryContainer = EmeraldContainer,
  onPrimaryContainer = EmeraldPrimary,
  secondary = AmberSecondary,
  onSecondary = AmberOnSecondary,
  secondaryContainer = AmberContainer,
  onSecondaryContainer = AmberSecondary,
  tertiary = CyanTertiary,
  onTertiary = CyanOnTertiary,
  background = ObsidianBg,
  onBackground = TextPrimaryDark,
  surface = SlateSurface,
  onSurface = TextPrimaryDark,
  surfaceVariant = SlateSurfaceElevated,
  onSurfaceVariant = TextSecondaryDark,
  outline = SlateOutline,
  error = CoralError,
  onError = Color.White,
  errorContainer = CoralContainer,
  onErrorContainer = CoralError
)

private val LightCockpitScheme = lightColorScheme(
  primary = LightPrimary,
  onPrimary = Color.White,
  primaryContainer = Color(0xFFD1FAE5),
  onPrimaryContainer = Color(0xFF064E3B),
  secondary = LightSecondary,
  onSecondary = Color.White,
  secondaryContainer = Color(0xFFFEF3C7),
  onSecondaryContainer = Color(0xFF78350F),
  tertiary = Color(0xFF0284C7),
  onTertiary = Color.White,
  background = LightBg,
  onBackground = TextPrimaryLight,
  surface = LightSurface,
  onSurface = TextPrimaryLight,
  surfaceVariant = LightSurfaceVariant,
  onSurfaceVariant = TextSecondaryLight,
  outline = LightOutline,
  error = CoralError,
  onError = Color.White,
  errorContainer = Color(0xFFFEE2E2),
  onErrorContainer = Color(0xFF7F1D1D)
)

@Composable
fun RutaPilotTheme(
  darkTheme: Boolean = isSystemInDarkTheme(),
  content: @Composable () -> Unit
) {
  val colorScheme = if (darkTheme) DarkCockpitScheme else LightCockpitScheme

  MaterialTheme(
    colorScheme = colorScheme,
    typography = RutaPilotTypography,
    content = content
  )
}
