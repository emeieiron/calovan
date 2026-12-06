package com.calovan.app.feature.onboarding

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** One emotional beat in the first-install continuous 3-stroke Flare motion intro. */
data class IntroBeat(
  val id: Int,
  val startMs: Double,
  val endMs: Double,
  val accentHex: Long,
  val title: String,
  val subtitle: String,
)

/** One RGB triple (`0..255` per channel). */
data class IntroRgb(val r: Int, val g: Int, val b: Int)

/** One evaluated vertex along one of the 3 continuous living Flare strokes. */
data class IntroStrokePoint(
  val x: Float,
  val y: Float,
  val ribbonAmp: Float,
)

/** Complete evaluated stroke for a single frame (one of the 3 Flare bars `k = 0, 1, 2`). */
data class IntroStrokeFrame(
  val strokeIndex: Int,
  val points: List<IntroStrokePoint>,
  val width: Float,
  val rgb: IntroRgb,
  val alpha: Float,
  val coreStrength: Float,
  val hasRibbonFill: Boolean,
)

/** Ambient radial lighting spot behind the sculptural 3-stroke morph. */
data class IntroAura(
  val x: Float,
  val y: Float,
  val radius: Float,
  val rgb: IntroRgb,
  val alpha: Float,
)

/** Focal luminous bead riding the chart tip or climax capsule orb. */
data class IntroOrb(
  val x: Float,
  val y: Float,
  val radius: Float,
  val innerHex: Long,
  val rgb: IntroRgb,
  val alpha: Float,
)

/** Expanding climax shockwave echo ring synchronized with the Markets aperture reveal. */
data class IntroShockwaveRing(
  val radius: Float,
  val strokeWidth: Float,
  val alpha: Float,
)

/** Full immutable frame snapshot rendered identically by SwiftUI Canvas and Compose Canvas. */
data class IntroMotionFrame(
  val elapsedMs: Double,
  val beatIndex: Int,
  val centerX: Float,
  val centerY: Float,
  val auras: List<IntroAura>,
  /** Ordered back-to-front (`2, 1, 0`) so primary stroke 0 renders cleanly on top. */
  val strokes: List<IntroStrokeFrame>,
  val tipOrb: IntroOrb?,
  val climaxOrb: IntroOrb?,
  val shockwaveRings: List<IntroShockwaveRing>,
  val revealProgress: Float,
  val shouldRevealMarkets: Boolean,
  val finished: Boolean,
)

/**
 * Shared 60/120fps continuous 3-stroke parametric morph engine powering Flare's first-install
 * reveal into live Markets on both iOS and Android.
 *
 * Flare's 3 slanted bars (`///`) remain the sole continuous geometry from `0.0s` to `12.4s`,
 * morphing point-by-point through 5 emotional beats:
 * 1. Relief & Awe — Flare `///` unfolds into 3 venue streams braiding into one.
 * 2. Clarity — Unified stream rises into a serene breathing chart ribbon.
 * 3. Instinct — Ribbon splits cleanly into sculptural Up `↑`, equilibrium horizon, and Down `↓`.
 * 4. Belonging — All 3 strokes unfurl into liquid iridescent voice waves locking into one chorus.
 * 5. Empowerment — Two strokes wrap into a capsule track while one condenses into a gliding orb
 *    that blooms outward into a radial aperture opening straight into live Markets.
 */
object IntroMotionEngine {
  const val TOTAL_MS: Double = 12_400.0
  const val REVEAL_TRIGGER_MS: Double = 11_620.0
  const val SAMPLE_COUNT: Int = 72

  private val LIME = IntroRgb(196, 245, 100)
  private val CYAN = IntroRgb(100, 217, 231)
  private val AMBER = IntroRgb(255, 138, 0)
  private val CORAL = IntroRgb(255, 118, 107)
  private val VIOLET = IntroRgb(167, 139, 250)
  private val WHITE = IntroRgb(238, 242, 236)

