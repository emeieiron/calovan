package com.calovan.app.feature.trade

import com.calovan.app.data.formatQuantity
import kotlin.math.abs
import kotlin.math.max

/** Deterministic accent slot index for a room participant avatar seed. */
fun roomAvatarAccentIndex(seed: Int, paletteSize: Int): Int {
  require(paletteSize > 0) { "paletteSize must be positive" }
  return (seed and 0x7FFF_FFFF) % paletteSize
}

/** Deterministic 15-bit half-grid mask ensuring a balanced, non-empty symmetric identicon. */
fun roomIdenticonBits(seed: Int): Int {
  var h = seed * -0x61c88647
  h = h xor (h ushr 16)
  h *= -0x7a143595
  h = h xor (h ushr 13)
  var mask = h and 0x7FFF
  if (mask.countOneBits() < 6) {
    mask = mask or 0x2AD5
  }
  return mask
}

/** Display label for a trade-room participant, falling back to a shortened participant ID. */
fun roomParticipantDisplayLabel(participant: RoomParticipant?, fallbackId: String): String {
  val custom = participant?.displayName?.trim()?.takeIf { it.isNotEmpty() }
  if (custom != null) return custom
  val id = (participant?.id ?: fallbackId).substringBefore(':')
  return if (id.length <= 14) id else "${id.take(6)}…${id.takeLast(4)}"
}

/** Who a reaction, callout or alert in [room] came from, as its chip names them. */
fun roomMemberLabel(room: TradeRoomState, participantId: String, displayName: String?): String {
  displayName?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
  if (participantId == room.participantId) {
    room.selfDisplayName?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
  }
  return roomParticipantDisplayLabel(
    room.participants.firstOrNull { it.id == participantId },
    participantId,
  )
}

/** Anchor point in chart plot coordinates for a peer-editing badge on [drawing]. */
fun roomDrawingBadgeAnchor(
  drawing: SyncedChartDrawing,
  metrics: ChartPlotMetrics,
): ChartPoint? =
  when (drawing) {
    is SyncedChartDrawing.HorizontalLevel ->
      ChartPoint(metrics.right - 64f, metrics.priceToY(drawing.price))
    is SyncedChartDrawing.PositionSetup ->
      ChartPoint(
        max(metrics.timeToX(drawing.startTimeMs), metrics.timeToX(drawing.endTimeMs)),
        metrics.priceToY(max(drawing.entryPrice, max(drawing.targetPrice, drawing.stopPrice))),
      )
    is SyncedChartDrawing.TrendLine ->
      ChartPoint(metrics.timeToX(drawing.endTimeMs), metrics.priceToY(drawing.endPrice))
    is SyncedChartDrawing.Rectangle ->
      ChartPoint(
        max(metrics.timeToX(drawing.startTimeMs), metrics.timeToX(drawing.endTimeMs)),
        metrics.priceToY(max(drawing.startPrice, drawing.endPrice)),
      )
    is SyncedChartDrawing.FibRetracement ->
      ChartPoint(
        max(metrics.timeToX(drawing.startTimeMs), metrics.timeToX(drawing.endTimeMs)),
        metrics.priceToY(max(drawing.startPrice, drawing.endPrice)),
      )
    is SyncedChartDrawing.PriceRange ->
      ChartPoint(
        max(metrics.timeToX(drawing.startTimeMs), metrics.timeToX(drawing.endTimeMs)),
        metrics.priceToY(max(drawing.startPrice, drawing.endPrice)),
      )
  }

/** Signed percentage label (e.g. `+4.25%` or `−1.80%`) for synced position & range chips. */
fun formatRoomSignedPercent(value: Double): String {
  val sign = if (value >= 0.0) "+" else "−"
  return "$sign${formatQuantity(abs(value), 2)}%"
}
