package xyz.mcxross.flare.feature.trade

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import java.io.ByteArrayOutputStream

actual fun renderRecapSnapshotPng(
  eyebrow: String,
  symbol: String,
  badge: String,
  isPositive: Boolean,
  headline: String,
  metrics: List<Pair<String, String>>,
  footer: String,
): ByteArray {
  val width = 1080
  val height = 1350
  val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
  val canvas = Canvas(bitmap)

  val accentColor = if (isPositive) Color.parseColor("#22C55E") else Color.parseColor("#EF4444")

  canvas.drawColor(Color.parseColor("#0B0D12"))
  val cardRect = RectF(56f, 56f, width - 56f, height - 56f)
  canvas.drawRoundRect(
    cardRect,
    40f,
    40f,
    Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#11151E") },
  )
  canvas.drawRoundRect(
    cardRect,
    40f,
    40f,
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
      style = Paint.Style.STROKE
      strokeWidth = 2.5f
      color = Color.parseColor("#242B38")
    },
  )

  val headerPaint =
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = Color.parseColor("#8B95A7")
      textSize = 30f
      typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }
  canvas.drawText(eyebrow.uppercase(), 116f, 152f, headerPaint)

  val symbolPaint =
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = Color.WHITE
      textSize = 76f
      typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }
  canvas.drawText(symbol, 116f, 272f, symbolPaint)

  val badgePaint =
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = accentColor
      textSize = 30f
      typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }
  val badgeWidth = badgePaint.measureText(badge) + 56f
  canvas.drawRoundRect(
    RectF(116f, 308f, 116f + badgeWidth.coerceAtLeast(180f), 374f),
    20f,
    20f,
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = accentColor
      alpha = 38
    },
  )
  canvas.drawText(badge, 144f, 352f, badgePaint)

  val headlinePaint =
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = accentColor
      textSize = 74f
      typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }
  canvas.drawText(headline, 116f, 492f, headlinePaint)

  val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#171C27") }
  val labelPaint =
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = Color.parseColor("#8B95A7")
      textSize = 28f
    }
  val valuePaint =
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = Color.WHITE
      textSize = 44f
      typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }

  var y = 556f
  metrics.take(4).forEach { (label, value) ->
    canvas.drawRoundRect(RectF(116f, y, width - 116f, y + 142f), 26f, 26f, boxPaint)
    canvas.drawText(label.uppercase(), 156f, y + 48f, labelPaint)
    canvas.drawText(value, 156f, y + 106f, valuePaint)
    y += 164f
  }

  val footerPaint =
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = Color.parseColor("#6B7280")
      textSize = 26f
      typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
    }
  canvas.drawText(footer.ifBlank { "flare.mcxross.xyz" }, 116f, 1244f, footerPaint)

  val out = ByteArrayOutputStream()
  bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
  bitmap.recycle()
  return out.toByteArray()
}