  val beats: List<IntroBeat> =
    listOf(
      IntroBeat(
        id = 0,
        startMs = 0.0,
        endMs = 2_900.0,
        accentHex = 0xFF64D9E7,
        title = "Every market, one place.",
        subtitle = "No more juggling apps or chains.",
      ),
      IntroBeat(
        id = 1,
        startMs = 2_900.0,
        endMs = 5_200.0,
        accentHex = 0xFFC4F564,
        title = "See what matters.",
        subtitle = "Clean, living charts that feel effortless.",
      ),
      IntroBeat(
        id = 2,
        startMs = 5_200.0,
        endMs = 7_500.0,
        accentHex = 0xFFFF8A00,
        title = "Trust your instinct.",
        subtitle = "Call up or down on any move.",
      ),
      IntroBeat(
        id = 3,
        startMs = 7_500.0,
        endMs = 10_000.0,
        accentHex = 0xFFA78BFA,
        title = "Never trade alone.",
        subtitle = "Live voice rooms & shared momentum.",
      ),
      IntroBeat(
        id = 4,
        startMs = 10_000.0,
        endMs = TOTAL_MS,
        accentHex = 0xFFC4F564,
        title = "Move in one motion.",
        subtitle = "From feeling to execution in a swipe.",
      ),
    )

  fun beatFor(elapsedMs: Double): IntroBeat =
    beats.firstOrNull { elapsedMs >= it.startMs && elapsedMs < it.endMs } ?: beats.last()

