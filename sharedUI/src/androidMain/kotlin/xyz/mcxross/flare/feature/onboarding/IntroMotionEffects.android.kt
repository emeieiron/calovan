package xyz.mcxross.flare.feature.onboarding

import android.graphics.BlurMaskFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import kotlin.math.max

private const val AURORA_AGSL =
  """
  uniform float4 p0; uniform float4 c0;
  uniform float4 p1; uniform float4 c1;
  uniform float4 p2; uniform float4 c2;
  uniform float4 p3; uniform float4 c3;
  uniform float4 p4; uniform float4 c4;

  float ign(float2 px) {
    return fract(52.9829189 * fract(dot(px, float2(0.06711056, 0.00583715))));
  }

  float tpdfDither(float2 px) {
    return ign(px) - ign(px + float2(17.0, 31.0));
  }

  float3 srgbToLinear(float3 c) {
    float3 lo = c / 12.92;
    float3 hi = pow(max((c + 0.055) / 1.055, float3(0.0)), float3(2.4));
    return float3(
      c.r <= 0.04045 ? lo.r : hi.r,
      c.g <= 0.04045 ? lo.g : hi.g,
      c.b <= 0.04045 ? lo.b : hi.b
    );
  }

  float3 linearToSrgb(float3 c) {
    c = max(c, float3(0.0));
    float3 lo = c * 12.92;
    float3 hi = 1.055 * pow(c, float3(1.0 / 2.4)) - 0.055;
    return float3(
      c.r <= 0.0031308 ? lo.r : hi.r,
      c.g <= 0.0031308 ? lo.g : hi.g,
      c.b <= 0.0031308 ? lo.b : hi.b
    );
  }

  float3 evalAura(float2 pos, float4 p, float4 rgb) {
    float a = p.w;
    float r = p.z;
    if (a <= 0.0005 || r <= 1.0) return float3(0.0);
    float2 d = pos - p.xy;
    float u2 = dot(d, d) / (r * r);
    if (u2 >= 1.0) return float3(0.0);
    float w = 1.0 - u2;
    float falloff = exp(-4.8 * u2) * (w * w);
    return srgbToLinear(rgb.rgb) * (a * falloff);
  }

  half4 main(float2 fragCoord) {
    float3 lin = float3(0.0);
    lin += evalAura(fragCoord, p0, c0);
    lin += evalAura(fragCoord, p1, c1);
    lin += evalAura(fragCoord, p2, c2);
    lin += evalAura(fragCoord, p3, c3);
    lin += evalAura(fragCoord, p4, c4);
    lin = lin / (1.0 + lin * 0.45);
    float3 srgb = linearToSrgb(lin);
    float peak = max(srgb.r, max(srgb.g, srgb.b));
    if (peak > 0.0004) {
      float dither = tpdfDither(floor(fragCoord)) * (0.95 / 255.0);
      float mask = smoothstep(0.0004, 0.008, peak);
      srgb = clamp(srgb + dither * mask, 0.0, 1.0);
    }
    return half4(half3(srgb), 1.0h);
  }
  """

private val additiveMode = PorterDuffXfermode(PorterDuff.Mode.ADD)

private val auroraShaderCache: Any? by lazy {
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    runCatching { RuntimeShader(AURORA_AGSL) }.getOrNull()
  } else {
    null
  }
}

private val ditherPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)

private class CachedOpticalPaints(density: Float) {
  val ribbonPaint =
    Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
      style = Paint.Style.FILL
      xfermode = additiveMode
      maskFilter = BlurMaskFilter(max(1f, 4.5f * density), BlurMaskFilter.Blur.NORMAL)
    }

  val wideStrokePaint =
    Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
      style = Paint.Style.STROKE
      strokeCap = Paint.Cap.ROUND
      strokeJoin = Paint.Join.ROUND
      xfermode = additiveMode
      maskFilter = BlurMaskFilter(max(1f, 22f * density), BlurMaskFilter.Blur.NORMAL)
    }

  val tightStrokePaint =
    Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
      style = Paint.Style.STROKE
      strokeCap = Paint.Cap.ROUND
      strokeJoin = Paint.Join.ROUND
      xfermode = additiveMode
      maskFilter = BlurMaskFilter(max(1f, 6.5f * density), BlurMaskFilter.Blur.NORMAL)
    }

  val coreStrokePaint =
    Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
      style = Paint.Style.STROKE
      strokeCap = Paint.Cap.ROUND
      strokeJoin = Paint.Join.ROUND
    }

  val filamentPaint =
    Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
      style = Paint.Style.STROKE
      strokeCap = Paint.Cap.ROUND
      strokeJoin = Paint.Join.ROUND
      xfermode = additiveMode
      maskFilter = BlurMaskFilter(max(0.75f, 1.0f * density), BlurMaskFilter.Blur.NORMAL)
    }

  val shockGlowPaint =
    Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
      style = Paint.Style.STROKE
      xfermode = additiveMode
      maskFilter = BlurMaskFilter(max(1f, 8f * density), BlurMaskFilter.Blur.NORMAL)
    }

  val shockCrispPaint =
    Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
      style = Paint.Style.STROKE
    }

  val orbHaloPaint =
    Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
      style = Paint.Style.FILL
      xfermode = additiveMode
      maskFilter = BlurMaskFilter(max(1f, 16f * density), BlurMaskFilter.Blur.NORMAL)
    }

  val orbSpherePaint =
    Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
      style = Paint.Style.FILL
    }
}

