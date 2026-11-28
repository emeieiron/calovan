@file:OptIn(kotlinx.cinterop.BetaInteropApi::class, kotlinx.cinterop.ExperimentalForeignApi::class)

package xyz.mcxross.flare.feature.trade

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.CoreGraphics.CGPointMake
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.CGSizeMake
import platform.Foundation.NSString
import platform.Foundation.create
import platform.UIKit.NSFontAttributeName
import platform.UIKit.NSForegroundColorAttributeName
import platform.UIKit.UIBezierPath
import platform.UIKit.UIColor
import platform.UIKit.UIFont
import platform.UIKit.UIGraphicsImageRenderer
import platform.UIKit.UIGraphicsImageRendererFormat
import platform.UIKit.UIImagePNGRepresentation
import platform.UIKit.drawAtPoint
import platform.posix.memcpy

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
  val width = 1080.0
  val height = 1350.0
  val format = UIGraphicsImageRendererFormat.defaultFormat().apply { scale = 1.0 }
  val renderer = UIGraphicsImageRenderer(size = CGSizeMake(width, height), format = format)
  val image = renderer.imageWithActions {
    UIColor.colorWithRed(11.0 / 255.0, 13.0 / 255.0, 18.0 / 255.0, 1.0).setFill()
    UIBezierPath.bezierPathWithRect(CGRectMake(0.0, 0.0, width, height)).fill()

    val cardPath =
      UIBezierPath.bezierPathWithRoundedRect(
        CGRectMake(56.0, 56.0, width - 112.0, height - 112.0),
        cornerRadius = 40.0,
      )
    UIColor.colorWithRed(17.0 / 255.0, 21.0 / 255.0, 30.0 / 255.0, 1.0).setFill()
    cardPath.fill()
    UIColor.colorWithRed(36.0 / 255.0, 43.0 / 255.0, 56.0 / 255.0, 1.0).setStroke()
    cardPath.lineWidth = 2.5
    cardPath.stroke()

    val muted = UIColor.colorWithRed(139.0 / 255.0, 149.0 / 255.0, 167.0 / 255.0, 1.0)
    val green = UIColor.colorWithRed(34.0 / 255.0, 197.0 / 255.0, 94.0 / 255.0, 1.0)
    val red = UIColor.colorWithRed(239.0 / 255.0, 68.0 / 255.0, 68.0 / 255.0, 1.0)
    val accent = if (isLong) green else red

    drawText("FLARE LIVE ROOM", 116.0, 122.0, UIFont.monospacedSystemFontOfSize(30.0, 0.7), muted)
    drawText(symbol, 116.0, 196.0, UIFont.boldSystemFontOfSize(76.0), UIColor.whiteColor)

    val pill =
      UIBezierPath.bezierPathWithRoundedRect(
        CGRectMake(116.0, 314.0, 296.0, 70.0),
        cornerRadius = 20.0,
      )
    accent.colorWithAlphaComponent(0.16).setFill()
    pill.fill()
    drawText(
      if (isLong) "LONG SETUP" else "SHORT SETUP",
      142.0,
      328.0,
      UIFont.boldSystemFontOfSize(32.0),
      accent,
    )

    val rows =
      listOf(
        Triple("ENTRY", entryPrice, UIColor.whiteColor),
        Triple("TARGET", targetPrice, green),
        Triple("STOP", stopPrice, red),
      )
    var y = 446.0
    rows.forEach { (label, value, color) ->
      val rowPath =
        UIBezierPath.bezierPathWithRoundedRect(
          CGRectMake(116.0, y, width - 232.0, 168.0),
          cornerRadius = 28.0,
        )
      UIColor.colorWithRed(23.0 / 255.0, 28.0 / 255.0, 39.0 / 255.0, 1.0).setFill()
      rowPath.fill()
      drawText(label, 156.0, y + 26.0, UIFont.systemFontOfSize(28.0), muted)
      drawText(value, 156.0, y + 72.0, UIFont.monospacedSystemFontOfSize(52.0, 0.7), color)
      y += 196.0
    }

    val rrPath =
      UIBezierPath.bezierPathWithRoundedRect(
        CGRectMake(116.0, 1056.0, width - 232.0, 116.0),
        cornerRadius = 24.0,
      )
    green.colorWithAlphaComponent(0.12).setFill()
    rrPath.fill()
    drawText(
      "RISK : REWARD   $rrLabel",
      156.0,
      1092.0,
      UIFont.monospacedSystemFontOfSize(38.0, 0.7),
      UIColor.colorWithRed(209.0 / 255.0, 250.0 / 255.0, 229.0 / 255.0, 1.0),
    )

    val footer = buildString {
      if (!creatorName.isNullOrBlank()) append(creatorName).append("  ·  ")
      if (!roomCode.isNullOrBlank()) append("live.mcxross.xyz/r/").append(roomCode)
      else append("live.mcxross.xyz")
    }
    drawText(footer, 116.0, 1214.0, UIFont.monospacedSystemFontOfSize(26.0, 0.0), muted)
  }
  val pngData = UIImagePNGRepresentation(image) ?: return ByteArray(0)
  val length = pngData.length.toInt()
  val bytes = ByteArray(length)
  if (length > 0) {
    bytes.usePinned { pinned -> memcpy(pinned.addressOf(0), pngData.bytes, pngData.length) }
  }
  return bytes
}

private fun drawText(text: String, x: Double, y: Double, font: UIFont, color: UIColor) {
  val nsText = NSString.create(string = text)
  val attrs: Map<Any?, Any?> =
    mapOf(NSFontAttributeName to font, NSForegroundColorAttributeName to color)
  nsText.drawAtPoint(CGPointMake(x, y), withAttributes = attrs)
}