  fun evaluateFrame(width: Float, height: Float, elapsedMs: Double): IntroMotionFrame {
    val ms = elapsedMs.coerceIn(0.0, TOTAL_MS)
    val w = width.coerceAtLeast(1f).toDouble()
    val h = height.coerceAtLeast(1f).toDouble()
    val cx = w * 0.5
    val cy = h * 0.41

    val pVenues = smoother(seg(ms, 800.0, 1_700.0)) * (1.0 - smoother(seg(ms, 2_800.0, 3_600.0)))
    val pChart = smoother(seg(ms, 2_800.0, 3_600.0)) * (1.0 - smoother(seg(ms, 5_100.0, 5_900.0)))
    val pPolarity =
      smoother(seg(ms, 5_100.0, 5_900.0)) * (1.0 - smoother(seg(ms, 7_400.0, 8_200.0)))
    val pVoices = smoother(seg(ms, 7_400.0, 8_200.0)) * (1.0 - smoother(seg(ms, 9_900.0, 10_650.0)))
    val pClimax = smoother(seg(ms, 9_900.0, 10_650.0))

    val auras =
      listOf(
        IntroAura(
          x = (cx - 26.0).toFloat(),
          y = (cy - 22.0).toFloat(),
          radius = (w * 0.96).toFloat(),
          rgb = LIME,
          alpha = (0.13 * (1.0 - pVoices * 0.60 + pClimax * 0.55)).toFloat().coerceAtLeast(0f),
        ),
        IntroAura(
          x = (cx + 46.0).toFloat(),
          y = (cy - 16.0).toFloat(),
          radius = (w * 0.90).toFloat(),
          rgb = CYAN,
          alpha = (0.14 * (pVenues + pChart * 0.50 + pVoices * 0.85)).toFloat().coerceAtLeast(0f),
        ),
        IntroAura(
          x = (cx - 46.0).toFloat(),
          y = (cy + 30.0).toFloat(),
          radius = (w * 0.84).toFloat(),
          rgb = AMBER,
          alpha = (0.11 * (pVenues * 0.85)).toFloat().coerceAtLeast(0f),
        ),
        IntroAura(
          x = (cx + 32.0).toFloat(),
          y = (cy + 44.0).toFloat(),
          radius = (w * 0.80).toFloat(),
          rgb = CORAL,
          alpha = (0.11 * pPolarity).toFloat().coerceAtLeast(0f),
        ),
        IntroAura(
          x = cx.toFloat(),
          y = (cy - 14.0).toFloat(),
          radius = (w * 0.96).toFloat(),
          rgb = VIOLET,
          alpha = (0.16 * pVoices).toFloat().coerceAtLeast(0f),
        ),
      )

    val m01 = smoother(seg(ms, 780.0, 1_680.0))
    val m12 = smoother(seg(ms, 2_750.0, 3_650.0))
    val m23 = smoother(seg(ms, 5_050.0, 5_950.0))
    val m34 = smoother(seg(ms, 7_350.0, 8_250.0))
    val m45 = smoother(seg(ms, 9_850.0, 10_680.0))
    val coreStrength =
      ((1.0 - smoother(seg(ms, 750.0, 1_450.0))) * 0.72 + pClimax * 0.45).coerceIn(0.0, 1.0)

    var stroke0AvgX = cx
    var stroke0AvgY = cy
    var stroke0TipX = cx
    var stroke0TipY = cy

    val strokes =
      listOf(2, 1, 0).map { k ->
        val points = ArrayList<IntroStrokePoint>(SAMPLE_COUNT + 1)
        var sumX = 0.0
        var sumY = 0.0
        var midSample: Sample? = null
        var maxRibbon = 0.0

        for (i in 0..SAMPLE_COUNT) {
          val u = i.toDouble() / SAMPLE_COUNT.toDouble()
          val s = sampleStrokePoint(k, u, w, h, cx, cy, ms, m01, m12, m23, m34, m45)
          points.add(IntroStrokePoint(s.x.toFloat(), s.y.toFloat(), s.ribbonAmp.toFloat()))
          sumX += s.x
          sumY += s.y
          if (s.ribbonAmp > maxRibbon) maxRibbon = s.ribbonAmp
          if (i == SAMPLE_COUNT / 2) midSample = s
          if (k == 0 && i == SAMPLE_COUNT) {
            stroke0TipX = s.x
            stroke0TipY = s.y
          }
        }
        if (k == 0) {
          stroke0AvgX = sumX / (SAMPLE_COUNT + 1).toDouble()
          stroke0AvgY = sumY / (SAMPLE_COUNT + 1).toDouble()
        }
        val mid = midSample!!
        IntroStrokeFrame(
          strokeIndex = k,
          points = points,
          width = mid.w.toFloat(),
          rgb = mid.rgb,
          alpha = mid.alpha.coerceIn(0.0, 1.0).toFloat(),
          coreStrength = coreStrength.toFloat(),
          hasRibbonFill = maxRibbon > 0.4,
        )
      }

    val tipGlow = smoother(seg(ms, 1_550.0, 2_200.0)) * (1.0 - smoother(seg(ms, 5_050.0, 5_650.0)))
    val tipOrb =
      if (tipGlow > 0.01) {
        IntroOrb(
          x = stroke0TipX.toFloat(),
          y = stroke0TipY.toFloat(),
          radius = (7.5 * tipGlow).toFloat(),
          innerHex = 0xFFF4FFDB,
          rgb = LIME,
          alpha = tipGlow.toFloat(),
        )
      } else {
        null
      }

    val orbSolid =
      smoother(seg(ms, 10_250.0, 10_720.0)) * (1.0 - smoother(seg(ms, 11_520.0, 11_880.0)))
    val climaxOrb =
      if (orbSolid > 0.01) {
        IntroOrb(
          x = stroke0AvgX.toFloat(),
          y = stroke0AvgY.toFloat(),
          radius = (17.0 * orbSolid).toFloat(),
          innerHex = 0xFFF0FFC2,
          rgb = LIME,
          alpha = orbSolid.toFloat(),
        )
      } else {
        null
      }

    val bloom = easeOut(seg(ms, 11_500.0, TOTAL_MS))
    val shockwaveRings =
      if (bloom > 0.01) {
        (1..2).mapNotNull { ring ->
          val p = ((bloom - ring * 0.14) / 0.86).coerceIn(0.0, 1.0)
          if (p <= 0.0) {
            null
          } else {
            IntroShockwaveRing(
              radius = (24.0 + p * h * 0.68).toFloat(),
              strokeWidth = lerp(3.2, 0.8, p).toFloat(),
              alpha = ((1.0 - p) * 0.65).toFloat(),
            )
          }
        }
      } else {
        emptyList()
      }

    val revealProgress = easeOut(seg(ms, REVEAL_TRIGGER_MS, TOTAL_MS)).toFloat()

    return IntroMotionFrame(
      elapsedMs = ms,
      beatIndex = beatFor(ms).id,
      centerX = cx.toFloat(),
      centerY = cy.toFloat(),
      auras = auras,
      strokes = strokes,
      tipOrb = tipOrb,
      climaxOrb = climaxOrb,
      shockwaveRings = shockwaveRings,
      revealProgress = revealProgress,
      shouldRevealMarkets = ms >= REVEAL_TRIGGER_MS,
      finished = ms >= TOTAL_MS,
    )
  }