private var cachedDensity = -1f
private var cachedPaints: CachedOpticalPaints? = null

private fun opticalPaints(density: Float): CachedOpticalPaints {
  val existing = cachedPaints
  if (existing != null && cachedDensity == density) return existing
  cachedDensity = density
  return CachedOpticalPaints(density).also { cachedPaints = it }
}

internal actual fun DrawScope.drawDitheredAtmosphere(auras: List<IntroAura>, scale: Float) {
  drawIntoCanvas { canvas ->
    val native = canvas.nativeCanvas
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      val shader = auroraShaderCache as? RuntimeShader
      if (shader != null) {
        for (i in 0 until 5) {
          val a = auras.getOrNull(i)
          if (a != null && a.alpha > 0.001f) {
            shader.setFloatUniform(
              "p$i",
              a.x * scale,
              a.y * scale,
              a.radius * scale,
              a.alpha * 1.15f,
            )
            shader.setFloatUniform("c$i", a.rgb.r / 255f, a.rgb.g / 255f, a.rgb.b / 255f, 1f)
          } else {
            shader.setFloatUniform("p$i", 0f, 0f, 1f, 0f)
            shader.setFloatUniform("c$i", 0f, 0f, 0f, 0f)
          }
        }
        ditherPaint.reset()
        ditherPaint.isAntiAlias = true
        ditherPaint.isDither = true
        ditherPaint.shader = shader
        native.drawRect(0f, 0f, size.width, size.height, ditherPaint)
        ditherPaint.shader = null
        return@drawIntoCanvas
      }
    }

    // Pre-API 33 fallback: hardware-dithered 7-stop Gaussian radial gradients over pure OLED black
    ditherPaint.reset()
    ditherPaint.color = android.graphics.Color.BLACK
    native.drawRect(0f, 0f, size.width, size.height, ditherPaint)

    val stops = floatArrayOf(0f, 0.18f, 0.36f, 0.54f, 0.72f, 0.88f, 1f)
    val weights = floatArrayOf(1.0f, 0.70f, 0.38f, 0.16f, 0.05f, 0.01f, 0f)
    for (aura in auras) {
      if (aura.alpha <= 0.002f || aura.radius <= 1f) continue
      val ax = aura.x * scale
      val ay = aura.y * scale
      val ar = aura.radius * scale
      val colors =
        IntArray(stops.size) { idx ->
          Color(
              red = aura.rgb.r / 255f,
              green = aura.rgb.g / 255f,
              blue = aura.rgb.b / 255f,
              alpha = (aura.alpha * weights[idx]).coerceIn(0f, 1f),
            )
            .toArgb()
        }
      ditherPaint.reset()
      ditherPaint.isAntiAlias = true
      ditherPaint.isDither = true
      ditherPaint.xfermode = additiveMode
      ditherPaint.shader = RadialGradient(ax, ay, ar, colors, stops, Shader.TileMode.CLAMP)
      native.drawCircle(ax, ay, ar, ditherPaint)
    }
    ditherPaint.shader = null
    ditherPaint.xfermode = null
  }
}

