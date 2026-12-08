package com.calovan.app.design

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.ripple.RippleAlpha
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RippleConfiguration
import androidx.compose.material3.RippleDefaults
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import flare.shared.generated.resources.Res
import flare.shared.generated.resources.inter_medium
import flare.shared.generated.resources.inter_regular
import flare.shared.generated.resources.inter_semibold
import org.jetbrains.compose.resources.Font

/** Corner radii, the same scale on iOS. */
object CalovanRadius {
  val Xxs = 4.dp
  val Xs = 8.dp
  val Sm = 12.dp
  val Md = 16.dp
  val Lg = 20.dp
  val Xl = 24.dp
}

object CalovanColors {
  val Canvas = Color(0xFF000000)
  val Surface = Color(0xFF111111)
  val Elevated = Color(0xFF1A1A1A)
  val BorderSubtle = Color(0xFF242424)
  val BorderDefault = Color(0xFF343434)
  val BorderStrong = Color(0xFF4A4A4A)
  val TextPrimary = Color(0xFFF5F5F5)
  val TextSecondary = Color(0xFFA3A3A3)
  val TextTertiary = Color(0xFF8B8D89)
  val TextDisabled = Color(0xFF4F4F4F)
  val Positive = Color(0xFFC4F564)
  val PositiveMuted = Color(0xFF202B14)
  val Negative = Color(0xFFFF766B)
  val NegativeMuted = Color(0xFF431409)
  val Warning = Color(0xFFF5B700)
  val Info = Color(0xFF0A84FF)
  val IndicatorCyan = Color(0xFF64D9E7)
  val IndicatorOrange = Color(0xFFFF8A00)
}

@Immutable
data class CalovanTradingColors(
  val positive: Color,
  val positiveMuted: Color,
  val negative: Color,
  val negativeMuted: Color,
  val warning: Color,
  val info: Color,
  val indicatorCyan: Color,
  val indicatorOrange: Color,
  val borderSubtle: Color,
  val borderDefault: Color,
  val borderStrong: Color,
  val textSecondary: Color,
  val textTertiary: Color,
)

val LocalCalovanTradingColors = staticCompositionLocalOf {
  CalovanTradingColors(
    positive = CalovanColors.Positive,
    positiveMuted = CalovanColors.PositiveMuted,
    negative = CalovanColors.Negative,
    negativeMuted = CalovanColors.NegativeMuted,
    warning = CalovanColors.Warning,
    info = CalovanColors.Info,
    indicatorCyan = CalovanColors.IndicatorCyan,
    indicatorOrange = CalovanColors.IndicatorOrange,
    borderSubtle = CalovanColors.BorderSubtle,
    borderDefault = CalovanColors.BorderDefault,
    borderStrong = CalovanColors.BorderStrong,
    textSecondary = CalovanColors.TextSecondary,
    textTertiary = CalovanColors.TextTertiary,
  )
}

private val CalovanColorScheme =
  darkColorScheme(
    primary = CalovanColors.Positive,
    onPrimary = CalovanColors.Canvas,
    primaryContainer = CalovanColors.PositiveMuted,
    onPrimaryContainer = CalovanColors.Positive,
    secondary = CalovanColors.TextPrimary,
    onSecondary = CalovanColors.Canvas,
    background = CalovanColors.Canvas,
    onBackground = CalovanColors.TextPrimary,
    surface = CalovanColors.Surface,
    onSurface = CalovanColors.TextPrimary,
    surfaceVariant = CalovanColors.Elevated,
    onSurfaceVariant = CalovanColors.TextSecondary,
    outline = CalovanColors.BorderDefault,
    outlineVariant = CalovanColors.BorderSubtle,
    error = CalovanColors.Negative,
    onError = Color.White,
  )

private fun textStyle(
  size: Int,
  lineHeight: Int,
  weight: FontWeight,
  fontFamily: FontFamily,
): TextStyle =
  TextStyle(
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    fontWeight = weight,
    fontFamily = fontFamily,
    fontFeatureSettings = "tnum",
  )

@Composable
private fun calovanTypography(): Typography {
  val inter =
    FontFamily(
      Font(Res.font.inter_regular, FontWeight.Normal),
      Font(Res.font.inter_medium, FontWeight.Medium),
      Font(Res.font.inter_semibold, FontWeight.SemiBold),
    )
  return Typography(
    displayLarge = textStyle(56, 60, FontWeight.Medium, inter),
    displayMedium = textStyle(48, 54, FontWeight.Medium, inter),
    displaySmall = textStyle(40, 46, FontWeight.Medium, inter),
    headlineLarge = textStyle(32, 38, FontWeight.Medium, inter),
    headlineMedium = textStyle(28, 34, FontWeight.Medium, inter),
    headlineSmall = textStyle(24, 30, FontWeight.Medium, inter),
    titleLarge = textStyle(22, 28, FontWeight.Medium, inter),
    titleMedium = textStyle(16, 22, FontWeight.Medium, inter),
    titleSmall = textStyle(14, 20, FontWeight.Medium, inter),
    bodyLarge = textStyle(16, 24, FontWeight.Normal, inter),
    bodyMedium = textStyle(14, 22, FontWeight.Normal, inter),
    bodySmall = textStyle(12, 18, FontWeight.Normal, inter),
    labelLarge = textStyle(15, 20, FontWeight.SemiBold, inter),
    labelMedium = textStyle(13, 18, FontWeight.Medium, inter),
    labelSmall = textStyle(11, 16, FontWeight.Medium, inter),
  )
}

private val CalovanShapes =
  Shapes(
    extraSmall = RoundedCornerShape(CalovanRadius.Xs),
    small = RoundedCornerShape(CalovanRadius.Sm),
    medium = RoundedCornerShape(CalovanRadius.Md),
    large = RoundedCornerShape(CalovanRadius.Lg),
    extraLarge = RoundedCornerShape(CalovanRadius.Xl),
  )

// Disable tap ripples without removing keyboard focus, hover, or drag indications.
@Suppress("DEPRECATION")
private val CalovanRippleConfiguration =
  RippleConfiguration(
    rippleAlpha =
      with(RippleDefaults.RippleAlpha) {
        RippleAlpha(
          draggedAlpha = draggedAlpha,
          focusedAlpha = focusedAlpha,
          hoveredAlpha = hoveredAlpha,
          pressedAlpha = 0f,
        )
      },
  )

@Composable
fun CalovanTheme(content: @Composable () -> Unit) {
  MaterialTheme(
    colorScheme = CalovanColorScheme,
    typography = calovanTypography(),
    shapes = CalovanShapes,
    content = {
      CompositionLocalProvider(
        LocalContentColor provides CalovanColors.TextPrimary,
        LocalRippleConfiguration provides CalovanRippleConfiguration,
        content = content,
      )
    },
  )
}