  private data class Sample(
    val x: Double,
    val y: Double,
    val w: Double,
    val rgb: IntroRgb,
    val alpha: Double,
    val ribbonAmp: Double,
  )

  private fun blend(a: Sample, b: Sample, t: Double): Sample =
    Sample(
      x = lerp(a.x, b.x, t),
      y = lerp(a.y, b.y, t),
      w = lerp(a.w, b.w, t),
      rgb = mixRgb(a.rgb, b.rgb, t),
      alpha = lerp(a.alpha, b.alpha, t),
      ribbonAmp = lerp(a.ribbonAmp, b.ribbonAmp, t),
    )

  private fun sampleStrokePoint(
    k: Int,
    u: Double,
    w: Double,
    h: Double,
    cx: Double,
    cy: Double,
    ms: Double,
    m01: Double,
    m12: Double,
    m23: Double,
    m34: Double,
    m45: Double,
  ): Sample {
    if (m12 <= 0.0) {
      if (m01 <= 0.0) return poseLogo(k, u, cx, cy, ms)
      if (m01 >= 1.0) return poseVenues(k, u, w, cy, ms)
      return blend(poseLogo(k, u, cx, cy, ms), poseVenues(k, u, w, cy, ms), m01)
    }
    if (m23 <= 0.0) {
      if (m12 >= 1.0) return poseChart(k, u, w, cy, ms)
      return blend(poseVenues(k, u, w, cy, ms), poseChart(k, u, w, cy, ms), m12)
    }
    if (m34 <= 0.0) {
      if (m23 >= 1.0) return posePolarity(k, u, cx, cy, ms)
      return blend(poseChart(k, u, w, cy, ms), posePolarity(k, u, cx, cy, ms), m23)
    }
    if (m45 <= 0.0) {
      if (m34 >= 1.0) return poseVoices(k, u, w, cy, ms)
      return blend(posePolarity(k, u, cx, cy, ms), poseVoices(k, u, w, cy, ms), m34)
    }
    if (m45 >= 1.0) return poseClimax(k, u, h, cx, cy, ms)
    return blend(poseVoices(k, u, w, cy, ms), poseClimax(k, u, h, cx, cy, ms), m45)
  }

  private fun poseLogo(k: Int, u: Double, cx: Double, cy: Double, ms: Double): Sample {
    val sz = 88.0
    val ox = cx - sz / 2.0
    val oy = cy - sz / 2.0
    val sx = ox + sz * (0.15 + k * 0.26)
    val sy = oy + sz * 0.82
    val ex = ox + sz * (0.39 + k * 0.26)
    val ey = oy + sz * (0.36 - k * 0.10)
    val ign = easeOut(seg(ms, k * 120.0, k * 120.0 + 420.0))
    val uLit = u * ign
    return Sample(
      x = lerp(sx, ex, uLit),
      y = lerp(sy, ey, uLit),
      w = sz * 0.105,
      rgb = LIME,
      alpha = ign,
      ribbonAmp = 0.0,
    )
  }

  private fun poseVenues(k: Int, u: Double, w: Double, cy: Double, ms: Double): Sample {
    val left = 26.0
    val right = max(left + 40.0, w - 26.0)
    val braid = smoother(seg(ms, 1_350.0, 2_650.0))
    val offset =
      when (k) {
        0 -> -68.0
        1 -> 0.0
        else -> 68.0
      }
    val phase =
      when (k) {
        0 -> 0.0
        1 -> 2.0
        else -> 4.1
      }
    val color =
      when (k) {
        0 -> LIME
        1 -> CYAN
        else -> AMBER
      }
    val pull = smooth(((u - 0.12) / 0.56).coerceIn(0.0, 1.0)) * braid
    val wave = sin(u * PI * 3.0 - ms * 0.0022 + phase) * (11.0 * (1.0 - pull * 0.72))
    return Sample(
      x = lerp(left, right, u),
      y = cy + offset * (1.0 - pull) + wave,
      w = lerp(3.4, 2.8, pull),
      rgb = color,
      alpha = 1.0,
      ribbonAmp = 0.0,
    )
  }