internal actual fun DrawScope.drawOpticalRibbonFill(
  ribbonPath: Path,
  color: Color,
  alpha: Float,
  startX: Float,
  endX: Float,
  centerY: Float,
) {
  val androidPath = ribbonPath.asAndroidPath()
  val paints = opticalPaints(density)
  drawIntoCanvas { canvas ->
    paints.ribbonPaint.shader =
      LinearGradient(
        startX,
        centerY - 36f * density,
        endX,
        centerY + 36f * density,
        intArrayOf(
          color.copy(alpha = 0f).toArgb(),
          color.copy(alpha = (0.22f * alpha).coerceIn(0f, 1f)).toArgb(),
          color.copy(alpha = 0f).toArgb(),
        ),
        floatArrayOf(0f, 0.5f, 1f),
        Shader.TileMode.CLAMP,
      )
    canvas.nativeCanvas.drawPath(androidPath, paints.ribbonPaint)
    paints.ribbonPaint.shader = null
  }
}

internal actual fun DrawScope.drawOpticalBloomedStroke(
  path: Path,
  color: Color,
  strokeWidth: Float,
  alpha: Float,
  coreStrength: Float,
) {
  val androidPath = path.asAndroidPath()
  val paints = opticalPaints(density)
  drawIntoCanvas { canvas ->
    val native = canvas.nativeCanvas

    paints.wideStrokePaint.strokeWidth = strokeWidth * 1.85f
    paints.wideStrokePaint.color = color.copy(alpha = (0.38f * alpha).coerceIn(0f, 1f)).toArgb()
    native.drawPath(androidPath, paints.wideStrokePaint)

    paints.tightStrokePaint.strokeWidth = strokeWidth * 1.15f
    paints.tightStrokePaint.color = color.copy(alpha = (0.56f * alpha).coerceIn(0f, 1f)).toArgb()
    native.drawPath(androidPath, paints.tightStrokePaint)

    paints.coreStrokePaint.strokeWidth = strokeWidth
    paints.coreStrokePaint.color = color.copy(alpha = alpha.coerceIn(0f, 1f)).toArgb()
    native.drawPath(androidPath, paints.coreStrokePaint)

    val filamentAlpha = (max(0.28f, coreStrength) * alpha * 0.72f).coerceIn(0f, 1f)
    paints.filamentPaint.strokeWidth = max(1f, strokeWidth * 0.34f)
    paints.filamentPaint.color = Color.White.copy(alpha = filamentAlpha).toArgb()
    native.drawPath(androidPath, paints.filamentPaint)
  }
}

internal actual fun DrawScope.drawOpticalOrb(
  x: Float,
  y: Float,
  radius: Float,
  color: Color,
  innerColor: Color,
  alpha: Float,
) {
  if (radius <= 0.5f || alpha <= 0.01f) return
  val paints = opticalPaints(density)
  drawIntoCanvas { canvas ->
    val native = canvas.nativeCanvas

    paints.orbHaloPaint.color = color.copy(alpha = (0.68f * alpha).coerceIn(0f, 1f)).toArgb()
    native.drawCircle(x, y, radius * 1.45f, paints.orbHaloPaint)

    val litX = x - radius * 0.24f
    val litY = y - radius * 0.24f
    paints.orbSpherePaint.shader =
      RadialGradient(
        litX,
        litY,
        radius * 1.25f,
        intArrayOf(
          Color.White.copy(alpha = alpha.coerceIn(0f, 1f)).toArgb(),
          innerColor.copy(alpha = alpha.coerceIn(0f, 1f)).toArgb(),
          color.copy(alpha = (0.92f * alpha).coerceIn(0f, 1f)).toArgb(),
          color.copy(alpha = 0f).toArgb(),
        ),
        floatArrayOf(0f, 0.38f, 0.85f, 1f),
        Shader.TileMode.CLAMP,
      )
    native.drawCircle(x, y, radius, paints.orbSpherePaint)
    paints.orbSpherePaint.shader = null
  }
}

internal actual fun DrawScope.drawOpticalShockwaveRing(
  centerX: Float,
  centerY: Float,
  radius: Float,
  strokeWidth: Float,
  color: Color,
  alpha: Float,
) {
  val paints = opticalPaints(density)
  drawIntoCanvas { canvas ->
    val native = canvas.nativeCanvas
    paints.shockGlowPaint.strokeWidth = strokeWidth * 2.0f
    paints.shockGlowPaint.color = color.copy(alpha = (alpha * 0.65f).coerceIn(0f, 1f)).toArgb()
    native.drawCircle(centerX, centerY, radius, paints.shockGlowPaint)

    paints.shockCrispPaint.strokeWidth = strokeWidth
    paints.shockCrispPaint.color = color.copy(alpha = alpha.coerceIn(0f, 1f)).toArgb()
    native.drawCircle(centerX, centerY, radius, paints.shockCrispPaint)
  }
}
