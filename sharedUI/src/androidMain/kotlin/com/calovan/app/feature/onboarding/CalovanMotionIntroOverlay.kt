package com.calovan.app.feature.onboarding

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.calovan.app.design.CalovanColors
import com.calovan.app.design.CalovanMark
import com.calovan.app.design.rememberReducedMotion
import kotlin.math.hypot
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val ApertureEasing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

/**
 * Native Jetpack Compose continuous 3-stroke Flare first-install motion intro powered by the shared
 * [IntroMotionEngine]. Plays silently above the preloading Markets shell and opens via a radial
 * aperture directly into live Markets once the climax bloom hits (or immediately on tap / Skip).
 */
@Composable
fun CalovanMotionIntroOverlay(
  onRevealComplete: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val reducedMotion = rememberReducedMotion()
  val scope = rememberCoroutineScope()
  var elapsedMs by remember { mutableDoubleStateOf(0.0) }
  var activeBeatId by remember { mutableIntStateOf(0) }
  var revealing by remember { mutableStateOf(false) }
  val aperture = remember { Animatable(0f) }
  val chromeAlpha = remember { Animatable(1f) }

  fun triggerReveal() {
    if (revealing) return
    revealing = true
    scope.launch {
      launch { chromeAlpha.animateTo(0f, tween(280)) }
      aperture.animateTo(1f, tween(durationMillis = 920, easing = ApertureEasing))
      onRevealComplete()
    }
  }

  LaunchedEffect(reducedMotion) {
    if (reducedMotion) {
      delay(1_800)
      triggerReveal()
      return@LaunchedEffect
    }
    val startNs = withFrameNanos { it }
    while (!revealing) {
      val nowNs = withFrameNanos { it }
      val ms = ((nowNs - startNs) / 1_000_000.0).coerceAtLeast(0.0)
      elapsedMs = ms
      val beatId = IntroMotionEngine.beatFor(ms).id
      if (beatId != activeBeatId) activeBeatId = beatId
      if (ms >= IntroMotionEngine.REVEAL_TRIGGER_MS) {
        triggerReveal()
      }
    }
  }

  val currentBeat =
    remember(activeBeatId) {
      IntroMotionEngine.beats.firstOrNull { it.id == activeBeatId }
        ?: IntroMotionEngine.beats.first()
    }

  Box(
    modifier =
      modifier
        .fillMaxSize()
        .clickable(
          interactionSource = remember { MutableInteractionSource() },
          indication = null,
          onClick = ::triggerReveal,
        ),
  ) {
    val cutFraction = aperture.value
    Canvas(
      modifier =
        Modifier.fillMaxSize().graphicsLayer {
          // Offscreen compositing lets the inverted circle cutout punch cleanly through to Markets.
          compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen
        },
    ) {
      val cx = size.width * 0.5f
      val cy = size.height * 0.41f
      val maxR = hypot(size.width, size.height) * 1.15f
      val cutR = cutFraction * maxR

      val drawContent: DrawScope.() -> Unit = {
        drawRect(Color.Black)
        if (!reducedMotion) {
          val d = density.coerceAtLeast(1f)
          val frame =
            IntroMotionEngine.evaluateFrame(
              width = size.width / d,
              height = size.height / d,
              elapsedMs = elapsedMs,
            )
          drawIntroFrame(frame, d)
        }
      }

      if (cutR > 0.5f) {
        val hole =
          Path().apply {
            addOval(Rect(Offset(cx - cutR, cy - cutR), Size(cutR * 2f, cutR * 2f)))
          }
        clipPath(hole, clipOp = ClipOp.Difference) { drawContent() }
      } else {
        drawContent()
      }
    }

    if (reducedMotion && cutFraction < 0.1f) {
      Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CalovanMark(Modifier.size(84.dp), glow = { 0.85f })
      }
    }

    // Minimal ambient beat dots + Skip + centered poetic caption
    Column(
      modifier =
        Modifier.fillMaxSize()
          .safeDrawingPadding()
          .graphicsLayer { alpha = chromeAlpha.value }
          .padding(horizontal = 24.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          IntroMotionEngine.beats.forEach { beat ->
            val isCurrent = beat.id == activeBeatId
            val widthDp by
              animateDpAsState(
                targetValue = if (isCurrent) 18.dp else 6.dp,
                animationSpec = tween(280),
                label = "beatDotWidth",
              )
            val dotColor =
              when {
                isCurrent -> Color(beat.accentHex)
                beat.id < activeBeatId -> Color.White.copy(alpha = 0.42f)
                else -> Color.White.copy(alpha = 0.16f)
              }
            Box(Modifier.height(6.dp).width(widthDp).clip(CircleShape).background(dotColor))
          }
        }
        Spacer(Modifier.weight(1f))
        Text(
          text = "Skip",
          style = MaterialTheme.typography.labelMedium,
          color = Color.White.copy(alpha = 0.45f),
          modifier =
            Modifier.clickable(onClick = ::triggerReveal)
              .padding(horizontal = 10.dp, vertical = 6.dp)
              .semantics { contentDescription = "Skip intro" },
        )
      }

      Spacer(Modifier.weight(1f))

      AnimatedContent(
        targetState = currentBeat,
        transitionSpec = {
          (fadeIn(tween(420)) + slideInVertically(tween(460)) { it / 4 }) togetherWith
            fadeOut(tween(240))
        },
        label = "introCaption",
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 48.dp),
      ) { beat ->
        Column(
          modifier = Modifier.fillMaxWidth(),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Text(
            text = beat.title,
            style = MaterialTheme.typography.headlineMedium,
            color = CalovanColors.TextPrimary,
            textAlign = TextAlign.Center,
          )
          Text(
            text = beat.subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = CalovanColors.TextSecondary,
            textAlign = TextAlign.Center,
          )
        }
      }
    }
  }
}