  private fun poseChart(k: Int, u: Double, w: Double, cy: Double, ms: Double): Sample {
    val left = 36.0
    val right = max(left + 40.0, w - 36.0)
    val baseWave =
      cy + 28.0 - 58.0 * u + sin(u * PI * 2.2 - 0.55) * 26.0 + cos(u * PI * 3.5 + ms * 0.0014) * 6.0
    val echoY =
      when (k) {
        0 -> 0.0
        1 -> 10.0 * sin(u * PI)
        else -> -8.0 * sin(u * PI)
      }
    val color =
      when (k) {
        0 -> mixRgb(LIME, CYAN, u * 0.65)
        1 -> LIME
        else -> CYAN
      }
    return Sample(
      x = lerp(left, right, u),
      y = baseWave + echoY,
      w = if (k == 0) 4.2 else 1.8,
      rgb = color,
      alpha = if (k == 0) 1.0 else 0.28,
      ribbonAmp = 0.0,
    )
  }

  private fun posePolarity(k: Int, u: Double, cx: Double, cy: Double, ms: Double): Sample {
    val tilt = smoother(seg(ms, 6_000.0, 7_050.0))
    val drift = sin(ms * 0.0024) * 2.5

    if (k == 0) {
      val halfW = lerp(34.0, 46.0, tilt)
      val peakH = lerp(24.0, 34.0, tilt)
      val baseY = cy - 42.0 - tilt * 16.0 + drift
      val dist = abs(u - 0.5) * 2.0
      val smoothV = dist.pow(1.18)
      return Sample(
        x = lerp(cx - halfW, cx + halfW, u),
        y = baseY - peakH * (1.0 - smoothV),
        w = lerp(4.8, 6.2, tilt),
        rgb = LIME,
        alpha = 1.0,
        ribbonAmp = 0.0,
      )
    }

    if (k == 1) {
      val halfW = lerp(74.0, 52.0, tilt)
      return Sample(
        x = lerp(cx - halfW, cx + halfW, u),
        y = cy + 4.0,
        w = 1.6,
        rgb = WHITE,
        alpha = 0.32,
        ribbonAmp = 0.0,
      )
    }

    val halfW = lerp(34.0, 27.0, tilt)
    val peakH = lerp(24.0, 18.0, tilt)
    val baseY = cy + 46.0 + tilt * 10.0 - drift * 0.6
    val dist = abs(u - 0.5) * 2.0
    val smoothV = dist.pow(1.18)
    return Sample(
      x = lerp(cx - halfW, cx + halfW, u),
      y = baseY + peakH * (1.0 - smoothV),
      w = lerp(4.4, 3.2, tilt),
      rgb = CORAL,
      alpha = lerp(0.95, 0.58, tilt),
      ribbonAmp = 0.0,
    )
  }

  private fun poseVoices(k: Int, u: Double, w: Double, cy: Double, ms: Double): Sample {
    val left = 22.0
    val right = max(left + 40.0, w - 22.0)
    val sync = smoother(seg(ms, 8_150.0, 9_500.0))
    val baseFreq =
      when (k) {
        0 -> 2.2
        1 -> 2.9
        else -> 2.5
      }
    val basePhase =
      when (k) {
        0 -> 0.0
        1 -> 2.1
        else -> -1.7
      }
    val baseAmp =
      when (k) {
        0 -> 34.0
        1 -> 30.0
        else -> 28.0
      }
    val baseBias =
      when (k) {
        0 -> -14.0
        1 -> 15.0
        else -> 2.0
      }
    val color =
      when (k) {
        0 -> CYAN
        1 -> VIOLET
        else -> LIME
      }

    val freq = lerp(baseFreq, 2.3, sync)
    val phase = lerp(basePhase, 0.0, sync)
    val bias = lerp(baseBias, 0.0, sync)
    val amp = lerp(baseAmp, 23.0, sync) * (1.0 + 0.14 * sin(ms * 0.0036 + k))

    val env = sin(u * PI)
    val env2 = env * env
    val lift = -22.0 * u * sync
    val wave = sin(u * PI * freq * 2.0 - ms * 0.0034 + phase) * amp * env2

    return Sample(
      x = lerp(left, right, u),
      y = cy + bias + lift + wave,
      w = lerp(2.0, 2.8, sync),
      rgb = color,
      alpha = 0.92,
      ribbonAmp = abs(wave) * 0.55 + 6.0 * env2,
    )
  }

