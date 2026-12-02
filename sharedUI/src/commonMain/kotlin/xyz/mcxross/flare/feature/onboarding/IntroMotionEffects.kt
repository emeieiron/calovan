package xyz.mcxross.flare.feature.onboarding

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope

internal expect fun DrawScope.drawDitheredAtmosphere(auras: List<IntroAura>, scale: Float)

internal expect fun DrawScope.drawOpticalRibbonFill(
  ribbonPath: Path,
  color: Color,
  alpha: Float,
  startX: Float,
  endX: Float,
  centerY: Float,
)

internal expect fun DrawScope.drawOpticalBloomedStroke(
  path: Path,
  color: Color,
  strokeWidth: Float,
  alpha: Float,
  coreStrength: Float,
)

internal expect fun DrawScope.drawOpticalOrb(
  x: Float,
  y: Float,
  radius: Float,
  color: Color,
  innerColor: Color,
  alpha: Float,
)

internal expect fun DrawScope.drawOpticalShockwaveRing(
  centerX: Float,
  centerY: Float,
  radius: Float,
  strokeWidth: Float,
  color: Color,
  alpha: Float,
)