private fun DrawScope.drawIntroFrame(frame: IntroMotionFrame, scale: Float) {
  // 1. Per-pixel GPU Gaussian atmosphere with TPDF dithering (zero OLED banding)
  drawDitheredAtmosphere(frame.auras, scale)

  // 2. Three continuous living Flare strokes with C1 quadratic Bézier smoothing & optical bloom
  for (stroke in frame.strokes) {
    val pts = stroke.points
    if (pts.size < 2 || stroke.alpha <= 0.004f) continue
    val color = stroke.rgb.toComposeColor()
    val alpha = stroke.alpha

    if (stroke.hasRibbonFill) {
      drawOpticalRibbonFill(
        ribbonPath = buildSmoothRibbonPath(pts, scale),
        color = color,
        alpha = alpha,
        startX = pts.first().x * scale,
        endX = pts.last().x * scale,
        centerY = frame.centerY * scale,
      )
    }

    drawOpticalBloomedStroke(
      path = buildSmoothStrokePath(pts, scale),
      color = color,
      strokeWidth = stroke.width * scale,
      alpha = alpha,
      coreStrength = stroke.coreStrength,
    )
  }

  // 3. Focal luminous orbs with optical bloom
  frame.tipOrb?.let { orb ->
    drawOpticalOrb(
      x = orb.x * scale,
      y = orb.y * scale,
      radius = orb.radius * scale,
      color = orb.rgb.toComposeColor(),
      innerColor = Color(orb.innerHex),
      alpha = orb.alpha,
    )
  }
  frame.climaxOrb?.let { orb ->
    drawOpticalOrb(
      x = orb.x * scale,
      y = orb.y * scale,
      radius = orb.radius * scale,
      color = orb.rgb.toComposeColor(),
      innerColor = Color(orb.innerHex),
      alpha = orb.alpha,
    )
  }

  // 4. Climax shockwave echo rings with optical bloom
  if (frame.shockwaveRings.isNotEmpty()) {
    val lime = Color(196, 245, 100)
    for (ring in frame.shockwaveRings) {
      drawOpticalShockwaveRing(
        centerX = frame.centerX * scale,
        centerY = frame.centerY * scale,
        radius = ring.radius * scale,
        strokeWidth = ring.strokeWidth * scale,
        color = lime,
        alpha = ring.alpha,
      )
    }
  }
}

private fun buildSmoothStrokePath(pts: List<IntroStrokePoint>, s: Float): Path =
  Path().apply {
    moveTo(pts[0].x * s, pts[0].y * s)
    if (pts.size == 2) {
      lineTo(pts[1].x * s, pts[1].y * s)
      return@apply
    }
    for (i in 1 until pts.lastIndex) {
      val curr = pts[i]
      val next = pts[i + 1]
      quadraticTo(
        curr.x * s,
        curr.y * s,
        (curr.x + next.x) * 0.5f * s,
        (curr.y + next.y) * 0.5f * s,
      )
    }
    lineTo(pts.last().x * s, pts.last().y * s)
  }

private fun buildSmoothRibbonPath(pts: List<IntroStrokePoint>, s: Float): Path =
  Path().apply {
    val first = pts.first()
    moveTo(first.x * s, (first.y - first.ribbonAmp * 0.35f) * s)
    for (i in 1 until pts.lastIndex) {
      val c = pts[i]
      val n = pts[i + 1]
      val cyTop = (c.y - c.ribbonAmp * 0.35f) * s
      val nyTop = (n.y - n.ribbonAmp * 0.35f) * s
      quadraticTo(c.x * s, cyTop, (c.x + n.x) * 0.5f * s, (cyTop + nyTop) * 0.5f)
    }
    val last = pts.last()
    lineTo(last.x * s, (last.y - last.ribbonAmp * 0.35f) * s)
    lineTo(last.x * s, (last.y + last.ribbonAmp * 0.95f) * s)
    for (i in pts.lastIndex - 1 downTo 1) {
      val c = pts[i]
      val n = pts[i - 1]
      val cyBot = (c.y + c.ribbonAmp * 0.95f) * s
      val nyBot = (n.y + n.ribbonAmp * 0.95f) * s
      quadraticTo(c.x * s, cyBot, (c.x + n.x) * 0.5f * s, (cyBot + nyBot) * 0.5f)
    }
    lineTo(first.x * s, (first.y + first.ribbonAmp * 0.95f) * s)
    close()
  }

private fun IntroRgb.toComposeColor(): Color = Color(red = r, green = g, blue = b)