  private fun poseClimax(k: Int, u: Double, h: Double, cx: Double, cy: Double, ms: Double): Sample {
    val trackW = 224.0
    val trackH = 58.0
    val r = trackH / 2.0
    val straight = trackW - trackH
    val halfArc = PI * r * 0.5
    val halfPerim = straight + 2.0 * halfArc

    val glide = smoother(seg(ms, 10_680.0, 11_520.0))
    val bloom = easeOut(seg(ms, 11_500.0, TOTAL_MS))

    val leftCx = cx - straight / 2.0
    val rightCx = cx + straight / 2.0
    val orbX = lerp(leftCx, rightCx, glide)

    if (k == 0) {
      val orbR = lerp(16.0, h * 0.72, bloom)
      val ang = u * PI * 2.0
      val centerX = lerp(orbX, cx, bloom)
      return Sample(
        x = centerX + cos(ang) * orbR,
        y = cy + sin(ang) * orbR,
        w = lerp(5.5, 2.5, bloom),
        rgb = LIME,
        alpha = 1.0 - bloom * 0.85,
        ribbonAmp = 0.0,
      )
    }

    val d = u * halfPerim
    val px: Double
    val py: Double
    if (k == 1) {
      when {
        d < halfArc -> {
          val ang = PI + (d / halfArc) * (PI / 2.0)
          px = leftCx + cos(ang) * r
          py = cy + sin(ang) * r
        }
        d < halfArc + straight -> {
          px = leftCx + (d - halfArc)
          py = cy - r
        }
        else -> {
          val ang = 1.5 * PI + ((d - halfArc - straight) / halfArc) * (PI / 2.0)
          px = rightCx + cos(ang) * r
          py = cy + sin(ang) * r
        }
      }
    } else {
      when {
        d < halfArc -> {
          val ang = PI - (d / halfArc) * (PI / 2.0)
          px = leftCx + cos(ang) * r
          py = cy + sin(ang) * r
        }
        d < halfArc + straight -> {
          px = leftCx + (d - halfArc)
          py = cy + r
        }
        else -> {
          val ang = 0.5 * PI - ((d - halfArc - straight) / halfArc) * (PI / 2.0)
          px = rightCx + cos(ang) * r
          py = cy + sin(ang) * r
        }
      }
    }

    val scale = 1.0 + bloom * 1.4
    return Sample(
      x = cx + (px - cx) * scale,
      y = cy + (py - cy) * scale,
      w = lerp(2.2, 1.0, bloom),
      rgb = LIME,
      alpha = (0.65 + glide * 0.25) * (1.0 - bloom),
      ribbonAmp = 0.0,
    )
  }

  private fun seg(ms: Double, start: Double, end: Double): Double =
    ((ms - start) / (end - start)).coerceIn(0.0, 1.0)

  private fun lerp(a: Double, b: Double, t: Double): Double = a + (b - a) * t

  private fun smooth(t: Double): Double {
    val c = t.coerceIn(0.0, 1.0)
    return c * c * (3.0 - 2.0 * c)
  }

  private fun smoother(t: Double): Double {
    val c = t.coerceIn(0.0, 1.0)
    return c * c * c * (c * (c * 6.0 - 15.0) + 10.0)
  }

  private fun easeOut(t: Double): Double {
    val c = t.coerceIn(0.0, 1.0)
    val inv = 1.0 - c
    return 1.0 - inv * inv * inv
  }

  private fun mixRgb(a: IntroRgb, b: IntroRgb, t: Double): IntroRgb =
    IntroRgb(
      r = lerp(a.r.toDouble(), b.r.toDouble(), t).roundToInt().coerceIn(0, 255),
      g = lerp(a.g.toDouble(), b.g.toDouble(), t).roundToInt().coerceIn(0, 255),
      b = lerp(a.b.toDouble(), b.b.toDouble(), t).roundToInt().coerceIn(0, 255),
    )
}
