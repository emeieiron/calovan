package xyz.mcxross.flare.feature.trade

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import java.io.ByteArrayOutputStream

actual fun renderSetupSnapshotPng(
  symbol: String,
  isLong: Boolean,
  entryPrice: String,
  targetPrice: String,
  stopPrice: String,
  rrLabel: String,
  creatorName: String?,
  roomCode: String?,
): ByteArray {
  val width = 1080
  val height = 1350
  val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
  val canvas = Canvas(bitmap)

  val accentColor = if (isLong) Color.parseColor("#22C55E") else Color.parseColor("#EF4444")
  val sideText = if (isLong) "LONG SETUP" else "SHORT SETUP"

  canvas.drawColor(Color.parseColor("#0B0D12"))

  val cardRect = RectF(56f, 56f, width - 56f, height - 56f)
  val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#11151E") }
  canvas.drawRoundRect(cardRect, 40f, 40f, cardPaint)

  val borderPaint =
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
      style = Paint.Style.STROKE
      strokeWidth = 2.5f
      color = Color.parseColor("#242B38")
    }
  canvas.drawRoundRect(cardRect, 40f, 40f, borderPaint)

  val headerPaint =
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = Color.parseColor("#8B95A7")
      textSize = 30f
      typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }
  canvas.drawText("FLARE LIVE ROOM", 116f, 152f, headerPaint)

  val symbolPaint =
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = Color.WHITE
      textSize = 78f
      typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }
  canvas.drawText(symbol, 116f, 276f, symbolPaint)

  val pillRect = RectF(116f, 314f, 412f, 384f)
  val pillPaint =
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = accentColor
      alpha = 40
    }
  canvas.drawRoundRect(pillRect, 20f, 20f, pillPaint)

  val sidePaint =
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = accentColor
      textSize = 32f
      typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }
  canvas.drawText(sideText, 142f, 360f, sidePaint)

  val labelPaint =
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = Color.parseColor("#8B95A7")
      textSize = 30f
      typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
    }
  val valuePaint =
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = Color.WHITE
      textSize = 54f
      typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }
  val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#171C27") }

  val rows =
    listOf(
      Triple("ENTRY", entryPrice, Color.WHITE),
      Triple("TARGET", targetPrice, Color.parseColor("#22C55E")),
      Triple("STOP", stopPrice, Color.parseColor("#EF4444")),
    )
  var y = 446f
  rows.forEach { (label, value, tint) ->
    canvas.drawRoundRect(RectF(116f, y, width - 116f, y + 168f), 28f, 28f, boxPaint)
    canvas.drawText(label, 156f, y + 54f, labelPaint)
    valuePaint.color = tint
    canvas.drawText(value, 156f, y + 124f, valuePaint)
    y += 196f
  }

  val rrBox = RectF(116f, 1056f, width - 116f, 1172f)
  val rrPaint =
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = Color.parseColor("#22C55E")
      alpha = 26
    }
  canvas.drawRoundRect(rrBox, 24f, 24f, rrPaint)
  val rrTextPaint =
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = Color.parseColor("#D1FAE5")
      textSize = 38f
      typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }
  canvas.drawText("RISK : REWARD   $rrLabel", 156f, 1126f, rrTextPaint)

  val footerPaint =
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = Color.parseColor("#6B7280")
      textSize = 28f
      typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
    }
  val footer = buildString {
    if (!creatorName.isNullOrBlank()) append(creatorName).append("  ·  ")
    if (!roomCode.isNullOrBlank()) append("live.mcxross.xyz/r/").append(roomCode)
    else append("live.mcxross.xyz")
  }
  canvas.drawText(footer, 116f, 1244f, footerPaint)

  val out = ByteArrayOutputStream()
  bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
  bitmap.recycle()
  return out.toByteArray()
}
